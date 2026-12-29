# kittylauncher: structure and development

The short version is in the [README](../README.md).

## Structure

| Part | Language | Where |
|---|---|---|
| Launcher UI, Android permissions | Kotlin + Compose | `app/` |
| Core: rootfs extractor, signature check, PTY, terminal (alacritty_terminal) | Rust, via JNI | `native/crates/kitty-core` |
| proot (Termux) + 3 bugfix patches from Omalauncher | C | `scripts/fetch-proot.sh`, `patches/proot` |
| Wayland compositor (Smithay, copies frames into the Android surface on the CPU) | Rust | `native/crates/kitty-compositor` |
| Sound from Linux: PulseAudio server, mixer, AAudio output | Rust | `native/crates/kitty-sound`, audio focus in `sound/` |
| libxkbcommon, static, data path compiled in | C | `scripts/fetch-xkbcommon.sh` |
| Offline speech recognition (whisper.cpp) | C++ | `native/speech`, `scripts/fetch-whisper.sh` |
| Graphics driver for Linux windows (Mesa Turnip with kgsl, optional) | C++ | `scripts/build-turnip.sh`, `patches/mesa`, `native/gpu` |
| Widget language OWL: parser, evaluation, 3D | Rust | `native/crates/kitty-owl`, drawn by `owl/` in the app. A picture travels as bytes (`paint.rs` writes, `Drawing.kt` paints), rare commands as JSON inside. `cargo run --release -p kitty-owl --example speed -- <file.owl>` measures a frame |
| Pixel pets: drawing, movement, behaviour | Rust | `native/crates/kitty-pet`, shown by `pet/` in the app. `cargo run -p kitty-pet --example gallery -- <folder>` draws every animal in every pose, `story` plays scenes, `speed` measures a frame |

Home: a clock and up to 6 favorites (long press → pin). Swiping up opens the drawer with the tabs
android/linux and collapsible groups by category. Linux apps come from the .desktop files in the
rootfs, icons from hicolor/pixmaps (PNG/SVG). For short input the bar at the bottom opens the best
matching app. Sentences and questions (`?`) go to an agent (Claude Code, opencode or Codex; it is
installed in Arch through npm the first time and runs in its own terminal task).
Icons can be turned off in the settings (plain text list).

The bar itself lives in `bar/BarParts.kt`. `bar/AssistActivity.kt` shows it over other apps when Android calls the assistant
(`ACTION_ASSIST`, long press on power). It hands Linux programs to the home screen, because their windows may only open from
a visible activity. In an emulator: `adb shell cmd role add-role-holder android.app.role.ASSISTANT art.faeartz.kittylauncher`,
then `adb shell input keyevent 219`.

Icon packs (`icons/`): `AppFilter` reads the ADW `appfilter.xml`, `IconPack` draws the pack's icon, or puts its back, mask and
overlay around icons it doesn't know. `AppRepository` keeps the pack and the name of its icon set together, so switching never
mixes old and new icons in the cache.

Pixel icons (`icons/PixelArt.kt`, `icons/PixelApps.kt`) are built in and come in three styles. The symbols are 12x12 text
pictures in `assets/pixel-icons.txt`, so you can draw new ones in any editor. `PixelApps` says which app gets which symbol.
Other apps keep their own icon, shrunk to 12x12. If nothing recognizable is left, they get the symbol of their group.
More pixel icons come from the widget store repo: `icons.json` + `icons/<id>/icons.txt`, text files too, checked against their
SHA-256. `PixelPack` reads them, `IconStore` loads and keeps them in `files/icons/`. The settings store the choice as
`iconstore:<id>`, packs opened from the phone get `own_` in front of the id.

Widgets: hold a tile and drag it, the screen edge turns the page, tiles in the way move aside (`owl/TileDrag.kt`,
`owl/Arrange.kt`). Holding it still opens its menu, or runs the widget's own `onLongPress` when you let go. A removed tile
can be brought back for 8 seconds, its saved values are deleted after that.

Terminal tile: `terminal/TileTerminals.kt` keeps the shells per tile in the app, not in the page. Nothing starts before you
tap it. A tap opens it over the whole home screen (`TerminalPane.kt`, shared with the terminal window), closing leaves the
shell running. "command" in the tile menu sets what it runs, for example `btop`.

Widgets of other apps: `owl/AndroidWidgets.kt` talks to Android's `AppWidgetHost`. A tile stores which widget it is
(`android:package/class`), the number Android gives out only counts on this phone and stays out of backups.

Look of Linux windows: `linux/GuestLook.kt` writes `gtk.css` for GTK 3 and 4 and a dark default in `/etc`. It never touches
files that don't carry its mark.

Notification dots (`apps/Dots.kt`) are off by default. They only remember which app has a notification, in memory.

