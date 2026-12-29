package art.faeartz.kittylauncher.owl

import art.faeartz.kittylauncher.ui.tr
import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import art.faeartz.kittylauncher.KittyApp
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Normale Android-Widgets anderer Apps auf den Seiten. In der Kachel steht, welches es ist ("android:paket/klasse"),
 * die Nummer, die Android dafür vergibt, gilt nur auf diesem Handy und liegt darum extra (nicht in Sicherungen).
 */
class AndroidWidgets(private val app: KittyApp) {
    class Entry(val info: AppWidgetProviderInfo, val app: String, val label: String, val about: String?, val w: Int, val h: Int)

    private val manager get() = AppWidgetManager.getInstance(app)
    private val ids = app.getSharedPreferences("androidWidgets", Context.MODE_PRIVATE)
    private val host = object : AppWidgetHost(app, HOST) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = HeldWidgetView(context)
        /** App aktualisiert oder entfernt. */
        override fun onProvidersChanged() { changes++ }
    }
    /** Zählt neue Nummern und geänderte Apps, damit die Kacheln neu nachsehen. */
    var changes by mutableIntStateOf(0); private set
    private var listening = false

    /** Aktualisierungen kommen nur an, solange die Startseite zu sehen ist; danach holt Android sie nach. */
    fun listen(on: Boolean) {
        if (on == listening || on && ids.all.isEmpty()) return
        listening = on
        runCatching { if (on) host.startListening() else host.stopListening() }.onFailure { Log.w(TAG, "host", it) }
    }

    /** Nummern ohne Kachel zurückgeben: abgebrochen eingerichtet oder der Launcher ging dabei zu. */
    fun tidy(placed: Set<String>) {
        for (gone in ids.all.keys - placed) forget(gone)
        val used = ids.all.values.toSet()
        runCatching { host.appWidgetIds.filter { it !in used }.forEach(host::deleteAppWidgetId) }
    }

    fun id(instance: String): Int? = ids.getInt(instance, 0).takeIf { it != 0 }
    fun info(instance: String): AppWidgetProviderInfo? = id(instance)?.let { runCatching { manager.getAppWidgetInfo(it) }.getOrNull() }

    fun view(context: Context, instance: String): HeldWidgetView? {
        val info = info(instance) ?: return null
        listen(true)
        return runCatching { host.createView(context, id(instance)!!, info) as HeldWidgetView }.onFailure { Log.w(TAG, "view", it) }.getOrNull()
    }

    fun forget(instance: String) {
        id(instance)?.let { runCatching { host.deleteAppWidgetId(it) } }
        ids.edit().remove(instance).apply()
    }

    /** Alles, was die Apps anbieten, auch aus dem Arbeitsprofil (IO). */
    fun entries(cell: Float): List<Entry> {
        val users = app.getSystemService(android.os.UserManager::class.java).userProfiles
        val pm = app.packageManager
        return users.flatMap { runCatching { manager.getInstalledProvidersForProfile(it) }.getOrDefault(emptyList()) }
            .filter { it.provider.packageName != app.packageName && it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { i ->
                val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(i.provider.packageName, 0)).toString() }.getOrDefault(i.provider.packageName)
                val (w, h) = cells(i, cell)
                Entry(i, name, i.loadLabel(pm).ifBlank { name }, if (Build.VERSION.SDK_INT >= 31) i.loadDescription(app)?.toString()?.ifBlank { null } else null, w, h)
            }.sortedWith(compareBy({ it.app.lowercase() }, { it.label.lowercase() }))
    }

    /** Pixel der App in Zellen von [cell] Pixeln. */
    private fun cells(i: AppWidgetProviderInfo, cell: Float): Pair<Int, Int> = size(i.minWidth, cell) to size(i.minHeight, cell)

    // ---- Hinzufügen: Nummer holen, Android um Erlaubnis fragen, die App einrichten lassen ----

    private class Pending(val id: Int, val info: AppWidgetProviderInfo, val done: (Int) -> Unit)
    private var pending: Pending? = null

    fun add(from: Activity, e: Entry, page: Int, rows: Int, onDone: () -> Unit) = bind(from, e.info) { id ->
        val p = app.widgets.add(PREFIX + e.info.provider.flattenToString(), e.w, e.h, page, GRID_COLS, rows)
        remember(p.instance, id)
        onDone()
    }

    /** Kachel aus einer Sicherung: dasselbe Widget auf diesem Handy neu einrichten. */
    fun again(from: Activity, p: Placement) {
        val which = ComponentName.unflattenFromString(p.widget.removePrefix(PREFIX))
        val info = runCatching { manager.installedProviders }.getOrDefault(emptyList()).firstOrNull { it.provider == which }
        if (info == null) toast(tr("the app of this widget is not installed")) else bind(from, info) { remember(p.instance, it) }
    }

    /** Einstellungen des Widgets, wenn die App welche hat. */
    fun configurable(instance: String): Boolean = info(instance)?.let { it.configure != null && (Build.VERSION.SDK_INT < 28 || it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0) } == true
    fun configure(from: Activity, instance: String) { id(instance)?.let { openConfigure(from, it) } }

    private fun remember(instance: String, id: Int) {
        ids.edit().putInt(instance, id).apply()
        changes++
        listen(true)
    }

    private fun bind(from: Activity, info: AppWidgetProviderInfo, done: (Int) -> Unit) {
        cancel()
        val id = runCatching { host.allocateAppWidgetId() }.getOrElse { toast(tr("android gives no widget: {}", it.message)); return }
        val p = Pending(id, info, done)
        pending = p
        if (runCatching { manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)) { bound(from, p); return }
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
        @Suppress("DEPRECATION") runCatching { from.startActivityForResult(ask, ASK_BIND) }.onFailure { cancel(); toast(tr("your phone doesn't let other launchers add widgets")) }
    }

    private fun bound(from: Activity, p: Pending) {
        val optional = Build.VERSION.SDK_INT >= 28 && p.info.widgetFeatures.let {
            val both = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
            it and both == both
        }
        if (p.info.configure == null || optional) finish(p) else if (!openConfigure(from, p.id)) { cancel(); toast(tr("the app did not open its settings")) }
    }

    private fun openConfigure(from: Activity, id: Int): Boolean =
        runCatching { host.startAppWidgetConfigureActivityForResult(from, id, 0, ASK_CONFIGURE, null) }.onFailure { Log.w(TAG, "configure", it) }.isSuccess

    private fun finish(p: Pending) { pending = null; p.done(p.id) }

    private fun cancel() { pending?.let { runCatching { host.deleteAppWidgetId(it.id) } }; pending = null }

    /** Antwort auf eine der beiden Fragen; true, wenn sie hierher gehört. */
    fun result(from: Activity, request: Int, code: Int): Boolean {
        if (request != ASK_BIND && request != ASK_CONFIGURE) return false
        // Ohne wartendes Widget war es nur eine Änderung an einem, das schon liegt
        val p = pending ?: return true
        if (code != Activity.RESULT_OK) cancel() else if (request == ASK_BIND) bound(from, p) else finish(p)
        return true
    }

    private fun toast(t: String) = android.widget.Toast.makeText(app, t, android.widget.Toast.LENGTH_LONG).show()

    companion object {
        const val PREFIX = "android:"
        private const val TAG = "kitty-widgets"
        private const val HOST = 0x6b17
        private const val ASK_BIND = 0x6b18
        private const val ASK_CONFIGURE = 0x6b19
        fun of(widget: String) = widget.startsWith(PREFIX)
        /** Zellen für eine Länge; etwas zu groß darf es sein, die App stopft es dann selbst zusammen. */
        fun size(px: Int, cell: Float): Int = ceil(px / cell - 0.15f).toInt().coerceIn(1, GRID_COLS)
    }
}

