package dev.revolutions.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * The app's one theme: colours follow the phone's light/dark setting. Every screen gets its
 * colours, type and shapes from here (spacing and shared pieces live in Components.kt).
 * The player is always dark, whatever this says, because it sits on black video.
 */
@Composable
fun RevolutionsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