Backup: `backup/`. A zip with `backup.json` (settings), widgets, cats and the background picture. `Fields` in `Backup.kt` lists
which settings go in and their types; a new setting only ends up in backups once it is listed there. Passwords and everything
that allows linux or agents something stay out. A restore is only put aside and applied at the next start, before anything
reads the settings. Widgets that are new on the phone start without permissions unless you allow them.

The terminal comes with two helpers from kittylauncher:
`kitty-mirrors` measures the Arch ARM mirrors and writes down the fastest ones that are up to date (runs
during setup, and once after updating an old installation). `kitty-aur yay`, `kitty-aur paru`
or `kitty-aur both` installs the AUR helpers as prebuilt `-bin` packages. As root they run
through the build user `kitty-aur`, because makepkg refuses to build as root.
Test without network: `scripts/test-kitty-mirrors.sh`.

Every Linux window becomes its own Android task (its own card in the recents). Finger = mouse:
tap to click, long press for a right click, drag to scroll. The us/de keyboard layouts are already
compiled in `native/crates/kitty-compositor/xkb` (from xkeyboard-config 2.49, MIT), because the
Arch base image has no xkeyboard-config.

The Arch image comes from archlinuxarm.org over HTTP (HTTPS is broken there) and is checked against
the built-in build key 68B3537F…2BDBE6A6 before it is extracted.

## Building

Once:
- Android SDK with platform 36 and NDK `30.0.16248370`. `scripts/env.sh` uses `ANDROID_HOME` if it is set and
  the NDK is in there, otherwise `~/Android/Sdk`.
- A separate Rust with the Android target in `~/.local/share/kittylauncher-toolchain` (does not touch the system
  Rust): `rustup` with `aarch64-linux-android`, plus `cargo install cargo-ndk`.
- For proot, libxkbcommon and whisper.cpp: `bsdtar`, `cmake`, `meson`, `ninja`, `bison`, `python3`, `perl`, `shasum`
  (Arch: `pacman -S --needed libarchive cmake meson ninja bison python perl`).

`source scripts/env.sh` sets everything up.

