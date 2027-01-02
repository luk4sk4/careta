package app.careta.share

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.careta.data.Store
import app.careta.ui.Bars
import app.careta.ui.Cloak
import app.careta.ui.TextScreen
import app.careta.ui.looks

/** Opens with text from another app: shared, or chosen and sent with the menu that also has Copy. That one can put the result in its place. */
class TextActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val chosen = intent.action == Intent.ACTION_PROCESS_TEXT
        val text = (if (chosen) intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) else intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString().orEmpty()
        val replace = if (chosen && !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)) { new: String -> setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, new)); finish() } else null
        val store = Store.get(this)
        setContent { Cloak(looks[store.now.today().slot].palette) { Bars(dark = true); TextScreen(store, text, replace, onClose = ::finish) } }
    }
}
