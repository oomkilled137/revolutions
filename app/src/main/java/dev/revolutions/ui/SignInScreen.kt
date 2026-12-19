package dev.revolutions.ui

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import dev.revolutions.BuildConfig
import dev.revolutions.data.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The client build's sign-in (#26): Sign in with Google, then the server checks the invite.
 * "Not now" keeps using what's on the phone; nothing is lost, and Settings signs in later.
 */
@Composable
fun SignInScreen(signIn: suspend (idToken: String) -> Unit, onSkip: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val configured = BuildConfig.SERVER_URL.isNotBlank() && BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    // Centred when it fits, scrollable when it doesn't (a phone in landscape).
    Surface(Modifier.fillMaxSize()) { BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Revolutions", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(12.dp))
            Text(
                "Sign in to get your library from the Revolutions server and sync your loops and favorites with the web app. " +
                    "Anything already on this phone is uploaded the first time.",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(32.dp))
            if (busy) CircularProgressIndicator(Modifier.size(40.dp))
            else Button(
                enabled = configured,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            signIn(googleIdToken(context as Activity))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: GetCredentialCancellationException) {
                            // Closed the account picker.
                        } catch (e: ServerException) {
                            error = e.message
                        } catch (e: Exception) {
                            error = "Couldn't sign in: ${e.message ?: "no connection"}"
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("Sign in with Google") }
            if (!configured) {
                Spacer(Modifier.height(12.dp))
                Text("This build has no server set up.", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onSkip, enabled = !busy) { Text("Not now") }
        }
    } }
}

/** Shows Google's account picker and returns the chosen account's ID token for the server. */
private suspend fun googleIdToken(activity: Activity): String {
    val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
    val result = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
    return GoogleIdTokenCredential.createFrom(result.credential.data).idToken
}
