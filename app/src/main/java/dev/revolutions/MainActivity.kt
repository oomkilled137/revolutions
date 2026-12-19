package dev.revolutions

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavType
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.room.withTransaction
import dev.revolutions.data.Repository
import dev.revolutions.data.ServerSync
import dev.revolutions.data.TokenStore
import dev.revolutions.data.YouTubeApi
import dev.revolutions.data.YoyoDb
import dev.revolutions.ui.AccountSection
import dev.revolutions.ui.AdminScreen
import dev.revolutions.ui.ChannelScreen
import dev.revolutions.ui.ContestDivisionScreen
import dev.revolutions.ui.ContestRoute
import dev.revolutions.ui.ContestScreen
import dev.revolutions.ui.ContestantScreen
import dev.revolutions.ui.DivisionScreen
import dev.revolutions.ui.SignInScreen
import dev.revolutions.ui.HomeScreen
import dev.revolutions.ui.LocalSettings
import dev.revolutions.ui.LocalTutorial
import dev.revolutions.ui.Settings
import dev.revolutions.ui.RevolutionsTheme
import dev.revolutions.ui.Tutorial
import dev.revolutions.ui.TutorialOverlay
import dev.revolutions.ui.PlayerScreen
import dev.revolutions.ui.SourcesScreen
import dev.revolutions.ui.TrickScreen
import dev.revolutions.ui.ElementPage
import dev.revolutions.ui.ElementScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable

class RevolutionsApp : Application() {
    /** Outlives every screen, so syncing isn't cancelled by navigation. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    private val db by lazy { YoyoDb.create(this) }

    /** Sync with the server; null only in a local build without SERVER_URL (dev fallback). */
    private val server by lazy {
        if (BuildConfig.SERVER_URL.isBlank()) null
        else ServerSync(
            db.dao(),
            getSharedPreferences("server", MODE_PRIVATE),
            TokenStore(getSharedPreferences("auth", MODE_PRIVATE)),
            BuildConfig.SERVER_URL,
            applySetting = { k, v -> withContext(Dispatchers.Main) { settings.applySynced(k, v) } },
            applyHidden = { e, hidden ->
                withContext(Dispatchers.Main) {
                    val now = settings.hiddenElements
                    settings.updateHiddenElements(if (hidden) now + e else now - e, fromSync = true)
                }
            },
            localSettings = { settings.synced() },
            localHidden = { settings.hiddenElements },
            transaction = { block -> db.withTransaction { block() } },
        )
    }

    val repo by lazy { Repository(
            db.dao(), YouTubeApi.create(this), appScope,
            getSharedPreferences("sync", MODE_PRIVATE),
            server,
        ) }

    /** Signs out; once the data is on the server, the device's copy goes (it returns on sign-in). */
    fun signOut() = appScope.launch {
        val srv = server ?: return@launch
        if (srv.signOut()) db.clearAllTables()
    }

