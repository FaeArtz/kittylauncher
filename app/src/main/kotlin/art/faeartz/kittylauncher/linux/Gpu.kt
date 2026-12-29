package art.faeartz.kittylauncher.linux

import art.faeartz.kittylauncher.ui.tr
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Linux-Fenster auf dem Grafikchip: Mesas Vulkan-Treiber für Adreno (Turnip) in einem eigenen Bau, der Androids
 * kgsl spricht (scripts/build-turnip.sh), und Zink aus Archs mesa für OpenGL. Die Bilder kommen weiter als
 * gemeinsamer Speicher (wl_shm) zum Compositor, der braucht dafür nichts Neues.
 */
object Gpu {
    /** Kernel-Schnittstelle der Adreno-Chips; Mali und andere haben sie nicht. */
    private const val NODE = "/dev/kgsl-3d0"
    const val DIR = "/usr/local/lib/kitty-gpu"
    private const val DRIVER = "libvulkan_freedreno.so"
    private const val CHECK = "kitty-gpu-check"
    val FILES = listOf(DRIVER, CHECK, "version")
    /** Zink kommt mit mesa, der Vulkan-Loader einzeln. */
    val PACKAGES = listOf("mesa", "vulkan-icd-loader")

    fun possible(node: File = File(NODE)): Boolean = node.exists()

    /**
     * Zusätzliche Umgebung, wenn die Beschleunigung an ist. LIBGL_ALWAYS_SOFTWARE bleibt gesetzt: Android hat kein
     * /dev/dri, darum kommt EGL nur über Mesas "Software"-Weg hoch. Dort sucht Zink ein Gerät vom Typ CPU, und
     * unser Turnip meldet sich dann so (patches/mesa/0001). Gerechnet wird trotzdem auf dem Chip.
     */
    val ENV = mapOf(
        "VK_DRIVER_FILES" to "$DIR/icd.json",
        "MESA_LOADER_DRIVER_OVERRIDE" to "zink",
        "MESA_VK_WSI_DEBUG" to "sw",
    )

    fun manifest(): String =
        """{"file_format_version":"1.0.1","ICD":{"library_path":"$DIR/$DRIVER","api_version":"1.4.0"}}""" + "\n"

    /** Treiber ins Rootfs legen, wenn dort eine andere Version (oder keine) liegt. */
    fun install(rootfs: File, version: String, open: (String) -> java.io.InputStream) {
        val dir = File(rootfs, DIR.removePrefix("/"))
        val mark = File(dir, "version")
        if (mark.isFile && mark.readText() == version) return
        dir.mkdirs()
        for (name in FILES - "version") {
            // Erst daneben, dann umbenennen: laufende Programme behalten so ihre alte Datei
            val tmp = File(dir, ".$name.tmp")
            open(name).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.setReadable(true, false)
            tmp.setExecutable(true, false)
            check(tmp.renameTo(File(dir, name))) { tr("cannot write {}", name) }
        }
        File(dir, "icd.json").writeText(manifest())
        mark.writeText(version)
    }

    fun packagesInstalled(rootfs: File): Boolean {
        val names = File(rootfs, "var/lib/pacman/local").list().orEmpty()
        return PACKAGES.all { p -> names.any { Regex("^" + Regex.escape(p) + "-[^-]+-[^-]+$").matches(it) } }
    }

    data class Check(val ok: Boolean, val text: String)

    /** Fragt den Treiber im Gast nach dem Chip. Blockiert, nicht im UI-Thread. */
    fun check(proot: Proot): Check = runCatching {
        val p = proot.process("exec $DIR/$CHECK $DIR/$DRIVER").start()
        val out = StringBuilder()
        val reader = kotlin.concurrent.thread(isDaemon = true) { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }
        if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); return Check(false, tr("the driver does not answer")) }
        reader.join(1000)
        val last = out.trim().lines().lastOrNull().orEmpty()
        Check(p.exitValue() == 0 && last.isNotEmpty(), last.ifEmpty { "exit ${p.exitValue()}" })
    }.getOrElse { Check(false, it.message ?: it.toString()) }
}
