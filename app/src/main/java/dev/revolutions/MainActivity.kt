package dev.revolutions

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.compose.runtime.LaunchedEffect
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
import dev.revolutions.ui.HomeScreen
import dev.revolutions.ui.RevolutionsTheme
import dev.revolutions.ui.PlayerScreen
import dev.revolutions.ui.SourcesScreen
import dev.revolutions.ui.TrickScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class RevolutionsApp : Application() {
    /** Outlives every screen, so syncing isn't cancelled by navigation. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val repo = (application as RevolutionsApp).repo
        setContent {
            RevolutionsTheme {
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
                            onOpenChannel = { id -> nav.navigate("channel/$id") },
                            onSources = { nav.navigate("sources") },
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
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("sources") {
                        SourcesScreen(repo, onBack = { nav.popBackStack() })
                    }
                    composable(
                        "player/{videoId}?loop={loop}",
                        arguments = listOf(navArgument("loop") { type = NavType.LongType; defaultValue = -1L }),
                    ) { entry ->
                        val args = entry.arguments!!
                        PlayerScreen(
                            repo,
                            args.getString("videoId")!!,
                            loopId = args.getLong("loop").takeIf { it >= 0 },
                        )
                    }
                }
            }
        }
    }
}
