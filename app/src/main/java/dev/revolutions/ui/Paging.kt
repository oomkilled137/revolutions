package dev.revolutions.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.revolutions.data.BrowsePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import retrofit2.HttpException

/** Rows asked for at a time; the next page loads as the list nears its end. */
const val BROWSE_PAGE = 50

/** The most rows the server gives in one page. */
private const val MAX_PAGE = 200

/** How many rows from the end the next page starts loading. */
private const val LOAD_AHEAD = 15

/** How long typing must pause before a search goes to the server. */
const val SEARCH_DELAY_MS = 250L

/** Why something read from the server isn't there: offline, gone (404), or anything else. */
enum class LoadError { Offline, Missing, Failed }

fun loadErrorOf(e: Throwable): LoadError = when {
    e is HttpException && e.code() == 404 -> LoadError.Missing
    e is HttpException -> LoadError.Failed
    else -> LoadError.Offline
}

/**
 * A list read from the server a page at a time ([fetch] gets an offset and a page size). It reads
 * the first page when made; [more] adds the next. A failed page can be asked for again.
 */
class PagedList<T>(private val scope: CoroutineScope, private val fetch: suspend (offset: Int, limit: Int) -> BrowsePage<T>) {
    val items = mutableStateListOf<T>()
    var hasMore by mutableStateOf(true); private set
    var loading by mutableStateOf(false); private set
    /** Nothing has come back yet. */
    var first by mutableStateOf(true); private set
    var error by mutableStateOf<LoadError?>(null); private set
    /** The tutorial edits it last showed (see RefreshOnEdits); -1 until it's shown once. */
    var editsSeen = -1
    private var job: Job? = null
    /** Bumped by [reset], so a page asked for before it doesn't land in the new list. */
    private var generation = 0

