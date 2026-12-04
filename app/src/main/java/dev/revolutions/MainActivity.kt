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
import dev.revolutions.data.Repository
import dev.revolutions.data.YouTubeApi
import dev.revolutions.data.YoyoDb
import dev.revolutions.ui.ChannelScreen
import dev.revolutions.ui.HistoryScreen
import dev.revolutions.ui.HomeScreen
import dev.revolutions.ui.LocalSettings
import dev.revolutions.ui.LocalTutorial
import dev.revolutions.ui.Settings
import dev.revolutions.ui.SettingsScreen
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

class RevolutionsApp : Application() {
    /** Outlives every screen, so syncing isn't cancelled by navigation. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    val repo by lazy { Repository(
            YoyoDb.create(this).dao(), YouTubeApi.create(this), appScope,
            getSharedPreferences("sync", MODE_PRIVATE),
        ) }

    override fun onCreate() {
        super.onCreate()
        // Lets Chrome DevTools (chrome://inspect) attach to the player's WebView in debug builds.
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        repo.syncInBackground()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as RevolutionsApp
        val repo = app.repo
        val settings = app.settings
        setContent {
            RevolutionsTheme(settings.theme) {
              val tutorial = remember { Tutorial(getSharedPreferences("tutorial", MODE_PRIVATE)) }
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
                            onSources = { nav.navigate("sources") },
                            onHistory = { nav.navigate("history") },
                            onSettings = { nav.navigate("settings") },
                        )
                    }
                    composable("settings") {
                        SettingsScreen(
                            settings,
                            onShowTutorial = {
                                tutorial.requestReplay()
                                nav.popBackStack("library", inclusive = false)
                            },
                            onBack = { nav.popBackStack() },
                        )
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
                    composable("history") {
                        HistoryScreen(repo, onOpen = { nav.navigate("player/$it") }, onBack = { nav.popBackStack() })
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
