package dev.revolutions.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants.PlaybackRate

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

/** App settings, kept in SharedPreferences and observable by Compose. */
class Settings(private val prefs: SharedPreferences) {
    var theme by mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) } ?: ThemeMode.System)
        private set

    /** The speed a new loop starts at once B is set; null asks each time. */
    var defaultRate by mutableStateOf(
        prefs.getString(KEY_RATE, null)?.let { name -> LOOP_RATES.firstOrNull { it.first.name == name }?.first },
    )
        private set

    fun updateTheme(mode: ThemeMode) {
        theme = mode
        prefs.edit { putString(KEY_THEME, mode.name) }
    }

    fun updateDefaultRate(rate: PlaybackRate?) {
        defaultRate = rate
        prefs.edit { if (rate == null) remove(KEY_RATE) else putString(KEY_RATE, rate.name) }
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_RATE = "default_loop_rate"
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
            SettingLabel("Default loop speed", "The speed a loop starts at once you set B. You can still change it while it loops.")
            val options = listOf<Pair<PlaybackRate?, String>>(null to "Ask each time") + LOOP_RATES
            Column(Modifier.selectableGroup()) {
                options.forEach { (rate, label) ->
                    RadioRow(label, selected = settings.defaultRate == rate) { settings.updateDefaultRate(rate) }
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
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingLabel(title: String, detail: String) {
    Column(Modifier.padding(horizontal = Dimens.screen)) {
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