/** Erkennt das lange Drücken, auch wenn der Finger auf einem Knopf des Widgets liegt. */
class HeldWidgetView(context: Context) : AppWidgetHostView(context) {
    var onHold: () -> Unit = {}
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var x = 0f
    private var y = 0f
    private var held = false
    private val hold = Runnable { held = true; cancelLongPress(); onHold() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = false; x = e.x; y = e.y; removeCallbacks(hold); postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong()) }
            MotionEvent.ACTION_MOVE -> if (hypot(e.x - x, e.y - y) > slop) removeCallbacks(hold)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(hold)
        }
        // Nach dem langen Drücken soll das Loslassen keinen Knopf auslösen
        if (held && e.actionMasked == MotionEvent.ACTION_UP) e.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(e)
        return true
    }

    override fun onDetachedFromWindow() { removeCallbacks(hold); super.onDetachedFromWindow() }

    private var told = SizeF(0f, 0f)

    /** Sagt der App, wie viel Platz sie hat (dp). */
    fun fit(w: Float, h: Float) {
        if (told.width == w && told.height == h) return
        told = SizeF(w, h)
        if (Build.VERSION.SDK_INT >= 31) updateAppWidgetSize(Bundle(), listOf(told))
        else @Suppress("DEPRECATION") updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
    }
}
