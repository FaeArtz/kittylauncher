package art.faeartz.kittylauncher.gesture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityEvent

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

        /** In den Bedienungshilfen steht er nur, solange ihn eine Geste braucht. */
        fun setAvailable(context: Context, on: Boolean) {
            if (!on) instance?.disableSelf()
            val c = ComponentName(context, LockService::class.java)
            val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (context.packageManager.getComponentEnabledSetting(c) != want)
                context.packageManager.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
        }
    }
}