```sh
./gradlew assembleDebug          # also builds the Rust core
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Tests: `./gradlew testDebugUnitTest --rerun-tasks` and `source scripts/env.sh && cargo test --manifest-path native/Cargo.toml`.
Compositor with real clients on the PC, without a screen (saves windows as PNG):
`cargo run --example headless -p kitty-compositor -- /tmp/k/wayland-0 7 /tmp/k/out`, then for example
`WAYLAND_DISPLAY=/tmp/k/wayland-0 LIBGL_ALWAYS_SOFTWARE=1 kitty --config NONE sh`.

Against the real image: `KITTY_ALARM_TARBALL=<path>.tar.gz cargo test --release -- --ignored` (with the `.sig` next to it).

## Graphics chip

Linux windows can use an Adreno GPU: our own build of Mesa's Vulkan driver (Turnip) talks to Android's `kgsl`, and Zink
from Arch's `mesa` does OpenGL on top. Arch's own driver only knows `msm`, which Android doesn't have. Frames still reach
the compositor through `wl_shm`.

    scripts/build-turnip.sh      # about a minute, writes app/src/main/assets/gpu (not in git)

It needs `clang`, `lld`, `meson`, `ninja`, `bison`, `flex`, `python-mako`, `glslang` and `wayland`, and links against current
Arch Linux ARM packages. Without that folder the app builds fine, the switch in the settings is just missing. The switch
only stays on if `kitty-gpu-check` finds the chip.

Same path on a PC: patch the device type in RADV like `patches/mesa/0001` does for Turnip, point `VK_DRIVER_FILES` at it and
start a client against the headless compositor with `LIBGL_ALWAYS_SOFTWARE=1 MESA_LOADER_DRIVER_OVERRIDE=zink
MESA_VK_WSI_DEBUG=sw,noshm`.

## Sound

`kitty-sound` speaks the PulseAudio protocol on `$XDG_RUNTIME_DIR/pulse/native`, so programs in Linux only need libpulse,
which comes with their packages. It mixes everything to 48 kHz stereo and closes the output 3 seconds after the last sound.
There is no source to record from. When another app takes the audio focus, Linux keeps running but is muted, and the
notification gets a "Sound on" button.

Try it on a PC, it writes what it hears to a file instead of playing it:

    cargo run --example headless -p kitty-sound -- /tmp/k/pulse 10 /tmp/k/out.f32
    PULSE_SERVER=unix:/tmp/k/pulse paplay some.wav

In an emulator (`adb root`) the same works with the real output, through
`adb forward tcp:4777 localfilesystem:/data/data/art.faeartz.kittylauncher/files/xdg/pulse/native` and
`PULSE_SERVER=tcp:127.0.0.1:4777`.

## Package selection

`app/src/main/assets/packages.json` is generated by `scripts/package-sizes.py`. Groups and packages are listed
at the top of the script, and it works out the size including the dependencies the image does not have yet.
Run it again when the list or the image changes:

    scripts/package-sizes.py <folder with extracted core.db and extra.db> <image>/var/lib/pacman/local

## Widget store

The widgets come from [kittylauncher-widgets](https://github.com/FaeArtz/kittylauncher-widgets) (`catalog.json` +
`widgets/<id>/widget.owl`, https only, every file checked against its SHA-256). The catalog is built there by
`scripts/build-catalog.py`, using `owl-check` from this repo:
`cargo run -q --manifest-path native/Cargo.toml --example owl-check -p kitty-core -- <files>`.
To test the store locally, debug builds read from `files/store-test/` in the app's data instead if that folder exists
(same layout, for example with `adb push` and `run-as … cp -r`).

## Termux

Optional, next to Arch, which is always there. kittylauncher talks to Termux through its `RUN_COMMAND` interface
and never sees Termux' files. Run this once in Termux:

    mkdir -p ~/.termux && echo 'allow-external-apps = true' >> ~/.termux/termux.properties && termux-reload-settings

and grant the permission under Settings → termux. After that:

- `tx command` in the bar opens a Termux session with that command, `tx` alone opens Termux
- Settings → termux → agents run in: arch (default) or termux (asks there before installing nodejs + the agent)
- per widget in the permission dialog: "commands in termux instead of arch" (for example for `termux-battery-status`)
- "termux" tab in the drawer: scripts from `~/.shortcuts` like in Termux:Widget, the ones in `tasks/` run in the background

## Releasing

`scripts/release.sh` builds the signed APK, the sources of proot and the others, and the checksums into `dist/`, and prints
the upload command. Before that, raise `versionCode` and `versionName` in `app/build.gradle.kts`. The key lives outside
the repo, `keystore.properties` sets `storeFile`, `storePassword` and `keyAlias`. Without exactly this key no
device will accept an update anymore, so back it up well.

Once a day the app checks the GitHub releases (`update/`). On tap it downloads the APK, checks it against
GitHub's SHA-256 and hands it to Android's installer. `./gradlew assembleFast` builds the same optimised app with the debug key.

## F-Droid

`./gradlew assembleRelease -Pfoss` builds the app without its own updater and without the permission to install apps.
Everything in it is built from source, the repo holds no binaries except the Gradle wrapper and the Nerd Font symbols. The graphics driver is left out. The store page is in
`fastlane/metadata/android`, with one `changelogs/<versionCode>.txt` per release. `docs/fdroid/` has the recipe for
fdroiddata, which compares its own build with `kittylauncher_foss-<version>.apk` from the release
(`scripts/release.sh foss`) and then ships ours, so both have the same key. F-Droid usually wants six months of public development or proof that people use the app, so it isn't
submitted yet.

## Sharing the cats

`cats/Shared.kt` splits the state into single entries with a modification time and merges them (the newer one wins,
deletions are remembered). `cats/CatShare.kt` syncs that with `kittylauncher-cats.json` in the Nextcloud and only writes
if the file has not changed since it was read (ETag). Test against a real Nextcloud:
`KITTY_NC=http://127.0.0.1:8932 KITTY_NC_USERS=a:pw,b:pw ./gradlew testDebugUnitTest --tests '*SharedTest*'`.

## Rules in the code

- Never `deleteRecursively`: it follows links, `Trees.delete` does not.
- Create classes with Compose state that belong to `KittyApp` in `KittyApp.onCreate`, not later on another thread.
- Our own additions to OWL, other OWL apps ignore them: `pixels: 118` on a `Shader` draws it that many pixels high and scales
  it up (`SmallShader.kt`). `tilt: true` fills `uniform float2 tilt` with the direction of gravity, 0, 0 is upright
  (`Tilt.kt`). `state sway = true persist // switch: text` shows a switch in the tile menu (`Switches.kt`).
- `cargo run --example tap-probe -p kitty-core -- file.owl 60 700 200 860 390` taps a widget and prints errors in its handler.
- Shaders run on every phone: AGSL from Android 13 on, before that translated to OpenGL (owl/GlPicture.kt). Only shaders that take pictures (`uniform shader`) still need Android 13 and should have a `fallback`.

## Languages

English lives in the code, every text a person reads goes through `tr("text {}", value)` (`ui/Lang.kt`). Other languages
are tables in `assets/lang/<id>.tsv`: english, tab, translation; a missing line stays english. `LangTest` fails when a
text has no german line, when placeholders don't match or when a new text skips `tr`. File names, logs and
everything `purr` tells agents stay english.
