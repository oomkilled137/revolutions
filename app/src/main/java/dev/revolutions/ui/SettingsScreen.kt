package dev.revolutions.ui

import android.content.SharedPreferences
import dev.revolutions.BuildConfig
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AccountCircle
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

    /** Starting a loop mutes the video; the sound comes back when it stops. */
    var muteLoops by mutableStateOf(prefs.getBoolean(KEY_MUTE_LOOPS, false))
        private set

    /** Elements (#13) whose tricks and videos the lists leave out; see HideElementsChip. */
    var hiddenElements by mutableStateOf(prefs.getStringSet(KEY_HIDDEN_ELEMENTS, null).orEmpty().toSet())
        private set

    /** What the lists leave out: [hiddenElements], or nothing while the filter is off. */
    val appliedHidden: Set<String> get() = if (HIDE_ELEMENTS_ENABLED) hiddenElements else emptySet()

    /** Client build: told about each change the user makes, to sync it ([SYNCED] keys). */
    var onChange: ((key: String, value: String?) -> Unit)? = null
    var onHiddenChange: ((element: String, hidden: Boolean) -> Unit)? = null

    fun updateHiddenElements(keys: Set<String>, fromSync: Boolean = false) {
        val before = hiddenElements
        hiddenElements = keys
        prefs.edit { putStringSet(KEY_HIDDEN_ELEMENTS, keys) }
        if (!fromSync) {
            (keys - before).forEach { onHiddenChange?.invoke(it, true) }
            (before - keys).forEach { onHiddenChange?.invoke(it, false) }
        }
    }

    fun updateTheme(mode: ThemeMode, fromSync: Boolean = false) {
        theme = mode
        prefs.edit { putString(KEY_THEME, mode.name) }
        if (!fromSync) onChange?.invoke("theme", mode.name.takeIf { mode != ThemeMode.System })
    }

    fun updateDefaultSpeed(speed: Speed?, fromSync: Boolean = false) {
        defaultSpeed = speed
        prefs.edit { if (speed == null) remove(KEY_RATE) else putString(KEY_RATE, speed.key) }
        if (!fromSync) onChange?.invoke("default_speed", speed?.key)
    }

    fun updateFrameStep(frames: Int, fromSync: Boolean = false) {
        frameStep = frames
        prefs.edit { putInt(KEY_FRAME_STEP, frames) }
        if (!fromSync) onChange?.invoke("frame_step", frames.toString())
    }

    fun updateMuteLoops(on: Boolean, fromSync: Boolean = false) {
        muteLoops = on
        prefs.edit { putBoolean(KEY_MUTE_LOOPS, on) }
        if (!fromSync) onChange?.invoke("mute_loops", "true".takeIf { on })
    }

    /** The synced settings as the server keeps them; null values are the defaults. */
    fun synced(): Map<String, String?> = mapOf(
        "theme" to theme.name.takeIf { theme != ThemeMode.System },
        "default_speed" to defaultSpeed?.key,
        "frame_step" to frameStep.takeIf { it != DEFAULT_FRAME_STEP }?.toString(),
        "mute_loops" to "true".takeIf { muteLoops },
    )

    /** A setting changed on another device. Unknown keys (web-only ones) are ignored. */
    fun applySynced(key: String, value: String?) {
        when (key) {
            "theme" -> updateTheme(ThemeMode.entries.firstOrNull { it.name == value } ?: ThemeMode.System, fromSync = true)
            "default_speed" -> updateDefaultSpeed(Speed.fromKey(value), fromSync = true)
            "frame_step" -> updateFrameStep(value?.toIntOrNull() ?: DEFAULT_FRAME_STEP, fromSync = true)
            "mute_loops" -> updateMuteLoops(value == "true", fromSync = true)
        }
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_RATE = "default_loop_rate"
        const val KEY_FRAME_STEP = "frame_step"
        const val KEY_MUTE_LOOPS = "mute_loops"
        const val KEY_HIDDEN_ELEMENTS = "hidden_elements"
    }
}

val LocalSettings = staticCompositionLocalOf<Settings?> { null }

/**
 * The Hide elements filter is switched off: users didn't find it useful. Its chip is gone
 * and the lists ignore the hidden set, which is still kept and synced, so setting this to
 * true brings both back as they were.
 */
const val HIDE_ELEMENTS_ENABLED = false

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsTab(
    settings: Settings,
    onShowTutorial: () -> Unit,
    /** Client build only: the account section. */
    account: AccountSection? = null,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(chromePadding())) {
        if (account != null) {
            SectionHeader("Account")
            var confirmSignOut by remember { mutableStateOf(false) }
            if (account.email != null) {
                ListItem(
                    headlineContent = { Text(account.email) },
                    supportingContent = { Text("Your loops, favorites and channels sync with the Revolutions server") },
                    leadingContent = { Icon(Icons.Default.AccountCircle, null) },
                    trailingContent = { TextButton(onClick = { confirmSignOut = true }) { Text("Sign out") } },
                )
            } else {
                ListItem(
                    headlineContent = { Text("Not signed in") },
                    supportingContent = { Text("Sign in to sync with the web app and your other devices") },
                    leadingContent = { Icon(Icons.Default.AccountCircle, null) },
                    trailingContent = { Button(onClick = account.onSignIn) { Text("Sign in") } },
                )
            }
            // The admin account: invites and users (the web app's Admin page).
            if (account.onAdmin != null) ListItem(
                headlineContent = { Text("Admin") },
                supportingContent = { Text("Invite people and manage users") },
                leadingContent = { Icon(Icons.Default.AdminPanelSettings, null) },
                modifier = Modifier.selectable(selected = false, onClick = account.onAdmin, role = Role.Button),
            )
            if (confirmSignOut) AlertDialog(
                onDismissRequest = { confirmSignOut = false },
                title = { Text("Sign out?") },
                text = { Text("Your data stays on the server and comes back when you sign in again. Changes not synced yet are lost.") },
                confirmButton = { TextButton(onClick = { confirmSignOut = false; account.onSignOut() }) { Text("Sign out") } },
                dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
            )
        }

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

        ListItem(
            headlineContent = { Text("Mute while looping") },
            supportingContent = { Text("The sound comes back when you stop the loop.") },
            trailingContent = { Switch(settings.muteLoops, onCheckedChange = null) },
            modifier = Modifier.toggleable(settings.muteLoops, role = Role.Switch, onValueChange = { settings.updateMuteLoops(it) }),
        )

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

        if (TOUR_ENABLED) {
            SectionHeader("Help")
            ListItem(
                headlineContent = { Text("Show tutorial") },
                supportingContent = { Text("Walk through the app again") },
                leadingContent = { Icon(Icons.Default.School, null) },
                modifier = Modifier.selectable(selected = false, onClick = onShowTutorial, role = Role.Button),
            )
        }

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

/** Where the source is, as the AGPL asks (LICENSE, section 13). A fork points this at its own copy. */
const val SOURCE_URL = "https://github.com/oomkilled137/revolutions"

/** The client build's account row: who's signed in (null: nobody) and what the buttons do. */
class AccountSection(
    val email: String?,
    val onSignIn: () -> Unit,
    val onSignOut: () -> Unit,
    /** Signed in as an admin: opens the Admin page. */
    val onAdmin: (() -> Unit)? = null,
)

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
