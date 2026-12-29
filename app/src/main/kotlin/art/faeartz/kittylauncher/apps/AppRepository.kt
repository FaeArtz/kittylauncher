package art.faeartz.kittylauncher.apps

import art.faeartz.kittylauncher.ui.tr
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.Paint
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.icons.IconPack
import art.faeartz.kittylauncher.icons.PixelApps
import art.faeartz.kittylauncher.icons.PixelArt
import art.faeartz.kittylauncher.icons.PixelPack
import art.faeartz.kittylauncher.icons.PixelStyle
import art.faeartz.kittylauncher.icons.IconStore
import art.faeartz.kittylauncher.linux.DesktopEntry
import art.faeartz.kittylauncher.linux.GuestFs
import art.faeartz.kittylauncher.linux.LinuxIcons
import art.faeartz.kittylauncher.terminal.TerminalActivity
import art.faeartz.kittylauncher.ui.Style
import art.faeartz.kittylauncher.wayland.LinuxService
import com.caverock.androidsvg.SVG
import java.io.File
import kotlin.concurrent.thread

/** Findet, zeigt und startet Apps: Android-Apps über den PackageManager, Linux-Apps aus dem Rootfs. */
class AppRepository(private val context: Context) {
    private val app get() = context.applicationContext as KittyApp
    private val pm get() = context.packageManager
    private val icons = LruCache<String, ImageBitmap>(300)
    private val iconPx = (48 * context.resources.displayMetrics.density).toInt()

    /** Pack und Name des Satzes gehören zusammen: wer ein Icon lädt, nimmt beides auf einmal, sonst mischt es sich beim Wechseln. */
    private class IconSet(val name: String, val pack: IconPack?, val pixel: PixelStyle? = null, val drawn: PixelPack? = null) { fun key(k: String) = "$name|$k" }
    @Volatile private var set = IconSet("", null)

    /** Pixel-Packs aus dem Store und eigene. */
    val iconStore by lazy { IconStore(context, app.widgets.storeClient) }

    /** Prüft, ob noch das richtige Icon-Pack geladen ist: anderes gewählt, aktualisiert, entfernt, neuer Tag (IO). */
    @Synchronized fun refreshIcons() {
        val id = app.prefs.iconPack
        val pixel = PixelStyle.of(id)
        iconStore.open(id)?.let { (name, p) -> set = IconSet(name, null, p.style, p); Style.iconSet = name; return }
        val stamp = id?.takeIf { pixel == null }?.let { runCatching { pm.getPackageInfo(it, 0).lastUpdateTime }.getOrNull() }
        set = if (pixel != null) IconSet(pixel.id, null, pixel) else if (id == null || stamp == null) IconSet("", null) else {
            val name = "$id@$stamp"
            val p = set.pack.takeIf { set.name.substringBefore('#') == name } ?: IconPack.open(context, id)
            if (p == null) IconSet("", null) else IconSet(if (p.filter.dated) "$name#${java.time.LocalDate.now()}" else name, p)
        }
        Style.iconSet = set.name
    }

    /** Bild aus dem Pack, wenn es die App kennt. */
    private fun packed(p: IconPack?, item: LaunchItem): Bitmap? {
        if (p == null) return null
        return when (item) {
            is LaunchItem.AndroidApp -> p.app(item.packageName, item.activity, iconPx)
            is LaunchItem.LinuxApp -> p.named(iconPx, item.entry.icon, item.entry.id, item.entry.name)
            LaunchItem.Terminal -> p.named(iconPx, "terminal")
            LaunchItem.Files -> p.named(iconPx, "files", "file_manager")
            LaunchItem.Settings -> p.named(iconPx, "settings")
            LaunchItem.TermuxApp, is LaunchItem.TermuxShortcut -> p.app(art.faeartz.kittylauncher.termux.Termux.PACKAGE, null, iconPx)
        }
    }

