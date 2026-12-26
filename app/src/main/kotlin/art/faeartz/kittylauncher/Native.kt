package art.faeartz.kittylauncher

/** Brücke zum Rust-Kern (native/crates/kitty-core, src/bridge.rs). */
object Native {
    val loaded: Boolean = runCatching { System.loadLibrary("kitty_core") }.isSuccess

    fun interface ExtractProgress {
        /** Komprimierte Bytes gelesen, Einträge geschrieben; false bricht ab. */
        fun update(read: Long, entries: Long): Boolean
    }

    @JvmStatic private external fun version(): String
    /** null = ok, sonst Fehlermeldung. */
    /** null = Signatur des Arch-ARM-Builders passt, sonst Fehlermeldung. */
    /** Fortschritt wie beim Entpacken (gelesene Bytes, entries = 0); false bricht ab. */
    @JvmStatic external fun verifyImage(signature: String, image: String, progress: ExtractProgress): String?
    @JvmStatic external fun extractRootfs(tarball: String, dest: String, progress: ExtractProgress): String?

    @JvmStatic external fun termStart(argv: Array<String>, env: Array<String>, cwd: String, rows: Int, cols: Int): Long
    @JvmStatic external fun termWrite(handle: Long, data: ByteArray): Boolean
    @JvmStatic external fun termResize(handle: Long, rows: Int, cols: Int)
    @JvmStatic external fun termScroll(handle: Long, lines: Int)
    @JvmStatic external fun termGeneration(handle: Long): Long
    @JvmStatic external fun termSnapshot(handle: Long): IntArray?
    @JvmStatic external fun termClose(handle: Long)
    /** 19 Farben 0xRRGGBB: color0–15, Vordergrund, Hintergrund, Cursor; gilt sofort für alle Terminals. */
    @JvmStatic external fun termPalette(colors: IntArray)

    // ---- Wayland-Compositor (kitty-compositor, über src/wayland.rs) ----
    @JvmStatic external fun waylandStart(socket: String, xkbRoot: String, scale: Int, width: Int, height: Int, layout: String, host: Any): Boolean
    @JvmStatic external fun waylandXkbRoot(): String
    @JvmStatic external fun waylandAttach(id: Int, surface: android.view.Surface, width: Int, height: Int): Boolean
    @JvmStatic external fun waylandResize(id: Int, width: Int, height: Int)
    @JvmStatic external fun waylandDetach(id: Int)
    @JvmStatic external fun waylandClose(id: Int)
    /** 0 = niemand. */
    @JvmStatic external fun waylandFocus(id: Int)
    @JvmStatic external fun waylandKey(evdev: Int, pressed: Boolean)
    @JvmStatic external fun waylandText(text: String)
    @JvmStatic external fun waylandPointer(id: Int, x: Double, y: Double)
    @JvmStatic external fun waylandButton(id: Int, button: Int, pressed: Boolean)
    @JvmStatic external fun waylandScroll(dx: Double, dy: Double)
    /** Finger als Finger (Gesten mit mehreren); nach jedem Schwung [waylandTouchFrame]. */
    @JvmStatic external fun waylandTouchDown(id: Int, slot: Int, x: Double, y: Double)
    @JvmStatic external fun waylandTouchMotion(id: Int, slot: Int, x: Double, y: Double)
    @JvmStatic external fun waylandTouchUp(slot: Int)
    @JvmStatic external fun waylandTouchFrame()
    @JvmStatic external fun waylandTouchCancel()
    @JvmStatic external fun waylandScale(scale: Int)
    @JvmStatic external fun waylandLayout(layout: String)
    /** Android-Zwischenablage → Linux-Apps (beim Einfügen). */
    @JvmStatic external fun waylandClipboard(text: String)

    // ---- OWL-Widgets (kitty-owl, über src/owl.rs): JSON rein und raus, nur vom owl-Thread ----
    @JvmStatic external fun owl(op: String, id: Long, arg: String): String

    /** Versionszeile des Kerns, oder ein Hinweis, falls die .so fehlt. */
    fun versionLine(): String = if (loaded) version() else "kitty-core not loaded"
}