    override fun onCreate() {
        super.onCreate()
        // Lets Chrome DevTools (chrome://inspect) attach to the player's WebView in debug builds.
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        server?.let { srv ->
            settings.onChange = { k, v -> appScope.launch { srv.recordSetting(k, v); repo.syncInBackground() } }
            settings.onHiddenChange = { e, hidden -> appScope.launch { srv.recordHidden(e, hidden); repo.syncInBackground() } }
        }
        repo.syncInBackground()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as RevolutionsApp
        val repo = app.repo
        val settings = app.settings
        val server = repo.server
        setContent {
            RevolutionsTheme(settings.theme) {
              val tutorial = remember { Tutorial(getSharedPreferences("tutorial", MODE_PRIVATE)) }
              val user by (server?.user ?: remember { MutableStateFlow<dev.revolutions.data.ServerUser?>(null) }).collectAsState()
              // "Not now" on the sign-in screen: the app runs from the phone's data until Settings signs in.
              var skippedSignIn by rememberSaveable { mutableStateOf(false) }
              if (server != null && user == null && !skippedSignIn) {
                  SignInScreen(
                      signIn = { token -> server.signIn(token); repo.syncInBackground() },
                      onSkip = { skippedSignIn = true },
                  )
              } else
              CompositionLocalProvider(LocalTutorial provides tutorial, LocalSettings provides settings) {
               Box(Modifier.fillMaxSize()) {
                val nav = rememberNavController()
                // Debug builds: `adb shell am start -n dev.revolutions/.MainActivity --es open_video <id>`
                // opens a video directly, for testing the player without tapping through.
                val debugVideo = if (BuildConfig.DEBUG) intent.getStringExtra("open_video") else null
                LaunchedEffect(debugVideo) { if (debugVideo != null) nav.navigate("player/$debugVideo") }
                NavHost(nav, startDestination = "library") {
                    composable("library") {
                        HomeScreen(
                            repo,
                            onOpen = { nav.navigate("player/$it") },
                            onOpenLoop = { video, loop -> nav.navigate("player/$video?loop=$loop") },
                            onOpenTrick = { key -> nav.navigate("trick/${Uri.encode(key)}") },
                            onOpenElement = { key -> nav.navigate("element/$key") },
                            onOpenChannel = { id -> nav.navigate("channel/$id") },
                            onOpenContest = { nav.navigate(contestRoute(it)) },
                            onSources = { nav.navigate("sources") },
                            settings = settings,
                            account = server?.let {
                                AccountSection(
                                    user?.email,
                                    onSignIn = { skippedSignIn = false },
                                    onSignOut = { app.signOut(); skippedSignIn = false },
                                    onAdmin = if (user?.role == "admin") ({ nav.navigate("admin") }) else null,
                                )
                            },
                        )
                    }
                    composable("admin") {
                        AdminScreen(server!!, me = user?.id, onBack = { nav.popBackStack() })
                    }
                    composable("channel/{id}") { entry ->
                        ChannelScreen(
                            repo,
                            entry.arguments!!.getString("id")!!,
                            onOpen = { nav.navigate("player/$it") },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("trick/{key}") { entry ->
                        TrickScreen(
                            repo,
                            entry.arguments!!.getString("key")!!,
                            onOpen = { nav.navigate("player/$it") },
                            onOpenElement = { key -> nav.navigate("element/$key") },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("element/{key}?page={page}") { entry ->
                        ElementScreen(
                            repo,
                            entry.arguments!!.getString("key")!!,
                            ElementPage.entries.firstOrNull { it.name == entry.arguments?.getString("page") } ?: ElementPage.Default,
                            onOpenElement = { key, page -> nav.navigate("element/$key?page=${page.name}") },
                            onOpenTrick = { key -> nav.navigate("trick/${Uri.encode(key)}") },
                            onOpen = { nav.navigate("player/$it") },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("contest/{key}") { entry ->
                        ContestScreen(repo, entry.arguments!!.getString("key")!!, onOpen = { nav.navigate(contestRoute(it)) },
                            onBack = { nav.popBackStack() })
                    }
                    composable("contest/{key}/{division}") { entry ->
                        ContestDivisionScreen(
                            repo, entry.arguments!!.getString("key")!!, entry.arguments!!.getString("division")!!,
                            onOpenVideo = { nav.navigate("player/$it") }, onBack = { nav.popBackStack() },
                        )
                    }
                    composable("division/{key}") { entry ->
                        DivisionScreen(repo, entry.arguments!!.getString("key")!!, onOpen = { nav.navigate(contestRoute(it)) },
                            onBack = { nav.popBackStack() })
                    }
                    composable("contestant/{key}") { entry ->
                        ContestantScreen(repo, entry.arguments!!.getString("key")!!, onOpenVideo = { nav.navigate("player/$it") },
                            onBack = { nav.popBackStack() })
                    }
                    composable("sources") {
                        SourcesScreen(repo, onBack = { nav.popBackStack() })
                    }
                    composable(
                        "player/{videoId}?loop={loop}",
                        arguments = listOf(navArgument("loop") { type = NavType.LongType; defaultValue = -1L }),
                    ) { entry ->
                        val args = entry.arguments!!
                        // The player sits on black video, so it's dark whatever the app theme is.
                        MaterialTheme(colorScheme = darkColorScheme()) {
                            PlayerScreen(
                                repo,
                                args.getString("videoId")!!,
                                loopId = args.getLong("loop").takeIf { it >= 0 },
                                onBack = { nav.popBackStack() },
                                // In place of this video, so Back still goes to the list.
                                onOpenVideo = { id ->
                                    nav.navigate("player/$id") { popUpTo(entry.destination.id) { inclusive = true } }
                                },
                            )
                        }
                    }
                }
                // Above every screen, including the player.
                TutorialOverlay(tutorial)
               }
              }
            }
        }
    }
}

/** The route for a page under the Contests tab; keys hold spaces and bars, so they're encoded. */
private fun contestRoute(r: ContestRoute): String = when (r) {
    is ContestRoute.Contest -> "contest/${Uri.encode(r.key)}"
    is ContestRoute.ContestDivision -> "contest/${Uri.encode(r.contestKey)}/${Uri.encode(r.divisionKey)}"
    is ContestRoute.Division -> "division/${Uri.encode(r.key)}"
    is ContestRoute.Player -> "contestant/${Uri.encode(r.key)}"
}