    fun androidApps(): List<LaunchItem.AndroidApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        }
        val roles = HashMap<String, Group>()
        for ((category, group) in AndroidGroups.ROLES) {
            val i = Intent(Intent.ACTION_MAIN).addCategory(category)
            @Suppress("DEPRECATION") runCatching { pm.queryIntentActivities(i, 0) }.getOrNull()?.forEach { roles.putIfAbsent(it.activityInfo.packageName, group) }
        }
        return found.filter { it.activityInfo.packageName != context.packageName }.map {
            LaunchItem.AndroidApp(
                it.loadLabel(pm).toString(), it.activityInfo.packageName, it.activityInfo.name,
                AndroidGroups.of(it.activityInfo.packageName, it.activityInfo.applicationInfo.category, roles[it.activityInfo.packageName]),
            )
        } + profileApps()
    }

    private val launcher get() = context.getSystemService(LauncherApps::class.java)
    private val users get() = context.getSystemService(UserManager::class.java)

    /** Nummer eines Profils, 0 für das eigene. */
    fun userId(u: UserHandle): Long = if (u == Process.myUserHandle()) 0 else users.getSerialNumberForUser(u)
    private fun handle(item: LaunchItem.AndroidApp): UserHandle = if (item.user == 0L) Process.myUserHandle() else users.getUserForSerialNumber(item.user) ?: Process.myUserHandle()

    /** Apps aus dem Arbeitsprofil und anderen Profilen, die Android dem Launcher zeigt. */
    private fun profileApps(): List<LaunchItem.AndroidApp> = runCatching {
        launcher.profiles.filter { it != Process.myUserHandle() }.flatMap { u ->
            val type = if (Build.VERSION.SDK_INT >= 35) runCatching { launcher.getLauncherUserInfo(u)?.userType }.getOrNull() else UserManager.USER_TYPE_PROFILE_MANAGED
            val name = if (type == UserManager.USER_TYPE_PROFILE_MANAGED) tr("work") else tr("second")
            launcher.getActivityList(null, u).map {
                val pkg = it.componentName.packageName
                LaunchItem.AndroidApp(it.label.toString(), pkg, it.componentName.className, AndroidGroups.of(pkg, it.applicationInfo.category, null), userId(u), name)
            }
        }
    }.getOrDefault(emptyList())

    private fun activity(item: LaunchItem.AndroidApp) = launcher.resolveActivity(Intent().setComponent(ComponentName(item.packageName, item.activity)), handle(item))

    fun showInfo(from: Context, item: LaunchItem.AndroidApp) {
        if (item.user != 0L) runCatching { launcher.startAppDetailsActivity(ComponentName(item.packageName, item.activity), handle(item), null, null) }
        else from.openAndroid(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${item.packageName}")))
    }

    /** Android fragt selbst noch einmal nach. */
    fun uninstall(from: Context, item: LaunchItem.AndroidApp) {
        runCatching {
            from.startActivity(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:${item.packageName}"))
                .putExtra(Intent.EXTRA_USER, handle(item)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        /**
         * foot bringt drei Einträge mit; "terminal" in kittylauncher ist schon das Terminal, und Client/Server
         * gehen ohne laufenden Server nicht. Andere Terminals (kitty, konsole …) bleiben drin.
         */
        val HIDDEN_LINUX_APPS = setOf("foot", "footclient", "foot-server")
    }

    /** Mitgelieferte Apps lassen sich nicht deinstallieren. */
    fun removable(item: LaunchItem.AndroidApp): Boolean = runCatching {
        (if (item.user == 0L) pm.getApplicationInfo(item.packageName, 0) else activity(item)!!.applicationInfo).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0
    }.getOrDefault(false)

    /** .desktop aus dem System und aus ~/.local; die Nutzerdatei gewinnt bei gleicher ID. */
    fun linuxApps(): List<LaunchItem.LinuxApp> {
        val root = app.proot.rootfs
        if (!app.proot.installed) return emptyList()
        val byId = linkedMapOf<String, DesktopEntry>()
        for (dir in listOf("/usr/share/applications", "/usr/local/share/applications", "${app.proot.home}/.local/share/applications")) {
            val d = GuestFs.resolve(root, dir) ?: continue
            for (f in d.listFiles().orEmpty().filter { it.name.endsWith(".desktop") }) {
                val id = f.name.removeSuffix(".desktop")
                val text = runCatching { GuestFs.resolve(root, "$dir/${f.name}")?.readText() }.getOrNull() ?: continue
                DesktopEntry.parse(id, text)?.let { byId[id] = it } ?: byId.remove(id)
            }
        }
        return byId.values.filter { it.id !in HIDDEN_LINUX_APPS }.map { LaunchItem.LinuxApp(it) }
    }

    /** Letzte gelesene Liste: der Startbildschirm zeigt sie sofort, statt leer anzufangen. */
    @Volatile var lastItems: List<LaunchItem> = emptyList(); private set

    /** Liest alle Apps neu (IO). */
    fun items(): List<LaunchItem> { refreshIcons(); return readItems().also { lastItems = it } }

    private fun readItems(): List<LaunchItem> = androidApps() + linuxApps() + LaunchItem.Terminal + LaunchItem.Files + LaunchItem.Settings +
        (if (app.termux.installed) listOf(LaunchItem.TermuxApp) + termuxShortcuts.map { LaunchItem.TermuxShortcut(it) } else emptyList())

    /** Zuletzt gelesene ~/.shortcuts; neu erst, wenn der Termux-Reiter aufgeht (ein Lauf kann dauern). */
    @Volatile var termuxShortcuts: List<art.faeartz.kittylauncher.termux.TermuxShortcut> = emptyList(); private set

    /** Liest die Shortcuts neu (IO). Fehlermeldung oder null. */
    fun refreshTermuxShortcuts(): String? {
        val r = app.termux.shortcuts()
        r.getOrNull()?.let { termuxShortcuts = it }
        return r.exceptionOrNull()?.message
    }

    /** Befehl einmalig in Termux (Leiste "tx …"); leer = Termux öffnen. */
    fun runInTermux(from: Context, command: String) {
        app.termux.openSession(from, command.ifBlank { null }, command.ifBlank { "termux" }.take(40))?.let(::toast)
    }

    /** Icon nur, wenn es schon geladen ist; darf im Main-Thread laufen. */
    fun cachedIcon(item: LaunchItem): ImageBitmap? = icons.get(set.key(item.key))

    /** Icon, aus dem Cache oder frisch geladen (IO, nicht im Main-Thread aufrufen). */
    fun icon(item: LaunchItem): ImageBitmap? {
        val now = set
        val key = now.key(item.key)
        icons.get(key)?.let { return it }
        val bmp = now.pixel?.let { pixelIcon(it, item, now.drawn) }?.let { badged(it, item) } ?: packed(now.pack, item) ?: plainIcon(item)?.let { b -> now.pack?.dress(b, item.key, iconPx) ?: b } ?: return null
        bmp.prepareToDraw() // gleich auf die Grafikkarte, nicht erst beim ersten Zeichnen
        return bmp.asImageBitmap().also { icons.put(key, it) }
    }

    /** Die eingebauten Pixel-Symbole, erst gelesen, wenn jemand sie wählt. */
    private val pixelSet = object {
        private val all by lazy { PixelArt.parse(context.assets.open("pixel-icons.txt").use { it.bufferedReader().readText() }) }
        fun of(name: String?) = name?.let(all::get)
    }

    /** Pixel-Icon: das eigene Symbol, sonst das verkleinerte Zeichen der App, sonst das Symbol für ihre Art (IO). */
    private fun pixelIcon(style: PixelStyle, item: LaunchItem, drawn: PixelPack?): Bitmap? {
        val known = when (item) {
            is LaunchItem.AndroidApp -> PixelApps.android(item.packageName, item.activity)
            is LaunchItem.LinuxApp -> PixelApps.named(item.entry.icon, item.entry.id, item.entry.name)
            LaunchItem.Files -> "files"
            LaunchItem.Settings -> "settings"
            LaunchItem.Terminal, LaunchItem.TermuxApp, is LaunchItem.TermuxShortcut -> "terminal"
        }
        drawn?.find((item as? LaunchItem.AndroidApp)?.packageName, known)?.let { return scaled(it.draw(style, item.group)) }
        val group = PixelApps.group(item.group)
        pixelSet.of(known)?.let { return scaled(PixelArt.draw(it, style, item.group)) }
        if (style != PixelStyle.PLAIN) {
            val small = plainIcon(item)?.let { b -> readable(b).let { PixelArt.shrink(pixels(it), it.width, it.height) } }
            if (small != null && small.count { it != 0 } >= 14) return scaled(PixelArt.drawColors(small, style, item.group))
        } else {
            val sign = runCatching { ownIcon(item)?.let(::glyph) }.getOrNull() ?: plainIcon(item)?.let { fit(stencil(it, ::painted)) }
            // [fit] lässt ringsum ein Zehntel frei, das fehlt sonst an Kästchen
            sign?.let { b -> (iconPx / 10).let { e -> Bitmap.createBitmap(b, e, e, b.width - 2 * e, b.height - 2 * e) } }
                ?.let { PixelArt.glyphOf(pixels(it), it.width, it.height) }?.let { return scaled(PixelArt.draw(it, style, item.group)) }
        }
        drawn?.find(null, group)?.let { return scaled(it.draw(style, item.group)) }
        return pixelSet.of(group)?.let { scaled(PixelArt.draw(it, style, item.group)) }
    }

    /** Apps aus dem Arbeitsprofil bleiben auch als Pixel-Icon zu erkennen. */
    private fun badged(b: Bitmap, item: LaunchItem): Bitmap =
        if (item !is LaunchItem.AndroidApp || item.user == 0L) b
        else runCatching { pm.getUserBadgedIcon(android.graphics.drawable.BitmapDrawable(context.resources, b), handle(item)).toBitmap(iconPx, iconPx) }.getOrDefault(b)

    /** Vergrößert um eine ganze Zahl, damit alle Kästchen gleich groß bleiben. */
    private fun scaled(p: art.faeartz.kittylauncher.icons.PixelPicture): Bitmap {
        val out = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        val side = p.size * (iconPx / p.size).coerceAtLeast(1)
        val edge = (iconPx - side) / 2
        Canvas(out).drawBitmap(Bitmap.createBitmap(p.px, p.size, p.size, Bitmap.Config.ARGB_8888), null, android.graphics.Rect(edge, edge, edge + side, edge + side), Paint().apply { isFilterBitmap = false })
        return out
    }

    private fun readable(b: Bitmap) = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b

    /** Das Icon, das die App selbst mitbringt. */
    private fun plainIcon(item: LaunchItem): Bitmap? = runCatching {
        when (item) {
            is LaunchItem.AndroidApp -> if (item.user != 0L) activity(item)!!.getBadgedIcon(0).toBitmap(iconPx, iconPx) else pm.getActivityIcon(ComponentName(item.packageName, item.activity)).toBitmap(iconPx, iconPx)
            is LaunchItem.LinuxApp -> item.entry.icon?.let { LinuxIcons.find(app.proot.rootfs, it) }?.let(::decode)
            LaunchItem.Terminal, LaunchItem.Files, LaunchItem.Settings -> pm.getApplicationIcon(context.packageName).toBitmap(iconPx, iconPx)
            LaunchItem.TermuxApp, is LaunchItem.TermuxShortcut -> pm.getApplicationIcon(art.faeartz.kittylauncher.termux.Termux.PACKAGE).toBitmap(iconPx, iconPx)
        }
    }.getOrNull()

    fun cachedMono(item: LaunchItem): ImageBitmap? = icons.get(set.key("mono:${item.key}"))

    /** Icon als Schablone zum Einfärben: das einfarbige der App (Android 13), sonst aus dem bunten abgeleitet (IO). */
    fun monoIcon(item: LaunchItem): ImageBitmap? {
        val now = set
        val key = now.key("mono:${item.key}")
        icons.get(key)?.let { return it }
        val fromPack = packed(now.pack, item)
        // Icons aus einem Pack haben schon alle dieselbe Größe
        val pixel = now.pixel?.let { pixelIcon(it, item, now.drawn) }
        val bmp = if (pixel != null) stencil(pixel) { px, _, _ -> MonoIcon.shape(px) } else if (fromPack != null) stencil(fromPack) { px, w, h -> MonoIcon.mask(px, w, h) } else runCatching { ownIcon(item)?.let(::glyph) }.getOrNull() ?: plainIcon(item)?.let { fit(stencil(it, ::painted)) }
        return bmp?.asImageBitmap()?.also { icons.put(key, it) }
    }

    /**
     * Das Icon aus den Dateien der App. Was das System liefert, trägt auf manchen Handys (Samsung) schon ein Theme:
     * ein kleines Bild in einer fremden Form, aus der sich kein Zeichen mehr lösen lässt.
     */
    private fun ownIcon(item: LaunchItem): Drawable? {
        val (info, id) = when (item) {
            is LaunchItem.AndroidApp -> if (item.user != 0L) return activity(item)?.getIcon(0) else pm.getActivityInfo(ComponentName(item.packageName, item.activity), 0).let { it.applicationInfo to it.iconResource }
            is LaunchItem.LinuxApp -> return null
            LaunchItem.Terminal, LaunchItem.Files, LaunchItem.Settings -> context.applicationInfo.let { it to it.icon }
            LaunchItem.TermuxApp, is LaunchItem.TermuxShortcut -> pm.getApplicationInfo(art.faeartz.kittylauncher.termux.Termux.PACKAGE, 0).let { it to it.icon }
        }
        return if (id == 0) null else pm.getResourcesForApplication(info).getDrawable(id, null)
    }

    /** Das Zeichen eines Icons, am liebsten das einfarbige, das die App selbst mitbringt (Android 13). */
    private fun glyph(icon: Drawable): Bitmap {
        if (icon !is AdaptiveIconDrawable) return fit(stencil(icon.toBitmap(iconPx, iconPx), ::painted))
        fun layers(vararg l: Drawable?) = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888).also {
            // Ebenen sind 108 Einheiten groß, zu sehen sind die mittleren 72
            val edge = iconPx / 4
            val c = Canvas(it)
            c.clipPath(android.graphics.Path().apply { addRoundRect(0f, 0f, iconPx.toFloat(), iconPx.toFloat(), iconPx * 0.22f, iconPx * 0.22f, android.graphics.Path.Direction.CW) })
            for (d in l) d?.run { setBounds(-edge, -edge, iconPx + edge, iconPx + edge); draw(c) }
        }
        (if (Build.VERSION.SDK_INT >= 33) icon.monochrome else null)?.let { return fit(stencil(layers(it)) { px, _, _ -> MonoIcon.shape(px) }) }
        // Steht das Zeichen frei auf seiner Ebene, braucht es die Fläche dahinter nicht
        val front = layers(icon.foreground)
        if (MonoIcon.cover(pixels(front)) in 0.03f..0.7f) return fit(stencil(front) { px, _, _ -> MonoIcon.shape(px) })
        return fit(stencil(layers(icon.background, icon.foreground)) { px, w, h -> MonoIcon.mask(px, w, h) })
    }

    /** Fertig gemaltes Icon ohne Ebenen. */
    private fun painted(px: IntArray, w: Int, h: Int) = MonoIcon.mask(px, w, h, rim = true)

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun stencil(icon: Bitmap, of: (IntArray, Int, Int) -> IntArray): Bitmap {
        val b = readable(icon)
        return Bitmap.createBitmap(of(pixels(b), b.width, b.height), b.width, b.height, Bitmap.Config.ARGB_8888)
    }

    /** Alle Zeichen gleich groß und in der Mitte, egal wie viel Rand die App gelassen hat. */
    private fun fit(b: Bitmap): Bitmap {
        val (l, t, r, u) = MonoIcon.bounds(pixels(b), b.width, b.height) ?: return b
        val out = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        val s = (iconPx * 0.8f / maxOf(r - l, u - t)).coerceAtMost(2.5f)
        val w = (r - l) * s / 2; val h = (u - t) * s / 2; val m = iconPx / 2f
        Canvas(out).drawBitmap(b, android.graphics.Rect(l, t, r, u), android.graphics.RectF(m - w, m - h, m + w, m + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** Icon einer Android-App nach Paketname, für `Image { src: "app:org.pkg" }` in Widgets (IO). */
    fun packageIcon(pkg: String): ImageBitmap? {
        val now = set
        val key = now.key("pkg:$pkg")
        icons.get(key)?.let { return it }
        val bmp = now.drawn?.find(pkg, PixelApps.android(pkg))?.let { scaled(it.draw(now.drawn.style, Group.Other)) }
            ?: now.pixel?.let { s -> pixelSet.of(PixelApps.android(pkg))?.let { scaled(PixelArt.draw(it, s)) } } ?: now.pack?.app(pkg, null, iconPx) ?: runCatching { pm.getApplicationIcon(pkg).toBitmap(iconPx, iconPx) }.getOrNull() ?: return null
        return bmp.asImageBitmap().also { icons.put(key, it) }
    }

    private fun decode(file: File): Bitmap? =
        if (file.name.endsWith(".svg")) {
            val svg = file.inputStream().use { SVG.getFromInputStream(it) }
            // Ohne viewBox würde die Zeichnung nicht mitwachsen und klein in der Ecke stehen
            if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
            svg.documentWidth = iconPx.toFloat()
            svg.documentHeight = iconPx.toFloat()
            Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= iconPx) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }

    /**
     * Die App steht sofort in voller Größe da, statt über den Launcher zu gleiten. Eigene Übergänge ("keiner")
     * ignoriert Android beim Wechsel zu einer anderen App, einen ab voller Größe wachsenden nicht.
     */
    private fun direct(from: Context) = (from as? android.app.Activity)?.window?.decorView?.takeIf { it.width > 0 }?.let {
        android.app.ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle()
    }

    fun launch(from: Context, item: LaunchItem) {
        when (item) {
            is LaunchItem.AndroidApp -> if (item.user != 0L) {
                // Ist das Arbeitsprofil pausiert, fragt Android selbst, ob es wieder angehen soll
                runCatching { launcher.startMainActivity(ComponentName(item.packageName, item.activity), handle(item), null, direct(from)) }
                    .onFailure { toast(tr("{} does not start: {}", item.label, it.message)) }
            } else runCatching {
                from.startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(ComponentName(item.packageName, item.activity))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    direct(from),
                )
            }
            is LaunchItem.LinuxApp -> launchLinux(from, item.entry)
            LaunchItem.Terminal -> from.startActivity(TerminalActivity.intent(from), direct(from))
            LaunchItem.Files -> from.startActivity(Intent(from, art.faeartz.kittylauncher.files.FilesActivity::class.java), direct(from))
            LaunchItem.Settings -> from.startActivity(Intent(from, SettingsActivity::class.java), direct(from))
            LaunchItem.TermuxApp -> app.termux.openSession(from, null, "termux")?.let(::toast)
            is LaunchItem.TermuxShortcut -> app.termux.runShortcut(from, item.shortcut)?.let(::toast)
        }
    }

    private fun launchLinux(from: Context, entry: DesktopEntry) {
        val command = entry.argv().joinToString(" ") { art.faeartz.kittylauncher.agent.Shell.quote(it) }
        if (entry.terminal) {
            from.startActivity(TerminalActivity.intent(from, command, entry.name, columns = art.faeartz.kittylauncher.terminal.TermFont.columnsFor(entry.argv())), direct(from))
            return
        }
        // Ohne Schrift beenden sich foot & Co. still. Das Image bringt keine mit; installiert wird nur nach
        // pacmans eigener Rückfrage im Terminal.
        if (!hasFonts()) {
            val name = art.faeartz.kittylauncher.agent.Shell.quote(entry.name)
            from.startActivity(TerminalActivity.intent(from, null, "font", rootCommand =
                "echo \"→ \"$name\" needs a font, there is none in Arch yet.\"; " +
                    "pacman -Syu --needed ${art.faeartz.kittylauncher.linux.Packages.BASE_FONTS.joinToString(" ")} && echo \"→ done, tap \"$name\" again\""))
            return
        }
        // Compositor muss laufen, bevor das Programm seinen Socket sucht
        LinuxService.start(from)
        app.proot.prepare()
        thread(name = "linux-app", isDaemon = true) {
            runCatching {
                val p = app.proot.process(app.proot.asUser("exec $command"), keepChildren = true).start()
                val tail = ArrayDeque<String>()
                p.inputStream.bufferedReader().forEachLine {
                    Log.i("kitty-app", "${entry.id}: $it")
                    if (it.isNotBlank()) { tail.addLast(it); if (tail.size > 5) tail.removeFirst() }
                }
                val code = p.waitFor()
                Log.i("kitty-app", "${entry.id} exited: $code")
                // Sonst sieht man nur: nichts passiert
                if (code != 0) toast(tr("{} quit (exit {})", entry.name, code) + (tail.lastOrNull()?.let { ":\n${it.take(200)}" } ?: ""))
            }.onFailure {
                Log.w("kitty-app", "${entry.id} does not start", it)
                toast(tr("{} does not start: {}", entry.name, it.message))
            }
        }
    }

    private fun toast(text: String) = android.os.Handler(android.os.Looper.getMainLooper()).post {
        android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show()
    }

    /** Irgendeine Schriftdatei mit Buchstaben, die fontconfig findet. */
    fun hasFonts(): Boolean = File(app.proot.rootfs, "usr/share/fonts").walkTopDown().maxDepth(4)
        .any { it.isFile && art.faeartz.kittylauncher.linux.Packages.isTextFont(it.name) }

    fun agentInstalled(agent: Agent): Boolean =
        listOf("/usr/bin/", "/usr/local/bin/", "${app.proot.home}/.local/bin/").any {
            GuestFs.resolve(app.proot.rootfs, it + agent.binary)?.isFile == true
        }

    fun ask(from: Context, agent: Agent, prompt: String) {
        if (!agent.takesPrompt && prompt.isNotBlank()) {
            app.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(tr("question"), prompt.trim()))
            toast(tr("{} can't take a question at the start. it's copied, paste it there", agent.label))
        }
        if (app.prefs.agentBackend == "termux") {
            val run = agent.command(prompt)
            val cmd = art.faeartz.kittylauncher.termux.TermuxIntents.agentCommand(agent.binary, agent.npmPackage, agent.label, run)
            app.termux.openSession(from, cmd, agent.label)?.let(::toast)
            return
        }
        // Installieren als root vor der Benutzer-Shell (geht auch ohne sudo), starten als Benutzer
        val installed = agentInstalled(agent)
        val rootPart = if (installed) null else "echo '→ installing ${agent.label}…' && ${agent.install}"
        from.startActivity(TerminalActivity.intent(from, agent.runOrHint(prompt), agent.label, rootCommand = rootPart))
    }

}