    fun more() {
        if (loading || !hasMore) return
        loading = true
        error = null
        val gen = generation
        job = scope.launch {
            try {
                val page = fetch(items.size, BROWSE_PAGE)
                if (gen != generation) return@launch
                items += page.items
                hasMore = page.more
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) error = loadErrorOf(e)
            } finally {
                if (gen == generation) { loading = false; first = false }
            }
        }
    }

    /**
     * Reads what's loaded again and swaps it in at once, keeping the list's place (after an edit
     * the server's grouping changes). Falls back to [reset] when nothing is loaded yet.
     */
    fun refresh() {
        if (items.isEmpty()) return reset()
        val want = items.size
        generation++
        job?.cancel()
        val gen = generation
        loading = true
        error = null
        job = scope.launch {
            try {
                val fresh = mutableListOf<T>()
                var more = true
                while (more && fresh.size < want) {
                    val page = fetch(fresh.size, minOf(MAX_PAGE, want - fresh.size).coerceAtLeast(BROWSE_PAGE))
                    fresh += page.items
                    more = page.more
                    if (page.items.isEmpty()) break
                }
                if (gen != generation) return@launch
                items.clear(); items += fresh
                hasMore = more
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) error = loadErrorOf(e)
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    /** Starts again from the first page (pull to refresh). */
    fun reset() {
        generation++
        job?.cancel()
        items.clear()
        hasMore = true
        loading = false
        first = true
        error = null
        more()
    }
}

/** A [PagedList] that starts over whenever [keys] change (a new search or view). */
@Composable
fun <T> rememberPaged(vararg keys: Any?, fetch: suspend (offset: Int, limit: Int) -> BrowsePage<T>): PagedList<T> {
    val scope = rememberCoroutineScope()
    return remember(*keys) { PagedList(scope, fetch).also { it.more() } }
}

/**
 * Lists read this session, by what they show (the view and the search), each with its scroll
 * position, so switching views or tabs and coming back shows a list at once instead of reading
 * it again. Pull to refresh, an edit (RefreshOnEdits) or a change of channels reads them again.
 */
object BrowseCache {
    private const val MAX_LISTS = 40
    /** Lists outlive the screen that made them, so they load in a scope of their own. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    class Entry<T>(val list: PagedList<T>, val state: LazyListState)

    private val entries = object : LinkedHashMap<String, Any>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?) = size > MAX_LISTS
    }
    private var library: Set<String>? = null

    @Suppress("UNCHECKED_CAST")
    fun <T> paged(key: String, fetch: suspend (offset: Int, limit: Int) -> BrowsePage<T>): Entry<T> {
        val e = entries.getOrPut("paged|$key") { Entry(PagedList(scope, fetch).also { it.more() }, LazyListState()) } as Entry<T>
        // One that failed with nothing to show tries again on the way back.
        if (e.list.items.isEmpty() && e.list.error != null) e.list.reset()
        return e
    }

    /** A value kept with the lists (a Loaded, a count shown beside a list), by [key]. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> keep(key: String, make: () -> T): T = entries.getOrPut("keep|$key", make) as T

    /** The user's channels: a change (or signing out) starts every list again. */
    fun libraryIs(channelIds: Set<String>) {
        if (library != null && library != channelIds) entries.clear()
        library = channelIds
    }
}

/** The session's list for [key] (see [BrowseCache]); [fetch] reads it the first time. */
@Composable
fun <T> rememberCachedPaged(key: String, fetch: suspend (offset: Int, limit: Int) -> BrowsePage<T>): BrowseCache.Entry<T> =
    remember(key) { BrowseCache.paged(key, fetch) }

/** Like [rememberLoaded], but kept for the session under [key]: read once, then shown at once. */
@Composable
fun <T> rememberCachedLoaded(key: String, fetch: suspend () -> T): Loaded<T> {
    val loaded = remember(key) { BrowseCache.keep(key) { Loaded<T>() } }
    LaunchedEffect(loaded, loaded.attempt) {
        if (loaded.value != null && loaded.attempt == loaded.loadedAttempt) return@LaunchedEffect
        loaded.error = null
        try {
            loaded.value = fetch()
            loaded.loadedAttempt = loaded.attempt
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loaded.error = loadErrorOf(e)
        }
    }
    return loaded
}

/** Asks [list] for its next page whenever [state] scrolls near the end of what's loaded. */
@Composable
fun LoadMoreNearEnd(state: LazyListState, list: PagedList<*>) {
    LaunchedEffect(state, list) {
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            // The size is part of the key, so a page that leaves the end still in view asks again.
            (last >= info.totalItemsCount - LOAD_AHEAD) to list.items.size
        }.distinctUntilChanged().filter { it.first }.collect { list.more() }
    }
}

/** One thing read from the server (a contest's page and the like), read again on [retry]. */
class Loaded<T> {
    var value by mutableStateOf<T?>(null)
    var error by mutableStateOf<LoadError?>(null)
    var attempt by mutableIntStateOf(0)
    /** The attempt [value] came from (for [rememberCachedLoaded]). */
    var loadedAttempt = -1
    fun retry() { attempt++ }
}

/** Reads [fetch] whenever [keys] change, keeping the result and any error. */
@Composable
fun <T> rememberLoaded(vararg keys: Any?, fetch: suspend () -> T): Loaded<T> {
    val loaded = remember(*keys) { Loaded<T>() }
    LaunchedEffect(loaded, loaded.attempt) {
        loaded.error = null
        try {
            loaded.value = fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loaded.error = loadErrorOf(e)
        }
    }
    return loaded
}

/** What a server-read screen shows while it has no rows: a spinner, or why not and Try again. */
@Composable
fun LoadErrorState(error: LoadError?, what: String, retry: () -> Unit) {
    when (error) {
        null -> LoadingState()
        LoadError.Missing -> EmptyState("This $what isn't in your library any more.")
        else -> EmptyState(if (error == LoadError.Offline) "Can't reach the server." else "Something went wrong.") {
            androidx.compose.material3.Button(onClick = retry) { androidx.compose.material3.Text("Try again") }
        }
    }
}
