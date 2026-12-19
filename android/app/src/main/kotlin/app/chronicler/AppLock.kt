package app.chronicler

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

// Fingerprint / face lock for the app (off by default, switched on from the landing screen).
// It locks when the app starts and when you come back after more than AWAY_MS away. Playback
// carries on underneath: the lock only covers the screen. The phone's PIN, pattern or
// password always works too, so a wet finger never locks you out of your books.
object AppLock {
    var locked by mutableStateOf(false)
    private var leftAt = 0L
    private const val AWAY_MS = 5 * 60_000L
    private const val KINDS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** False when the phone has no fingerprint, face or screen lock set up: then there's nothing to lock with. */
    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(KINDS) == BiometricManager.BIOMETRIC_SUCCESS

    fun onStart(context: Context, enabled: Boolean, coldStart: Boolean) {
        val away = leftAt > 0 && System.currentTimeMillis() - leftAt > AWAY_MS
        if (enabled && (coldStart || away) && available(context)) locked = true
        leftAt = 0
    }

    fun onStop() { leftAt = System.currentTimeMillis() }

    /** Shows the system's fingerprint / face sheet. onDone(true) once it's really you. */
    fun ask(activity: FragmentActivity, title: String, onDone: (Boolean) -> Unit) {
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onDone(true)
                override fun onAuthenticationError(code: Int, message: CharSequence) = onDone(false)
            })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle("Fingerprint, face or your phone's PIN")
            .setAllowedAuthenticators(KINDS)
            .build())
    }

    fun unlock(activity: FragmentActivity) = ask(activity, "Unlock Chronicler") { ok -> if (ok) locked = false }
}

fun Context.fragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/** Covers the whole app while locked. Asks straight away, and again on a tap. */
@Composable
fun LockScreen() {
    val activity = LocalContext.current.fragmentActivity()
    LaunchedEffect(Unit) { activity?.let { AppLock.unlock(it) } }
    Box(
        Modifier.fillMaxSize().background(Theme.bg)
            // Swallow every touch so nothing underneath can be pressed.
            .clickable(remember { MutableInteractionSource() }, indication = null) { activity?.let { AppLock.unlock(it) } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.electricPanel(Theme.surface, corner = 6.dp, alpha = 0.8f, elevation = 20.dp)
                .padding(horizontal = 34.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (Theme.themeMode == ThemeMode.RANSOM) {
                RansomWordmark("Chronicler", 26.sp)
            } else {
                Text("Chronicler", color = Theme.brass,
                    fontSize = if (Theme.themeMode == ThemeMode.ARCADE) 17.sp else 40.sp, fontWeight = FontWeight.Bold,
                    fontFamily = Theme.display, maxLines = 1, softWrap = false,
                    style = androidx.compose.ui.text.TextStyle(shadow = Theme.glowVerdigris))
            }
            Text("🔒 Locked", color = Theme.parchmentDim, fontSize = 15.sp, fontFamily = Theme.serif)
            Spacer(Modifier.height(16.dp))
            Text("Tap to unlock", color = Theme.brassPale, fontSize = 18.sp, fontFamily = Theme.serif,
                style = androidx.compose.ui.text.TextStyle(shadow = Theme.glowVerdigris))
        }
    }
}
