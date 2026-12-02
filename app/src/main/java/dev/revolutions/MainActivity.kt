package dev.revolutions

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.revolutions.data.Repository
import dev.revolutions.data.YouTubeApi
import dev.revolutions.data.YoyoDb
import dev.revolutions.ui.LibraryScreen
import dev.revolutions.ui.PlayerScreen

class RevolutionsApp : Application() {
    val repo by lazy { Repository(YoyoDb.create(this).dao(), YouTubeApi.create()) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = (application as RevolutionsApp).repo
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "library") {
                    composable("library") {
                        LibraryScreen(repo, onOpen = { nav.navigate("player/$it") })
                    }
                    composable("player/{videoId}") { entry ->
                        PlayerScreen(repo, entry.arguments!!.getString("videoId")!!, onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }
}
