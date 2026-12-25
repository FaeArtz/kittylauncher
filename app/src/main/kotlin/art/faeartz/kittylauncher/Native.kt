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
    @JvmStatic external fun verifyImage(signature: String, image: String): String?
    @JvmStatic external fun extractRootfs(tarball: String, dest: String, progress: ExtractProgress): String?

    @JvmStatic external fun termStart(argv: Array<String>, env: Array<String>, cwd: String, rows: Int, cols: Int): Long
    @JvmStatic external fun termWrite(handle: Long, data: ByteArray): Boolean
    @JvmStatic external fun termResize(handle: Long, rows: Int, cols: Int)
    @JvmStatic external fun termScroll(handle: Long, lines: Int)
    @JvmStatic external fun termGeneration(handle: Long): Long
    @JvmStatic external fun termSnapshot(handle: Long): IntArray?
    @JvmStatic external fun termClose(handle: Long)

    /** Versionszeile des Kerns, oder ein Hinweis, falls die .so fehlt. */
    fun versionLine(): String = if (loaded) version() else "kitty-core nicht geladen"
}
