package art.faeartz.kittylauncher.cover

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.widget.RemoteViews
import art.faeartz.kittylauncher.HomeActivity
import art.faeartz.kittylauncher.R
import art.faeartz.kittylauncher.ui.Palette

/**
 * Widget für das Cover-Display der Galaxy-Z-Flip-Handys: Uhr, Datum, und ein Tipp öffnet kittylauncher dort.
 * Samsung lässt außen keinen fremden Launcher als Startseite zu, ein Widget darf aber Apps auf Display 1 starten
 * (developer.samsung.com/codelab/galaxy-z/widget-flex-window.html).
 */
class CoverWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { manager.updateAppWidget(it, views(context)) }

    companion object {
        /** So heißt das äußere Display bei Samsung immer; 0 ist das große. */
        private const val COVER = 1

        /** Nach einem Theme-Wechsel neu färben. */
        fun refresh(context: Context) {
            runCatching {
                val m = AppWidgetManager.getInstance(context) ?: return
                val ids = m.getAppWidgetIds(ComponentName(context, CoverWidget::class.java))
                if (ids.isNotEmpty()) m.updateAppWidget(ids, views(context))
            }
        }

        internal fun views(context: Context) = RemoteViews(context.packageName, R.layout.cover_widget).apply {
            val t = Palette.theme
            setInt(R.id.cover_root, "setBackgroundColor", t.background or Palette.OPAQUE)
            setTextColor(R.id.cover_clock, t.accent or Palette.OPAQUE)
            setTextColor(R.id.cover_date, t.second or Palette.OPAQUE)
            setTextColor(R.id.cover_open, t.foreground or Palette.OPAQUE)
            setOnClickPendingIntent(R.id.cover_root, open(context))
        }

        private fun open(context: Context): PendingIntent {
            val intent = Intent(context, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val cover = context.getSystemService(DisplayManager::class.java)?.getDisplay(COVER) != null
            val options = if (cover) ActivityOptions.makeBasic().setLaunchDisplayId(COVER).toBundle() else null
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE, options)
        }
    }
}
