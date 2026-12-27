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
    /** Markieren mit dem Finger, Schritte in [art.faeartz.kittylauncher.terminal.Select]. */
    @JvmStatic external fun termSelect(handle: Long, step: Int, row: Int, col: Int)
    @JvmStatic external fun termSelected(handle: Long): String?
    @JvmStatic external fun termGeneration(handle: Long): Long
    @JvmStatic external fun termProgram(handle: Long): String?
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

    // ---- Ton (kitty-sound, über src/sound.rs) ----
    /** PulseAudio-Server auf [socket]; [host] bekommt audible(Boolean). */
    @JvmStatic external fun soundStart(socket: String, host: Any): Boolean
    /** Wartet auf den Ton-Thread, nicht im Hauptthread rufen. */
    @JvmStatic external fun soundStop()
    @JvmStatic external fun soundSilence(on: Boolean)

    // ---- OWL-Widgets (kitty-owl, über src/owl.rs): JSON rein und raus, nur vom owl-Thread ----
    @JvmStatic external fun owl(op: String, id: Long, arg: String): String
    /** Ein Bild eines Canvas als Bytes, siehe owl/Drawing.kt; derselbe Thread wie [owl]. */
    @JvmStatic external fun owlPaint(id: Long, canvas: Int, w: Float, h: Float, time: Double, seen: Long): ByteArray?

    // ---- Pixeltier (kitty-pet, über src/pets.rs): alles vom selben Thread ----
    @JvmStatic external fun petNew(memory: String, seed: Long): Long
    @JvmStatic external fun petClose(handle: Long)
    /** [bits]: 1 Musik, 2 lädt, 4 Energiesparmodus, 8 man sieht wieder hin. */
    @JvmStatic external fun petEnv(handle: Long, now: Long, day: Long, hour: Float, battery: Float, bits: Int)
    /** Hintergrund, Fläche, Akzent, dunkler Akzent, zweite, dritte Farbe, Schrift. */
    @JvmStatic external fun petTheme(handle: Long, colors: IntArray)
    @JvmStatic external fun petSize(handle: Long, width: Int, height: Int)
    /** [kind]: 0 liegt da das Tier?, 1 getippt, 2 gestreichelt, 3 losgelassen. */
    @JvmStatic external fun petTouch(handle: Long, kind: Int, x: Float, y: Float): Boolean
    @JvmStatic external fun petDo(handle: Long, what: String)
    /** Rechnet [seconds] weiter und legt ein neues Bild in [out]. Bits: 1 neues Bild, 2 speichern, 4 vibrieren; ab Bit 8 die Pause in ms. */
    @JvmStatic external fun petFrame(handle: Long, seconds: Float, out: IntArray): Int
    @JvmStatic external fun petMemory(handle: Long): String
    @JvmStatic external fun petDescribe(handle: Long): String
    /** Porträt (64×48) in [out]; [tint] = drei Farben oder leer. */
    @JvmStatic external fun petPortrait(species: String, tint: IntArray, out: IntArray)
    /** Fundstück oder Futter (8×8) in [out]. */
    @JvmStatic external fun petIcon(id: String, out: IntArray)
    /** Was es gibt, als JSON: Tiere mit Vorlieben, Fundstücke, Futter, Stufen. */
    @JvmStatic external fun petCatalog(): String

    /** Versionszeile des Kerns, oder ein Hinweis, falls die .so fehlt. */
    fun versionLine(): String = if (loaded) version() else "kitty-core not loaded"
}
