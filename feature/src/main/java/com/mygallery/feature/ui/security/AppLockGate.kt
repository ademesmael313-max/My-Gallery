package com.mygallery.feature.ui.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mygallery.feature.R

/**
 * Hides the complete application composition until the user authenticates.
 *
 * Strong biometrics use [BiometricPrompt]. Device credentials use the platform Keyguard intent,
 * which also supports API 26–29 where some BiometricPrompt authenticator combinations are not
 * available. Stopping the activity locks it, so a recent-apps snapshot or backgrounded gallery
 * cannot remain visible. The locked-folder flow below this gate is deliberately independent.
 */
@Composable
fun AppLockGate(
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val locked = remember(enabled) { mutableStateOf(enabled) }
    val foreground = remember { mutableStateOf(true) }
    val authenticating = remember(enabled) { mutableStateOf(false) }
    val authenticationSucceeded = remember(enabled) { mutableStateOf(false) }
    val credentialPending = remember(enabled) { mutableStateOf(false) }
    val errorMessage = remember(enabled) { mutableStateOf<String?>(null) }
    val keyguard = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    val biometricAvailable = remember(context, foreground.value) {
        BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }
    val credentialAvailable = remember(context, keyguard, foreground.value) {
        keyguard?.isDeviceSecure == true
    }

    val credentialLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val wasPending = credentialPending.value
        credentialPending.value = false
        authenticating.value = false
        if (wasPending && enabled && locked.value && result.resultCode == Activity.RESULT_OK) {
            // Keyguard can stop this activity. Remember success and apply it on ON_RESUME rather
            // than exposing content while the secure credential activity is still in front.
            authenticationSucceeded.value = true
        } else if (wasPending) {
            errorMessage.value = context.getString(R.string.app_lock_authentication_error)
        }
    }

    val authenticationCallback = remember(activity, enabled) {
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (!authenticating.value) return
                authenticating.value = false
                errorMessage.value = null
                // A late result from a prompt opened before backgrounding must not expose content.
                if (AppLockPolicy.authenticationResultUnlocks(
                        enabled,
                        locked.value,
                        foreground.value,
                    )
                ) {
                    authenticationSucceeded.value = true
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                authenticating.value = false
                errorMessage.value = context.getString(R.string.app_lock_authentication_error)
            }

            override fun onAuthenticationFailed() {
                // A failed attempt leaves the lock in place; the user can retry explicitly.
            }
        }
    }

    val prompt = remember(activity, authenticationCallback) {
        activity?.let {
            BiometricPrompt(it, ContextCompat.getMainExecutor(it), authenticationCallback)
        }
    }

    fun showUnavailable() {
        errorMessage.value = context.getString(R.string.app_lock_unavailable)
    }

    fun launchDeviceCredential() {
        if (activity == null) {
            showUnavailable()
            return
        }
        val manager = keyguard ?: run {
            showUnavailable()
            return
        }
        if (!manager.isDeviceSecure) {
            errorMessage.value = context.getString(R.string.app_lock_not_enrolled)
            return
        }
        if (authenticating.value || credentialPending.value) return
        val intent = manager.createConfirmDeviceCredentialIntent(
            context.getString(R.string.app_lock_title),
            context.getString(R.string.app_lock_subtitle),
        ) ?: run {
            showUnavailable()
            return
        }
        errorMessage.value = null
        authenticating.value = true
        credentialPending.value = true
        try {
            credentialLauncher.launch(intent)
        } catch (_: RuntimeException) {
            authenticating.value = false
            credentialPending.value = false
            showUnavailable()
        }
    }

    fun authenticate() {
        if (activity == null) {
            showUnavailable()
            return
        }
        if (authenticating.value || credentialPending.value) return
        if (!biometricAvailable && !credentialAvailable) {
            errorMessage.value = context.getString(R.string.app_lock_not_enrolled)
            return
        }
        if (!biometricAvailable) {
            launchDeviceCredential()
            return
        }
        val hostPrompt = prompt ?: run {
            showUnavailable()
            return
        }
        errorMessage.value = null
        authenticating.value = true
        // DEVICE_CREDENTIAL is intentionally not combined here. BiometricPrompt forbids a
        // negative-button label with device credentials and has API-28/29 combination limits.
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(context.getString(R.string.app_lock_title))
            .setSubtitle(context.getString(R.string.app_lock_subtitle))
            .setNegativeButtonText(context.getString(R.string.app_lock_cancel))
            .setConfirmationRequired(false)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        try {
            hostPrompt.authenticate(promptInfo)
        } catch (_: IllegalArgumentException) {
            authenticating.value = false
            showUnavailable()
        } catch (_: IllegalStateException) {
            authenticating.value = false
            showUnavailable()
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            locked.value = false
            authenticating.value = false
            authenticationSucceeded.value = false
            credentialPending.value = false
            errorMessage.value = null
        } else {
            // Enabling protection at runtime must never inherit an earlier unlocked state.
            locked.value = true
            authenticating.value = false
            authenticationSucceeded.value = false
            credentialPending.value = false
        }
    }

    DisposableEffect(lifecycleOwner, enabled) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> foreground.value = true
                Lifecycle.Event.ON_STOP -> {
                    foreground.value = false
                    if (AppLockPolicy.shouldLockOnStop(enabled)) {
                        locked.value = true
                        if (!credentialPending.value) {
                            authenticating.value = false
                            authenticationSucceeded.value = false
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Apply either authentication result only while foregrounded. This also handles Keyguard,
    // whose result can arrive immediately before this activity's ON_RESUME callback.
    LaunchedEffect(enabled, foreground.value, authenticationSucceeded.value) {
        if (enabled && foreground.value && authenticationSucceeded.value && locked.value) {
            locked.value = false
            authenticationSucceeded.value = false
            errorMessage.value = null
        }
    }

    LaunchedEffect(locked.value, foreground.value, enabled, activity) {
        if (enabled && locked.value && foreground.value && activity != null &&
            !authenticating.value && !credentialPending.value && !authenticationSucceeded.value
        ) {
            authenticate()
        }
    }

    if (AppLockPolicy.canShowContent(enabled, locked.value, foreground.value)) {
        content()
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.app_lock_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                text = stringResource(R.string.app_lock_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Button(
                onClick = ::authenticate,
                modifier = Modifier.padding(top = 24.dp),
            ) {
                Text(stringResource(R.string.app_lock_unlock))
            }
            if (biometricAvailable && credentialAvailable) {
                TextButton(
                    onClick = ::launchDeviceCredential,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.app_lock_use_credential))
                }
            }
            errorMessage.value?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
