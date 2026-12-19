package nl.nvict.reader.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import nl.nvict.reader.R

/**
 * Ontgrendelen met vingerafdruk, gezicht of de schermvergrendeling (pincode, patroon, wachtwoord) van het toestel.
 */
object SignatureAuth {
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** True als het toestel een schermvergrendeling heeft, zodat er iets is om mee te ontgrendelen. */
    fun available(context: Context): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        } else {
            BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
        }

    fun prompt(activity: FragmentActivity, subtitle: String, onSuccess: () -> Unit) {
        // Android 8: schermvergrendeling van het toestel via het systeemscherm (zonder losse vingerafdrukdialoog)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P && activity is MainActivity) {
            activity.confirmDeviceCredential(activity.getString(R.string.signature_lock_title), subtitle, onSuccess)
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.signature_lock_title))
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        prompt.authenticate(info)
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/**
 * Poort voor alles wat de opgeslagen handtekening of paraaf toont of gebruikt. Staat de beveiliging uit, of is de
 * handtekening deze sessie al ontgrendeld, dan gaat de actie direct door. Heeft het toestel geen schermvergrendeling
 * (meer), dan valt er niets te controleren en gaat de actie ook door.
 */
@Composable
fun rememberSignatureGate(vm: ReaderViewModel): (action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val protect by vm.protectSignatures.collectAsState()
    return remember(context, protect) {
        { action: () -> Unit ->
            val activity = context.findFragmentActivity()
            if (!protect || vm.signaturesUnlocked || activity == null || !SignatureAuth.available(context)) {
                action()
            } else {
                SignatureAuth.prompt(activity, context.getString(R.string.signature_lock_use)) {
                    vm.unlockSignatures()
                    action()
                }
            }
        }
    }
}

/** Beveiliging aan- of uitzetten; beide vragen eerst om bevestiging met vingerafdruk of schermvergrendeling. */
@Composable
fun rememberProtectToggle(vm: ReaderViewModel): (Boolean) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { on: Boolean ->
            val activity = context.findFragmentActivity()
            val available = SignatureAuth.available(context)
            when {
                on && !available ->
                    Toast.makeText(context, R.string.signature_lock_no_screenlock, Toast.LENGTH_LONG).show()
                // Zonder schermvergrendeling valt er niets te bevestigen; uitzetten mag dan direct
                !on && !available -> vm.setProtectSignatures(false)
                activity == null -> Unit
                else -> SignatureAuth.prompt(
                    activity,
                    context.getString(if (on) R.string.signature_lock_enable else R.string.signature_lock_disable),
                ) {
                    vm.setProtectSignatures(on)
                    if (on) vm.unlockSignatures()
                }
            }
        }
    }
}
