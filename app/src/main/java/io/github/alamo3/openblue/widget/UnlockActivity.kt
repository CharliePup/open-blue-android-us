package io.github.alamo3.openblue.widget

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.confirmIdentity
import kotlinx.coroutines.launch

/**
 * The widget's Unlock button while "Confirm before unlocking" is on: only the fingerprint prompt,
 * over the home screen. Confirming sends the command in the background; the app never opens.
 */
class UnlockActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = SecureStore(this).vehicle?.nickname?.ifBlank { null } ?: "your car"
        confirmIdentity("Unlock $name", "Confirm it's you", onCancelled = ::finish) {
            WidgetAction.send(this, WidgetAction.UNLOCK)
            lifecycleScope.launch {
                try { CarWidget.updateAll(applicationContext) } finally { finish() }
            }
        }
    }
}
