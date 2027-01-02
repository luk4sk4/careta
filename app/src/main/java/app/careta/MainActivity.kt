package app.careta

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.careta.core.tr
import app.careta.data.Store
import app.careta.ui.Away
import app.careta.ui.Gate
import app.careta.ui.UNLOCKS
import app.careta.ui.canLock
import app.careta.work.Watcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val store by lazy { Store.get(this) }
    private var open by mutableStateOf(false)
    /** Went to the file picker unlocked. */
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        open = !locks()
        setContent { Gate(store, open, ::unlock) }
        if (!open) unlock()
    }

    override fun onStart() {
        super.onStart()
        // Getting the watcher ready takes longer than drawing the first screen, which doesn't need it.
        if (store.now.ready) lifecycleScope.launch(Dispatchers.Default) { Watcher.start(applicationContext) }
        if (left && !Away.out && locks()) { open = false; unlock() }
        left = false; Away.back()
    }

    override fun onStop() {
        super.onStop()
        if (!locks() || isChangingConfigurations) return
        if (Away.out) left = true else open = false
    }

    private fun locks() = store.now.settings.lock && canLock(this)

    private fun unlock() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { open = true }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(tr("Unlock Careta")).setAllowedAuthenticators(UNLOCKS).build(),
        )
    }
}
