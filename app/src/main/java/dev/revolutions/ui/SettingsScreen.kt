package dev.revolutions.ui

import android.content.SharedPreferences
import dev.revolutions.BuildConfig
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

/** App settings, kept in SharedPreferences and observable by Compose. */
class Settings(private val prefs: SharedPreferences) {
    var theme by mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) } ?: ThemeMode.System)
        private set

    /** The speed a new loop starts at once B is set; null asks each time. */
    var defaultSpeed by mutableStateOf(Speed.fromKey(prefs.getString(KEY_RATE, null)))
        private set

    /** How many frames the frame buttons beside play/pause move. */
    var frameStep by mutableIntStateOf(prefs.getInt(KEY_FRAME_STEP, DEFAULT_FRAME_STEP))
        private set

    /** Elements (#13) whose tricks and videos the lists leave out; see HideElementsChip. */
    var hiddenElements by mutableStateOf(prefs.getStringSet(KEY_HIDDEN_ELEMENTS, null).orEmpty().toSet())
        private set

    fun updateHiddenElements(keys: Set<String>) {
        hiddenElements = keys
        prefs.edit { putStringSet(KEY_HIDDEN_ELEMENTS, keys) }
    }

    fun updateTheme(mode: ThemeMode) {
        theme = mode
        prefs.edit { putString(KEY_THEME, mode.name) }
    }

    fun updateDefaultSpeed(speed: Speed?) {
        defaultSpeed = speed
        prefs.edit { if (speed == null) remove(KEY_RATE) else putString(KEY_RATE, speed.key) }
    }

    fun updateFrameStep(frames: Int) {
        frameStep = frames
        prefs.edit { putInt(KEY_FRAME_STEP, frames) }
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_RATE = "default_loop_rate"
        const val KEY_FRAME_STEP = "frame_step"
        const val KEY_HIDDEN_ELEMENTS = "hidden_elements"
    }
}

val LocalSettings = staticCompositionLocalOf<Settings?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, onShowTutorial: () -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionHeader("Revolution")
            SettingLabel(
                "Default loop speed",
                "The speed a loop starts at once you set B. Ask each time pauses and lets you pick. You can still change it while it loops.",
            )
            val options = listOf<Pair<Speed?, String>>(null to "Ask each time") + Speed.entries.map { it to it.label }
            Column(Modifier.selectableGroup()) {
                options.forEach { (speed, label) ->
                    RadioRow(label, selected = settings.defaultSpeed == speed) { settings.updateDefaultSpeed(speed) }
                }
            }

            SettingLabel(
                "Frame buttons step",
                "How far the buttons beside pause move the video, in frames. A frame is 1/30 s.",
                Modifier.padding(top = 16.dp),
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Dimens.screen, vertical = 8.dp)) {
                FRAME_STEP_OPTIONS.forEachIndexed { i, n ->
                    SegmentedButton(
                        selected = settings.frameStep == n,
                        onClick = { settings.updateFrameStep(n) },
                        shape = SegmentedButtonDefaults.itemShape(i, FRAME_STEP_OPTIONS.size),
                    ) { Text("$n") }
                }
            }

            SectionHeader("Appearance")
            SettingLabel("Theme", "System follows your phone's light or dark setting. The player is always dark.")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Dimens.screen, vertical = 8.dp)) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = settings.theme == mode,
                        onClick = { settings.updateTheme(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                    ) { Text(mode.label) }
                }
            }

            SectionHeader("Help")
            ListItem(
                headlineContent = { Text("Show tutorial") },
                supportingContent = { Text("Walk through the app again") },
                leadingContent = { Icon(Icons.Default.School, null) },
                modifier = Modifier.selectable(selected = false, onClick = onShowTutorial, role = Role.Button),
            )

            SectionHeader("About")
            val uriHandler = LocalUriHandler.current
            ListItem(
                headlineContent = { Text("Source code") },
                supportingContent = { Text("Free software under the GNU AGPL v3 or later · version ${BuildConfig.VERSION_NAME}") },
                leadingContent = { Icon(Icons.Default.Code, null) },
                modifier = Modifier.selectable(
                    selected = false,
                    // No browser installed: nothing to open it with, so do nothing.
                    onClick = { runCatching { uriHandler.openUri(SOURCE_URL) } },
                    role = Role.Button,
                ),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Where the source is, as the AGPL asks (LICENSE, section 13). A fork points this at its own copy. */
const val SOURCE_URL = "https://github.com/oomkilled137/revolutions"

/** Choices for how many frames the frame buttons move. */
private val FRAME_STEP_OPTIONS = listOf(1, 5, 10, 15, 30)

@Composable
private fun SettingLabel(title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = Dimens.screen)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = Dimens.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
