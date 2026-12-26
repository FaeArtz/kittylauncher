package art.faeartz.kittylauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.agent.Agent
import art.faeartz.kittylauncher.icons.IconPack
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
    private class IconSet(val name: String, val pack: IconPack?) { fun key(k: String) = "$name|$k" }
    @Volatile private var set = IconSet("", null)

    /** Prüft, ob noch das richtige Icon-Pack geladen ist: anderes gewählt, aktualisiert, entfernt, neuer Tag (IO). */
    @Synchronized fun refreshIcons() {
        val id = app.prefs.iconPack
        val stamp = id?.let { runCatching { pm.getPackageInfo(it, 0).lastUpdateTime }.getOrNull() }
        set = if (id == null || stamp == null) IconSet("", null) else {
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
        }
    }

    companion object {
        /**
         * foot bringt drei Einträge mit; "terminal" in kittylauncher ist schon das Terminal, und Client/Server
         * gehen ohne laufenden Server nicht. Andere Terminals (kitty, konsole …) bleiben drin.
         */
        val HIDDEN_LINUX_APPS = setOf("foot", "footclient", "foot-server")
    }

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
        val bmp = packed(now.pack, item) ?: plainIcon(item)?.let { b -> now.pack?.dress(b, item.key, iconPx) ?: b } ?: return null
        bmp.prepareToDraw() // gleich auf die Grafikkarte, nicht erst beim ersten Zeichnen
        return bmp.asImageBitmap().also { icons.put(key, it) }
    }

    /** Das Icon, das die App selbst mitbringt. */
    private fun plainIcon(item: LaunchItem): Bitmap? = runCatching {
        when (item) {
            is LaunchItem.AndroidApp -> pm.getActivityIcon(ComponentName(item.packageName, item.activity)).toBitmap(iconPx, iconPx)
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
        val own = if (fromPack == null && android.os.Build.VERSION.SDK_INT >= 33 && item is LaunchItem.AndroidApp) runCatching {
            (pm.getActivityIcon(ComponentName(item.packageName, item.activity)) as? android.graphics.drawable.AdaptiveIconDrawable)?.monochrome
        }.getOrNull() else null
        val bmp = if (own != null) Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888).also {
            // Ebenen sind 108 Einheiten groß, zu sehen sind die mittleren 72
            val edge = iconPx / 4
            own.setBounds(-edge, -edge, iconPx + edge, iconPx + edge)
            own.draw(Canvas(it))
        } else (fromPack ?: plainIcon(item))?.let { full ->
            val b = full.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            Bitmap.createBitmap(MonoIcon.mask(px, b.width, b.height), b.width, b.height, Bitmap.Config.ARGB_8888)
        }
        return bmp?.asImageBitmap()?.also { icons.put(key, it) }
    }

    /** Icon einer Android-App nach Paketname, für `Image { src: "app:org.pkg" }` in Widgets (IO). */
    fun packageIcon(pkg: String): ImageBitmap? {
        val now = set
        val key = now.key("pkg:$pkg")
        icons.get(key)?.let { return it }
        val bmp = now.pack?.app(pkg, null, iconPx) ?: runCatching { pm.getApplicationIcon(pkg).toBitmap(iconPx, iconPx) }.getOrNull() ?: return null
        return bmp.asImageBitmap().also { icons.put(key, it) }
    }

    private fun decode(file: File): Bitmap? =
        if (file.name.endsWith(".svg")) {
            val svg = file.inputStream().use { SVG.getFromInputStream(it) }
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
            is LaunchItem.AndroidApp -> runCatching {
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
                if (code != 0) toast("${entry.name} quit (exit $code)" + (tail.lastOrNull()?.let { ":\n${it.take(200)}" } ?: ""))
            }.onFailure {
                Log.w("kitty-app", "${entry.id} does not start", it)
                toast("${entry.name} does not start: ${it.message}")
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
