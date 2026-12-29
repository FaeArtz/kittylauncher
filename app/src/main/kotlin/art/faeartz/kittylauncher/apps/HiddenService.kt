package art.faeartz.kittylauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import art.faeartz.kittylauncher.R

/**
 * Eine Bedienungshilfe, die nur in Androids Liste steht, solange man sie braucht. Android 10 liest diese Liste aber nur
 * beim Start des Handys oder wenn sich eine ganze App ändert, nicht wenn nur ein Dienst dazukommt (im Emulator
 * nachgestellt). Auf älteren Versionen stehen die Dienste darum immer da, aus sind sie trotzdem, bis der Mensch sie
 * einschaltet. Ab Android 14 bleiben sie bis dahin verborgen.
 */
internal object HiddenService {
    fun always(c: Context) = c.resources.getBoolean(R.bool.accessibility_listed)

    fun show(c: Context, service: Class<*>, on: Boolean) {
        val name = ComponentName(c, service)
        val want = if (on || always(c)) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val now = c.packageManager.getComponentEnabledSetting(name)
        // DEFAULT heißt: wie im Manifest
        val same = now == want || now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && (want == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) == always(c)
        if (!same) c.packageManager.setComponentEnabledSetting(name, want, PackageManager.DONT_KILL_APP)
    }
}
