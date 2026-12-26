package app.careta

import app.careta.core.tr
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.careta.data.Store
import app.careta.ui.App
import app.careta.ui.Away
import app.careta.ui.CaretaTheme
import app.careta.ui.Locked
import app.careta.work.Watcher

class MainActivity : FragmentActivity() {
    private val store by lazy { Store.get(this) }
    private var open by mutableStateOf(false)
    /** Went to the file picker unlocked. */
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        open = !store.now.settings.lock
        setContent { CaretaTheme { if (open) App(store) else Locked(::unlock) } }
        if (!open) unlock()
    }

    override fun onStart() {
        super.onStart()
        if (store.now.ready) Watcher.start(this)
        if (left && !Away.out && store.now.settings.lock) { open = false; unlock() }
        left = false; Away.back()
    }

    override fun onStop() {
        super.onStop()
        if (!store.now.settings.lock || isChangingConfigurations) return
        if (Away.out) left = true else open = false
    }

    private fun unlock() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { open = true }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(tr("Unlock Careta")).setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).build(),
        )
    }
}
