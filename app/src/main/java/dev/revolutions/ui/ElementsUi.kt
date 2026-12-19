package dev.revolutions.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import dev.revolutions.core.Elements
import dev.revolutions.data.ElementIndex
import dev.revolutions.data.ElementSummary
import dev.revolutions.data.Repository

/*
 * Known elements (#13): the slacks, whips, mounts and so on that tricks are built from, found
 * in titles, descriptions and chapters (core: dev.revolutions.core.Elements). They show as labels on a trick's page
 * and in the player, each has a page of the tricks that include it, and any can be hidden from
 * the lists.
 */

internal val Elements.Kind.plural get() = when (this) {
    Elements.Kind.Mount -> "Mounts"
    Elements.Kind.Combo -> "Combos"
    Elements.Kind.Element -> "Elements"
}

/** One line of the hide list: an element, how deep it sits, and whether a type above it is hidden. */
private data class HideRow(val element: Elements.Element, val depth: Int, val underPicked: Boolean)

/** The hide filter beside Favorites: how many elements are hidden; opens the list to pick. */
@Composable
fun HideElementsChip(modifier: Modifier = Modifier) {
    val settings = LocalSettings.current ?: return
    var open by remember { mutableStateOf(false) }
    val hidden = settings.hiddenElements
    FilterChip(
        selected = hidden.isNotEmpty(),
        onClick = { open = true },
        modifier = modifier,
        label = { Text(if (hidden.isEmpty()) "Hide elements" else "Hiding ${hidden.size}") },
        leadingIcon = { Icon(Icons.Default.VisibilityOff, null, Modifier.size(FilterChipDefaults.IconSize)) },
    )
    if (open) {
        var picked by remember { mutableStateOf(hidden) }
        var opened by remember { mutableStateOf(hidden.flatMap { Elements.ancestors(it) }.toSet()) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Hide tricks with…") },
            text = {
                Column {
                    Text(
                        "Tricks and videos that include these are left out of the lists.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        Elements.Kind.entries.forEach { kind ->
                            item(key = kind.name) {
                                Text(kind.plural, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                            }
                            // Every element row that's showing: top-level ones, and the members
                            // of each opened type, at any depth.
                            fun rows(e: Elements.Element, depth: Int, underPicked: Boolean): List<HideRow> {
                                val row = HideRow(e, depth, underPicked)
                                if (e.key !in opened) return listOf(row)
                                val on = underPicked || e.key in picked
                                return listOf(row) + Elements.members(e.key).flatMap { rows(it, depth + 1, on) }
                            }
                            items(Elements.all.filter { it.kind == kind && it.type == null }.flatMap { rows(it, 0, false) }, key = { it.element.key }) { r ->
                                val e = r.element
                                val members = Elements.members(e.key)
                                val on = r.underPicked || e.key in picked
                                val toggle = { picked = if (e.key in picked) picked - e.key else picked + e.key }
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 24.dp * r.depth).clickable(enabled = !r.underPicked) { toggle() },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(on, enabled = !r.underPicked, onCheckedChange = { toggle() })
                                    Text(if (members.isEmpty()) e.name else "All ${e.name.lowercase()} elements", Modifier.weight(1f))
                                    // A type opens to its elements, to hide just some of them.
                                    if (members.isNotEmpty()) {
                                        val isOpen = e.key in opened
                                        IconButton(onClick = { opened = if (isOpen) opened - e.key else opened + e.key }) {
                                            Icon(
                                                if (isOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                                if (isOpen) "Hide ${e.name} elements" else "Show ${e.name} elements",
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { settings.updateHiddenElements(picked); open = false }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { picked = emptySet() }, enabled = picked.isNotEmpty()) { Text("Show all") } },
        )
    }
}

/** The library's Elements view: every element that turns up, mounts first, with its counts. */
@Composable
fun ElementList(summary: List<ElementSummary>, hidden: Set<String>, onOpen: (String) -> Unit, header: @Composable () -> Unit = {}) {
    // The tour points at the first type (Triangle), to open it.
    val firstType = summary.firstOrNull { Elements.members(it.element.key).isNotEmpty() }?.element?.key
    val tour = LocalTutorial.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        item(key = "header") { header() }
        Elements.Kind.entries.forEach { kind ->
            val rows = summary.filter { it.element.kind == kind }
            if (rows.isEmpty()) return@forEach
            item(key = "kind-${kind.name}") { SectionHeader(kind.plural) }
            items(rows, key = { it.element.key }) { s ->
                val isHidden = s.element.key in hidden
                MediaRow(
                    thumbnailUrl = (s.tricks.firstOrNull()?.videos?.firstOrNull() ?: s.videos.firstOrNull())?.video?.thumbnailUrl,
                    title = s.element.name,
                    subtitle = s.counts,
                    note = if (isHidden) "Hidden from the lists" else null,
                    dim = isHidden,
                    onClick = {
                        // Moves on at the tap, not once the type's page has loaded.
                        if (Elements.members(s.element.key).isNotEmpty()) tour?.complete(TutorialStep.OpenElementType)
                        onOpen(s.element.key)
                    },
                    modifier = if (s.element.key == firstType) Modifier.tutorialTarget(TutorialStep.OpenElementType, whole = true) else Modifier,
                )
            }
        }
    }
}

/** What an element's page shows: a type's elements to pick from, or a list of tricks. */
enum class ElementPage { Default, All, Other }

/**
 * One element's page: the tricks that include it, then tutorials not matched to a trick. A type
 * (Hook) first lists its elements (Beefhook, Tension Hook…) to drill into, with "All hook tricks"
 * above them and "Other hook tricks" (videos that name only the type) below.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElementScreen(
    repo: Repository, key: String, page: ElementPage,
    onOpenElement: (String, ElementPage) -> Unit, onOpenTrick: (String) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit,
) {
    repo.server?.let { return ServerElementScreen(repo, it.browse, key, page, onOpenElement, onOpenTrick, onOpen, onBack) }
    val element = Elements.get(key)
    val name = element?.name ?: key
    val tricks by repo.trickIndex.collectAsState()
    val elements by repo.elementIndex.collectAsState()
    val settings = LocalSettings.current
    val all = remember(tricks, elements) {
        val t = tricks; val e = elements
        if (t == null || e == null) null else e.summary(t).associateBy { it.element.key }
    }
    val exact = remember(tricks, elements) {
        val t = tricks; val e = elements
        if (t == null || e == null) null else e.summary(t, exact = true).associateBy { it.element.key }
    }
    // A member that's a type itself (Tower in Picture) counts everything under it.
    val members = Elements.members(key).mapNotNull { all?.get(it.key) }.sortedByDescending { it.tricks.size + it.videos.size }
    val overview = page == ElementPage.Default && members.isNotEmpty()
    val hidden = settings?.appliedHidden.orEmpty()
    val isHidden = key in Elements.expand(hidden)
    val lower = name.lowercase()
    val tour = LocalTutorial.current
    LaunchedEffect(overview) { if (overview) tour?.complete(TutorialStep.OpenElementType) }
    // The top bar slides away as the list scrolls down and comes back on any scroll up.
    val pageList = androidx.compose.foundation.lazy.rememberLazyListState()
    val scrollBehavior = listScrollBehavior(pageList)
    Scaffold(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), topBar = {
        TopAppBar(
            scrollBehavior = scrollBehavior,
            title = {
                Text(when (page) {
                    ElementPage.All -> "All $lower tricks"
                    ElementPage.Other -> "Other $lower tricks"
                    ElementPage.Default -> name
                })
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.tutorialTarget(TutorialStep.ElementBack)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                }
            },
        )
    }) { pad ->
        if (all == null) { Box(Modifier.padding(pad)) { LoadingState() }; return@Scaffold }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = pageList) {
            if (settings != null && isHidden) item(key = "hidden") {
                Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.screen), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Hidden from your lists.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { settings.updateHiddenElements(hidden - key - Elements.ancestors(key).toSet()) }) { Text("Show") }
                }
            }
            if (overview) {
                all?.get(key)?.let { s ->
                    item(key = "all") {
                        ListItem(
                            headlineContent = { Text("All $lower tricks") },
                            supportingContent = { Text(s.counts) },
                            modifier = Modifier.tutorialTarget(TutorialStep.ElementType).clickable { onOpenElement(key, ElementPage.All) },
                        )
                        HorizontalDivider()
                    }
                }
                items(members, key = { it.element.key }) { s ->
                    val off = s.element.key in hidden
                    MediaRow(
                        thumbnailUrl = (s.tricks.firstOrNull()?.videos?.firstOrNull() ?: s.videos.firstOrNull())?.video?.thumbnailUrl,
                        title = s.element.name,
                        subtitle = s.counts,
                        note = if (off) "Hidden from the lists" else null,
                        dim = off,
                        onClick = { onOpenElement(s.element.key, ElementPage.Default) },
                    )
                }
                exact?.get(key)?.let { s ->
                    item(key = "other") {
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text("Other $lower tricks") },
                            supportingContent = { Text("Named only as $name  ·  ${s.counts}") },
                            modifier = Modifier.clickable { onOpenElement(key, ElementPage.Other) },
                        )
                    }
                }
                return@LazyColumn
            }
            val s = if (page == ElementPage.Other) exact?.get(key) else all?.get(key)
            if (s == null) {
                if (tricks != null && elements != null) item(key = "none") {
                    Text(
                        "No tutorials name $name yet.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Dimens.screen),
                    )
                }
                return@LazyColumn
            }
            items(s.tricks, key = { it.key }) { g -> TrickRow(g) { onOpenTrick(g.key) } }
            if (s.videos.isNotEmpty()) {
                item(key = "loose") { SectionHeader("Not matched to a trick") }
                items(s.videos, key = { it.video.id }) { vc ->
                    MediaRow(vc.video.thumbnailUrl, vc.video.title, vc.channelTitle, onClick = { onOpen(vc.video.id) })
                }
            }
        }
    }
}

/** A trick's (or a video's) elements as chips; tapping one opens its page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ElementChips(keys: List<String>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    if (keys.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { k ->
            val e = Elements.get(k) ?: return@forEach
            AssistChip(onClick = { onOpen(k) }, label = { Text(e.name) })
        }
    }
}

/**
 * The video's elements in the player's pulled-up sheet. Those named by a chapter show its time
 * and jump there (ready to loop it); the rest are labels.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerElements(index: ElementIndex?, videoId: String, onSeek: (Float) -> Unit) {
    val keys = index?.of(videoId).orEmpty()
    if (keys.isEmpty()) return
    val timed = index?.timed(videoId).orEmpty()
    Column(Modifier.padding(bottom = 8.dp)) {
        HorizontalDivider(Modifier.padding(bottom = 4.dp))
        Text("Elements", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp, 8.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Labels first, then the timed ones in the order they come in the video.
            keys.filter { k -> timed.none { it.element == k } }.forEach { k ->
                val name = Elements.get(k)?.name ?: return@forEach
                SuggestionChip(
                    onClick = {}, enabled = false, label = { Text(name) },
                    // A label, not a button, but it shouldn't look switched off.
                    colors = SuggestionChipDefaults.suggestionChipColors(disabledLabelColor = MaterialTheme.colorScheme.onSurface),
                )
            }
            timed.forEach { m ->
                val name = Elements.get(m.element)?.name ?: return@forEach
                val sec = m.sec ?: return@forEach
                AssistChip(onClick = { onSeek(sec) }, label = { Text("$name  ${sec.toInt() / 60}:${"%02d".format(sec.toInt() % 60)}") })
            }
        }
    }
}
