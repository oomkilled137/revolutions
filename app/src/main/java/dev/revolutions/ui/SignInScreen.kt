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
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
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
                        } catch (_: GetCredentialProviderConfigurationException) {
                            error = playServicesProblem(context as Activity)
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

/** Credential Manager's own minimum Play services version (androidx.credentials 1.5.0). */
private const val MIN_PLAY_SERVICES = 230815045

/**
 * Credential Manager found no way to sign in, which on Android 13 and below means it judged
 * Play services unusable, and it doesn't say why. Ask Play services directly, offer Google's
 * own fix where there is one, and show the result code so a user can report it.
 */
private fun playServicesProblem(activity: Activity): String {
    val availability = GoogleApiAvailability.getInstance()
    val code = availability.isGooglePlayServicesAvailable(activity, MIN_PLAY_SERVICES)
    if (code != ConnectionResult.SUCCESS && availability.isUserResolvableError(code)) {
        availability.getErrorDialog(activity, code, 0)?.show()
    }
    val reason = when (code) {
        ConnectionResult.SUCCESS -> "Google Play services looks fine, but sign-in still couldn't use it"
        ConnectionResult.SERVICE_MISSING -> "Google Play services isn't installed, or this app can't see it"
        ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> "Google Play services needs an update"
        ConnectionResult.SERVICE_UPDATING -> "Google Play services is updating; try again in a minute"
        ConnectionResult.SERVICE_DISABLED -> "Google Play services is turned off"
        ConnectionResult.SERVICE_INVALID -> "this device's Google Play services isn't genuine"
        else -> "Google Play services isn't available"
    }
    return "Google sign-in isn't available on this device: $reason (Play services code $code, Android ${android.os.Build.VERSION.SDK_INT})."
}

/** Shows Google's account picker and returns the chosen account's ID token for the server. */
private suspend fun googleIdToken(activity: Activity): String {
    val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
    val result = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
    return GoogleIdTokenCredential.createFrom(result.credential.data).idToken
}
