package art.faeartz.kittylauncher.icons

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.time.LocalDate

/** Ein installiertes Icon-Pack. Gelesen werden nur seine Bilder und Listen, Code daraus läuft nie. */
class IconPack private constructor(val id: String, private val res: Resources, val filter: AppFilter) {
    private fun drawable(name: String, px: Int): Bitmap? {
        @Suppress("DiscouragedApi") // die Namen stehen erst in der appfilter.xml
        val r = res.getIdentifier(name, "drawable", id).takeIf { it != 0 } ?: return null
        return runCatching { ResourcesCompat.getDrawable(res, r, null)?.toBitmap(px, px) }.getOrNull()
    }

    fun app(pkg: String, activity: String?, px: Int): Bitmap? =
        filter.of(pkg, activity, LocalDate.now().dayOfMonth).firstNotNullOfOrNull { drawable(it, px) }

    fun named(px: Int, vararg names: String?): Bitmap? = filter.named(*names)?.let { drawable(it, px) }

    /** Zieht einem fremden Icon das Kleid des Packs an; ohne Vorgaben im Pack bleibt es, wie es ist. */
    fun dress(icon: Bitmap, key: String, px: Int): Bitmap {
        fun pick(l: List<String>) = l.takeIf { it.isNotEmpty() }?.let { drawable(it[Math.floorMod(key.hashCode(), it.size)], px) }
        val back = pick(filter.backs)
        val mask = pick(filter.masks)
        val over = pick(filter.overs)
        if (back == null && mask == null && over == null) return icon
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val edge = px * (1 - filter.scale) / 2
        val soft = if (icon.config == Bitmap.Config.HARDWARE) icon.copy(Bitmap.Config.ARGB_8888, false) else icon
        c.drawBitmap(soft, null, RectF(edge, edge, px - edge, px - edge), paint)
        // Die Maske schneidet weg, wo sie deckt; die Fläche kommt erst danach dahinter
        mask?.let { paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT); c.drawBitmap(it, 0f, 0f, paint) }
        back?.let { paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER); c.drawBitmap(it, 0f, 0f, paint) }
        paint.xfermode = null
        over?.let { c.drawBitmap(it, 0f, 0f, paint) }
        return out
    }

    companion object {
        /** Liest das Pack (IO); null, wenn es fehlt oder nichts Brauchbares enthält. */
        fun open(context: Context, id: String): IconPack? = runCatching {
            val res = context.packageManager.getResourcesForApplication(id)
            @Suppress("DiscouragedApi") val xml = res.getIdentifier("appfilter", "xml", id)
            val filter = AppFilter()
            if (xml != 0) res.getXml(xml).use { read(it, filter) }
            else res.assets.open("appfilter.xml").use { s -> read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(s, null) }, filter) }
            IconPack(id, res, filter).takeIf { filter.size > 0 || filter.backs.isNotEmpty() }
        }.onFailure { Log.w("kitty-icons", "$id: $it") }.getOrNull()

        private fun read(p: XmlPullParser, into: AppFilter) {
            // Ein Tippfehler weit hinten in der Liste soll nicht das ganze Pack kosten
            runCatching {
                while (p.next() != XmlPullParser.END_DOCUMENT) if (p.eventType == XmlPullParser.START_TAG) into.tag(p.name) { p.getAttributeValue(null, it) }
            }.onFailure { Log.w("kitty-icons", "appfilter: $it") }
        }
    }
}

object IconPacks {
    data class Found(val id: String, val label: String)

    /** Woran sich Icon-Packs zu erkennen geben; dieselben stehen unter `queries` im Manifest. */
    private val MARKS = listOf(
        Intent("org.adw.launcher.THEMES"), Intent("org.adw.launcher.icons.ACTION_PICK_ICON"), Intent("com.novalauncher.THEME"),
        Intent("com.gau.go.launcherex.theme"), Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
    )

    /** Alle installierten Packs (IO). */
    fun installed(context: Context): List<Found> {
        val pm = context.packageManager
        return MARKS.flatMap { i -> @Suppress("DEPRECATION") runCatching { pm.queryIntentActivities(i, PackageManager.MATCH_ALL) }.getOrDefault(emptyList()) }
            .map { it.activityInfo.packageName }.distinct().filter { it != context.packageName }
            .map { Found(it, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() }.getOrDefault(it)) }.sortedBy { it.label.lowercase() }
    }
}
