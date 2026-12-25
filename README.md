# kittylauncher

Android-Launcher mit optionalem Arch Linux ARM daneben (proot, ohne Root), im finn-term-Look.
Idee nach [Omalauncher](https://github.com/SimonSchubert/omalauncher) (MIT), aber ohne Omarchy:
eigene Themes, eigener Widget-Store (OWL-kompatibel), Kern wo sinnvoll in Rust.

## Aufbau

| Teil | Sprache | Wo |
|---|---|---|
| Launcher-UI, Android-Rechte | Kotlin + Compose | `app/` |
| Kern (später Compositor, Terminal, OWL) | Rust, per JNI | `native/crates/kitty-core` |

## Bauen

Einmalig: Android SDK unter `~/Android/Sdk` mit NDK `30.0.16248370`, und ein eigenes Rust
mit Android-Target unter `~/.local/share/kittylauncher-toolchain` (berührt das System-Rust nicht).
`scripts/env.sh` setzt alles.

```sh
./gradlew assembleDebug          # baut auch den Rust-Kern
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Tests: `./gradlew testDebugUnitTest --rerun-tasks` und `source scripts/env.sh && cargo test --manifest-path native/Cargo.toml`.

## Plan

1. ~~Gerüst: Gradle + Rust-Crate, Home-Screen mit Suche~~
2. Arch ARM unter proot, Terminal
3. Rust-Compositor (Smithay): Linux-Fenster als eigene Android-Tasks
4. Home-Screen, Drawer, Agent-Leiste
5. OWL-Widgets und eigener Store

Zielgerät zum Testen: Galaxy Z Flip5 (Snapdragon 8 Gen 2, Adreno 740), auch das Cover-Display.
