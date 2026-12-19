package dev.revolutions.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.revolutions.data.AdminUser
import dev.revolutions.data.Invite
import dev.revolutions.data.InviteRequest
import dev.revolutions.data.ServerException
import dev.revolutions.data.ServerSync
import dev.revolutions.data.UserUpdate
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * The admin account's page, like the web app's Admin page (its Users tab): invite an email, the
 * invites and whether each was used, and every user, with enable/disable, admin or not, and
 * remove. Only shown to an admin; the server checks too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(server: ServerSync, me: String?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var users by remember { mutableStateOf<List<AdminUser>?>(null) }
    var invites by remember { mutableStateOf<List<Invite>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var email by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<AdminUser?>(null) }

    fun load() = scope.launch {
        error = null
        try {
            users = server.admin { adminUsers() }.orEmpty()
            invites = server.admin { invites() }.orEmpty()
        } catch (e: ServerException) { error = e.message }
    }
    /** Does [action], then reloads (so the lists show the server's view). */
    fun act(action: suspend () -> Unit) = scope.launch {
        try { action(); load() } catch (e: ServerException) { error = e.message }
    }
    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Admin") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, "Refresh") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "invite") {
                val send = { val e = email.trim(); if (e.isNotEmpty()) act { server.admin { invite(InviteRequest(e)) }; email = "" } }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dimens.screen, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        email, { email = it },
                        label = { Text("Invite an email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = send, enabled = email.isNotBlank()) { Text("Invite") }
                }
            }
            error?.let { e ->
                item(key = "error") {
                    Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = Dimens.screen, vertical = 4.dp))
                }
            }

            item(key = "users-header") { SectionHeader("Users") }
            val list = users
            if (list == null) item(key = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } }
            else items(list, key = { "u-" + it.id }) { u ->
                UserRow(
                    u,
                    isMe = u.id == me,
                    onToggleDisabled = { act { server.admin { updateUser(u.id, UserUpdate(disabled = !u.disabled)) } } },
                    onToggleAdmin = { act { server.admin { updateUser(u.id, UserUpdate(role = if (u.role == "admin") "user" else "admin")) } } },
                    onRemove = { removing = u },
                )
            }

            item(key = "invites-header") { SectionHeader("Invites") }
            if (invites.isEmpty()) item(key = "no-invites") {
                Text("No invites yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Dimens.screen, vertical = 8.dp))
            }
            items(invites, key = { "i-" + it.email }) { i ->
                ListItem(
                    headlineContent = { Text(i.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(i.usedAt?.let { "Signed in ${ago(it)}" } ?: "Invited ${ago(i.createdAt)}, not used yet") },
                    trailingContent = {
                        TextButton(onClick = { act { server.admin { removeInvite(i.email) } } }) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
            item(key = "end") { Spacer(Modifier.height(24.dp)) }
        }
    }

    removing?.let { u ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${u.name.ifBlank { u.email }}?") },
            text = { Text("Their invite and all their data (loops, favorites, history, channels) are deleted, and they're signed out everywhere. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { removing = null; act { server.admin { removeUser(u.id) } } }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun UserRow(u: AdminUser, isMe: Boolean, onToggleDisabled: () -> Unit, onToggleAdmin: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val flags = listOfNotNull(if (u.role == "admin") "admin" else null, if (u.disabled) "disabled" else null)
    ListItem(
        headlineContent = {
            Text((listOf(u.name.ifBlank { u.email }) + flags).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            val devices = if (u.devices == 1) "1 device" else "${u.devices} devices"
            Text(listOfNotNull(u.email, devices, u.lastSeenAt?.let { "seen ${ago(it)}" }).joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        // Not on your own row: you can't disable, demote or remove yourself here.
        trailingContent = if (isMe) null else ({
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Options") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (u.disabled) "Enable" else "Disable (signs out everywhere)") },
                        onClick = { menu = false; onToggleDisabled() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (u.role == "admin") "Make a user" else "Make an admin") },
                        onClick = { menu = false; onToggleAdmin() },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove user…", color = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
        }),
    )
}

/** "5 minutes ago", "3 days ago" from an ISO time; the raw text if it doesn't parse. */
private fun ago(iso: String): String {
    val then = runCatching { Instant.parse(iso) }.getOrNull() ?: return iso
    val d = Duration.between(then, Instant.now())
    return when {
        d.toMinutes() < 1 -> "just now"
        d.toHours() < 1 -> "${d.toMinutes()} min ago"
        d.toDays() < 1 -> "${d.toHours()} h ago"
        d.toDays() < 60 -> "${d.toDays()} days ago"
        else -> "${d.toDays() / 30} months ago"
    }
}
