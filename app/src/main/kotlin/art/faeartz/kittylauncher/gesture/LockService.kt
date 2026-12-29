package art.faeartz.kittylauncher.gesture

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import art.faeartz.kittylauncher.apps.HiddenService

/**
 * Sperrt den Bildschirm, sonst nichts: ohne Ereignisse und ohne Fensterinhalte. Android erlaubt das nur einem Dienst der
 * Bedienungshilfen; als Geräteadministrator gesperrt, verlangte das Handy danach immer die PIN statt des Fingers.
 */
class LockService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { gone(); return super.onUnbind(intent) }
    override fun onDestroy() { gone(); super.onDestroy() }
    private fun gone() { if (instance === this) instance = null }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    companion object {
        @Volatile private var instance: LockService? = null
        val ready get() = instance != null

        /** false: der Dienst ist in den Bedienungshilfen noch aus. */
        fun lock(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false

        /**
         * Beim Start der App: zeigt den Dienst, wenn eine Geste ihn braucht. Nimmt ihn nie weg, denn erlauben darf man
         * ihn auch, bevor man eine Geste wählt.
         */
        fun restore(context: Context, needed: Boolean) {
            if (needed || HiddenService.always(context)) HiddenService.show(context, LockService::class.java, true)
        }

        /** Nach dem Ändern einer Geste: nur wer die letzte Sperr-Geste wegnimmt, schaltet auch den Dienst aus. */
        fun gestureChanged(context: Context, before: Boolean, after: Boolean) {
            if (before || after) setAvailable(context, after)
        }

        /** In den Bedienungshilfen steht er nur, solange er gebraucht wird (vor Android 14 immer). false schaltet ihn auch aus. */
        fun setAvailable(context: Context, on: Boolean) {
            if (!on) instance?.disableSelf()
            HiddenService.show(context, LockService::class.java, on)
        }
    }
}
