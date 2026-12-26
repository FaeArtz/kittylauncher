# kittylauncher (beta)

An Android home screen that looks like a terminal, with an optional Arch Linux next to your apps. No root needed.
Black, purple, pink, and three pixel cats that tell you when they are hungry.

![home screen, cat widget and app drawer](docs/screenshots.png)

> **This is a beta.** I use it every day on my own phone, but things can still break. Keep your old launcher
> installed and don't store the only copy of something in the Linux part. The app is in German only for now.

## What it does

- **Home:** a clock, up to six favorites, swipe up for all apps. The bar at the bottom opens apps, and questions go
  to a coding agent if you set one up (Claude Code, opencode or Codex)
- **Arch Linux ARM**, if you want it: runs with proot, has its own terminal, and every Linux window shows up as its own
  Android app in the recents. Setup asks which packages you want, nothing is preselected
- **Cat widget:** tap a cat when it got food. It keeps the history, reminds you, and knows meds, weight and vet dates.
  You can draw your own cats in a small pixel editor, and share everything with a second phone through your Nextcloud,
  so nobody feeds twice
- **More widgets** written in OWL, the widget language from Omalauncher. Each one shows what it wants to do before you add it
- **`purr`:** a command inside Linux for battery, notifications, files, location and more. Every area is off until
  you switch it on
- **Phone files in Linux:** off, synced folders, or the whole storage
- **Termux** works as a second Linux, if you already have it

## Install

You need Android 10 or newer and a 64 bit ARM phone. Linux takes a few GB on top.

1. Get the APK from [Releases](https://github.com/FaeArtz/kittylauncher/releases) and open it on your phone
2. Allow your browser to install apps when Android asks
3. Open kittylauncher and follow the welcome screens

The app looks for updates on GitHub once a day and installs them only when you tap. You can switch that off in the settings.

Tested on a Galaxy Z Flip5 and on a Huawei P30 lite with Android 10. If it runs or breaks on yours,
[tell me](https://github.com/FaeArtz/kittylauncher/issues).

## Known problems

- Linux windows are drawn by the CPU, so games and videos are slow
- Battery savers of some brands kill Linux in the background
- Synced folders need the space twice

## Privacy

No ads, no tracking, no account. The app itself goes online for updates (GitHub), the widget store (GitHub) and the Arch
download, and to your own Nextcloud if you share the cats. Widgets, agents and Linux programs go online on their own, widgets show you their hosts first.

## Build it yourself

You need the Android SDK (platform 36), NDK `30.0.16248370`, Rust with `cargo-ndk` and a few build tools.
[docs/ENTWICKLUNG.md](docs/ENTWICKLUNG.md) has the full list and how everything fits together (in German).

```sh
source scripts/env.sh
./gradlew assembleDebug
```

## Thanks

- [Omalauncher](https://github.com/SimonSchubert/omalauncher) by Simon Schubert, where the idea, the proot patches and
  OWL come from
- [MeIsGaming](https://github.com/MeIsGaming) for testing on Android 10 and a bunch of fixes

MIT, see [LICENSE](LICENSE). Everything else that is inside: [THIRD_PARTY.md](THIRD_PARTY.md).
