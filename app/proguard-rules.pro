# Rust ruft diese per JNI über Namen und Signatur auf (native/crates/kitty-core/src/bridge.rs, wayland.rs)
-keep class art.faeartz.kittylauncher.Native { native <methods>; }
-keep interface art.faeartz.kittylauncher.Native$ExtractProgress { boolean update(long, long); }
-keepclassmembers class * implements art.faeartz.kittylauncher.Native$ExtractProgress { boolean update(long, long); }
-keepclassmembers class art.faeartz.kittylauncher.wayland.WaylandHost {
    void windowOpened(int, java.lang.String, java.lang.String);
    void windowChanged(int, java.lang.String, java.lang.String);
    void windowClosed(int);
}
# Spracherkennung ohne Netz (native/speech/jni.cpp)
-keep class art.faeartz.kittylauncher.voice.WhisperLib { native <methods>; }
