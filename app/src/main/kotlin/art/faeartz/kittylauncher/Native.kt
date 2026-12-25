package art.faeartz.kittylauncher

/** Brücke zum Rust-Kern (native/crates/kitty-core). */
object Native {
    private val loaded: Boolean = runCatching { System.loadLibrary("kitty_core") }.isSuccess

    @JvmStatic private external fun version(): String

    /** Versionszeile des Kerns, oder ein Hinweis, falls die .so fehlt. */
    fun versionLine(): String = if (loaded) version() else "kitty-core nicht geladen"
}
