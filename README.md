# kittylauncher

Android-Launcher mit optionalem Arch Linux ARM daneben (proot, ohne Root), im finn-term-Look.
Idee nach [Omalauncher](https://github.com/SimonSchubert/omalauncher) (MIT), aber ohne Omarchy:
eigene Themes, eigener Widget-Store (OWL-kompatibel), Kern wo sinnvoll in Rust.

## Aufbau

| Teil | Sprache | Wo |
|---|---|---|
| Launcher-UI, Android-Rechte | Kotlin + Compose | `app/` |
| Kern: Rootfs-Entpacker, Signaturprüfung, PTY, Terminal (alacritty_terminal) | Rust, per JNI | `native/crates/kitty-core` |
| proot (Termux) + 3 Bugfix-Patches aus Omalauncher | C | `scripts/fetch-proot.sh`, `patches/proot` |
| Wayland-Compositor (Smithay, Software-Rendering in die Android-Surface) | Rust | `native/crates/kitty-compositor` |
| libxkbcommon, statisch, Datenpfad einkompiliert | C | `scripts/fetch-xkbcommon.sh` |

Home: Uhr, bis zu 6 Favoriten (lange drücken → anpinnen), hochwischen öffnet den Drawer mit den
Reitern android/linux und Gruppen nach Kategorie (zuklappbar). Linux-Apps kommen aus den
.desktop-Dateien im Rootfs, Icons aus hicolor/pixmaps (PNG/SVG). Die Leiste unten öffnet bei kurzen
Eingaben die beste App, Sätze und Fragen (`?`) gehen an einen Agent (Claude Code, opencode oder
Codex; wird beim ersten Mal per npm im Arch installiert und läuft in einem eigenen Terminal-Task).
Icons lassen sich in den Einstellungen abschalten (reine Textliste).

Im Terminal gibt es zwei Helfer von kittylauncher:
`kitty-mirrors` misst die Arch-ARM-Mirrors und trägt die schnellsten aktuellen ein (läuft beim
Einrichten und einmal nach dem Update von alten Installationen). `kitty-aur yay`, `kitty-aur paru`
oder `kitty-aur beide` installiert die AUR-Helfer als fertige `-bin`-Pakete; als root laufen sie
über den Bau-Benutzer `kitty-aur`, weil makepkg nicht als root baut.
Test ohne Netz: `scripts/test-kitty-mirrors.sh`.

Jedes Linux-Fenster wird eine eigene Android-Task (eigene Karte in den Recents). Finger = Maus:
tippen klickt, lange drücken ist Rechtsklick, ziehen scrollt. Tastatur-Layouts us/de liegen fertig
kompiliert in `native/crates/kitty-compositor/xkb` (aus xkeyboard-config 2.49, MIT), weil das
Arch-Basis-Image kein xkeyboard-config hat.

Das Arch-Image kommt per HTTP von archlinuxarm.org (HTTPS ist dort kaputt) und wird gegen
den fest eingebauten Build-Schlüssel 68B3537F…2BDBE6A6 geprüft, bevor es entpackt wird.

## Bauen

Einmalig:
- Android SDK mit Platform 36 und NDK `30.0.16248370`. `scripts/env.sh` nimmt ein gesetztes `ANDROID_HOME`,
  wenn das NDK dort liegt, sonst `~/Android/Sdk`.
- Ein eigenes Rust mit Android-Target unter `~/.local/share/kittylauncher-toolchain` (berührt das System-Rust
  nicht): `rustup` mit `aarch64-linux-android`, dazu `cargo install cargo-ndk`.
- Für proot und libxkbcommon: `bsdtar`, `meson`, `ninja`, `bison`, `python3`, `perl`, `shasum`
  (Arch: `pacman -S --needed libarchive meson ninja bison python perl`).

`source scripts/env.sh` setzt alles.

```sh
./gradlew assembleDebug          # baut auch den Rust-Kern
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Tests: `./gradlew testDebugUnitTest --rerun-tasks` und `source scripts/env.sh && cargo test --manifest-path native/Cargo.toml`.
Compositor mit echten Clients auf dem PC, ohne Bildschirm (speichert Fenster als PNG):
`cargo run --example headless -p kitty-compositor -- /tmp/k/wayland-0 7 /tmp/k/out`, dann z. B.
`WAYLAND_DISPLAY=/tmp/k/wayland-0 LIBGL_ALWAYS_SOFTWARE=1 kitty --config NONE sh`.

Gegen das echte Image: `KITTY_ALARM_TARBALL=<pfad>.tar.gz cargo test --release -- --ignored` (die `.sig` daneben).

## Paketauswahl

`app/src/main/assets/packages.json` kommt aus `scripts/package-sizes.py`: Gruppen und Pakete stehen
dort oben, die Größe rechnet das Skript mit den Abhängigkeiten aus, die im Image noch fehlen.
Neu bauen, wenn sich die Liste oder das Image ändert:

    scripts/package-sizes.py <ordner mit entpackter core.db und extra.db> <image>/var/lib/pacman/local

## Widget-Store

Die Widgets kommen aus [kittylauncher-widgets](https://github.com/FaeArtz/kittylauncher-widgets) (`catalog.json` +
`widgets/<id>/widget.owl`, nur https, jede Datei gegen ihre SHA-256 geprüft). Den Katalog baut dort
`scripts/build-catalog.py` mit `owl-check` von hier:
`cargo run -q --manifest-path native/Cargo.toml --example owl-check -p kitty-core -- <dateien>`.
Solange das Repo privat ist, lesen Debug-Builds stattdessen aus `files/store-test/` der App
(gleicher Aufbau, z. B. per `adb push` und `run-as … cp -r`).

## Termux

Optional neben dem Arch, das immer da ist. kittylauncher spricht Termux über dessen `RUN_COMMAND`-Schnittstelle an
und sieht nie in Termux' Dateien. Dafür einmal in Termux:

    mkdir -p ~/.termux && echo 'allow-external-apps = true' >> ~/.termux/termux.properties && termux-reload-settings

und unter Einstellungen → termux die Berechtigung erlauben. Danach:

- `tx befehl` in der Leiste öffnet eine Termux-Sitzung mit dem Befehl, `tx` allein öffnet Termux
- Einstellungen → termux → agents laufen in: arch (Standard) oder termux (fragt dort, ob nodejs + Agent kommen)
- pro Widget im Rechte-Dialog: „befehle in termux statt im arch“ (z. B. für `termux-battery-status`)
- Reiter „termux“ im Drawer: Skripte aus `~/.shortcuts` wie bei Termux:Widget, die in `tasks/` laufen im Hintergrund

## Danksagung

Teile von proot-Build, Patches und Bootstrap-Ablauf stammen aus
[Omalauncher](https://github.com/SimonSchubert/omalauncher), MIT, Copyright (c) 2026 Simon Schubert and contributors.

## Plan

1. ~~Gerüst: Gradle + Rust-Crate, Home-Screen mit Suche~~
2. ~~Arch ARM unter proot, Terminal~~ (gebaut, Gerätetest offen)
3. ~~Rust-Compositor (Smithay): Linux-Fenster als eigene Android-Tasks~~ (gebaut, Gerätetest offen)
4. ~~Home-Screen, Drawer, Agent-Leiste~~ (gebaut, Gerätetest offen)
5. ~~OWL-Widgets und eigener Store~~ (Kern gebaut; Shader, 3D und Browser-Bausteine fehlen noch)
6. ~~Setup mit Paketauswahl~~ (gebaut, Gerätetest offen): erst root oder eigener Benutzer mit sudo
   ohne Passwort, mit Passwort oder ohne sudo, dann Pakete zum Anhaken (nichts vorausgewählt, Größen
   aus `scripts/package-sizes.py`). Später änderbar unter Einstellungen → linux-pakete.
   Aus Ashleys Test (26.12.) noch offen: Startzeit und Hänger im Debug-Build, Autoupdate.
   Compositor seit 26.12.: Emoji (text-input-v3, Tastatur nicht mehr im Passwortmodus), Popups passen
   aufs Display und gehen beim Tippen daneben zu, Zwischenablage in beide Richtungen, lange drücken
   und ziehen markiert (lange drücken und loslassen bleibt Rechtsklick). Gesperrte /proc-Dateien
   (stat, uptime, loadavg …) bekommen Ersatz wie bei proot-distro, damit btop & Co. starten.
7. ~~Termux als zusätzliches, wählbares Backend neben Arch~~ (Wunsch von Ashley; gebaut, im Emulator gegen eine
   Termux-Attrappe geprüft; mit echtem Termux auf dem Gerät noch offen, Termux 0.118.3 startet im Android-17-Emulator nicht)

8. `purr` im Linux: das Handy für Skripte und Agents (Akku, Benachrichtigung, Teilen, Öffnen,
   Zwischenablage, freigegebene Ordner, Dateiauswahl, Standort, Sensoren, Kalender, Kontakte), Antwort
   als JSON. Jeder Bereich ist aus, bis man ihn unter Einstellungen → purr einschaltet. Agents lesen
   davon in ~/.claude/CLAUDE.md, ~/.config/opencode/AGENTS.md und ~/.codex/AGENTS.md (verwalteter
   Block, der Rest der Datei bleibt). `purr help` zeigt alles.

9. Handy-Dateien im Linux: `/sdcard` ist eingebunden, "Linux" steht im Teilen-Menü (legt in ~/Downloads ab),
   und unter Einstellungen → handy-dateien wählt man: aus, einzelne Ordner (abgeglichene Kopie in
   ~/handy/<Ordner>, jede Minute, solange Linux läuft) oder ganzer Speicher (~/handy zeigt auf /sdcard,
   braucht Androids "Zugriff auf alle Dateien"). Dazu "kittylauncher Dateien" im Drawer. Im Code nie
   `deleteRecursively` benutzen: es folgt Links, `Trees.delete` nicht.

10. Katzen-Widget (`cats/`, in Kotlin statt OWL, weil OWL keine Hintergrund-Erinnerungen kann): Pixelkatzen zeigen,
   wer hungrig ist. Antippen = gefüttert (mit Rückgängig), lange drücken = Verlauf, Futterzeiten (Stunden oder
   Uhrzeiten), Medikamente, Gewicht, Tierarzt, Aussehen mit Pixel-Editor. Daten in `files/cats.json`, nur lokal;
   Einträge haben eigene IDs, damit man sie später zwischen zwei Handys abgleichen kann. Erinnerungen sind aus,
   bis man sie einschaltet. Das alte `katzen.owl` wird beim ersten Start übernommen.

Zielgerät zum Testen: Galaxy Z Flip5 (Snapdragon 8 Gen 2, Adreno 740), auch das Cover-Display.
