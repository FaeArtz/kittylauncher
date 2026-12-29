# kittylauncher

An Android home screen in black, purple and pink that looks like a terminal. It can run Arch Linux next to your apps
without root, and it has pixel cats that get hungry when your real ones do.

![Three phones: widgets with a lava lamp, the home screen with clock and penguin, Arch running btop above three sleeping pixel cats](docs/screenshots.png)

> **Beta.** I use it every day on my own phone, but things can still break. Keep your old launcher installed, and don't
> keep the only copy of anything in the Linux part.

## Install

You need Android 10 or newer on a 64 bit ARM phone. Linux is optional and needs about 3 GB of free space.

1. Download the APK from [Releases](https://github.com/FaeArtz/kittylauncher/releases) and open it
2. Allow your browser to install apps when Android asks
3. Follow the welcome screens. You can skip all of them and change everything later in the settings

Once a day the app checks GitHub for a new version. It only installs one when you tap, and you can switch the check off.

## What's in it

### Home screen

Swipe up for all apps, swipe down for your notifications. Long press an empty spot to change how the home screen looks.
You can pin up to six favorites, as icons or as a plain text list.

There are four looks (classic, terminal, night sky and pixel) and several color themes, or the colors come from your
wallpaper. You can also mix your own theme with four sliders and make the background completely black. In two of the looks
a pixel cat, fox, bunny, bat, frog or ghost sits next to the clock.

The background can be your own picture, a gif or one of four moving scenes. They slow down when you leave the phone alone
and stop after a minute.

Long press a tile and pull its edges to resize it, or pick "whole page" in its menu to give it a page of its own. Corners,
transparency, gap, frame and frosted glass are in the settings. So is what swiping down and double tapping do.

On a Galaxy Z Flip, add the kittylauncher widget to the cover screen. A tap opens the launcher out there.

### Apps

All apps are sorted into groups like social, money or games. If one is in the wrong place, long press it and pick another
group. The same menu can uninstall an app or hide it from the list (the search still finds it). It also shows the app's
shortcuts, like a new tab, but only while kittylauncher is your default launcher.

Apps from a work profile are marked. If you want, icons get a dot when there is a new notification.

### The bar at the bottom

- Opens apps after a few letters, even with a typo
- Calculates (`80 + 19%`) and converts units (`5 km in mi`)
- Sends whole sentences to a coding agent if you set one up: Claude Code, opencode, Codex, Copilot, Gemini, Qwen Code or
  Crush
- Takes dictation, with the speech recognition of your phone or offline with Whisper

If you make kittylauncher your assistant app (in the settings under agent), holding the power button opens the same bar
over any other app. It doesn't read what's on your screen.

### Cats

Tap a cat when it got food. It sleeps when it's full, wakes up when it's nearly time, and begs when it's late. It also
keeps track of the litter box, medication, weight and vet visits, and can remind you.

You can recolor the cats or redraw them pixel by pixel. If two people feed the same cats, both phones can share them
through your own Nextcloud.

### Widgets

Built in are the song that's playing with its cover, calendar, a sticky note, battery, clock, weather, 2048, pacman updates
and a real terminal. There is also a pixel pet, one of twelve animals. You can stroke it, feed it and throw a ball, and it
never gets sick or sad when you forget it. The widgets of your other Android apps work too.

To-do lists, dice, an initiative tracker, GitHub squares, Snake and more are in the
[widget store](https://github.com/FaeArtz/kittylauncher-widgets). They are small text files in OWL, the widget language
from Omalauncher, and can draw images, shaders and 3D scenes. Before you add one, you see which commands it runs and which
servers it talks to.

You can also describe a widget and let your agent build it. You get the same preview, and it only runs once you add it. If
you'd rather write one yourself, start with the [widget guide](app/src/main/assets/guest/WIDGETS.md).

If you use Claude Code in Linux, three widgets show your limits and which agents are working or waiting for you. They
change nothing in Claude Code until you tap "connect", and removing them takes it out again.

### Icons

Three pixel art sets are built in: plain, shaded and cats. More are in the icon store, in the settings under colors and
icons. You can draw your own in any text editor and
[send them in](https://github.com/FaeArtz/kittylauncher-widgets/blob/main/icons/README.md).

Normal icon packs work too, the same ones Nova, ADW and Lawnchair use. Linux apps get icons from the pack as well, matched
by name. You can show any pack in the colors of your theme.

### Linux

Arch Linux ARM runs in proot, so no root and no unlocked bootloader. The setup asks who you want to be (root or your own
user) and which packages you want, nothing is preselected.

- The terminal has Nerd Font icons. Long press to select and copy
- Every Linux window gets its own card in Android's recent apps
- One finger is the mouse, two or more reach the app as fingers, so you can pinch
- GTK apps take the colors of your theme
- A button in the notification keeps Linux awake while the screen is off
- Sound comes out of your phone's speaker or headphones, and goes quiet when you take a call or start music somewhere else.
  Programs that only know ALSA need `pacman -S pulseaudio-alsa` first. Linux doesn't get the microphone
- 3D on the graphics chip is an experimental switch, [see below](#which-graphics-chips)

If you already use Termux, kittylauncher can run commands and agents there too.

### purr

Inside Linux, the `purr` command talks to the phone: battery, notifications, clipboard, files, location, calendar and more.

```sh
purr notify "done" "the build is finished"
purr get Camera/cat.jpg .
```

With `purr screen` an agent can read the screen, tap and type, either only in apps you pick or in all of them. A banner
with a stop button stays on top while it does. Passwords, Android's settings and kittylauncher itself are always off
limits.

### Backup, languages, keyboard

The backup in the settings saves your settings, widgets, notes, cats and pixel icon packs to one file, and brings them back
on a new phone. Passwords, permissions and the files inside Linux are not in it. The file is not encrypted, so keep it
somewhere private.

The app speaks English and German. You can switch on the first welcome screen or in the settings under look.

With a keyboard or gamepad, the settings list the shortcuts.

## Which graphics chips

The switch "use the graphics chip" in the settings is off by default. It is only for Adreno chips, the ones in phones
with a Snapdragon processor. You find yours by searching your phone's name together with "GPU".

| Chip | Recommended? |
|---|---|
| Adreno 740 | Yes. Tested on a Galaxy Z Flip5, about 15 times faster than the CPU in our shader test |
| Other Adreno 730 to 750 | Probably fine, the driver knows them, but nobody has tested them with kittylauncher yet |
| Adreno 6xx, 702 to 725, 753 and 8xx | Try it if you like. Many models are known to the driver, all untested here. Small ones like 610 or 702 are slow, don't expect much |
| Adreno 5xx and older | No, the driver doesn't support them |
| Mali, Immortalis, Xclipse, PowerVR | No. These are in most Exynos, Tensor, Kirin and MediaTek phones, and the switch isn't shown there |

The switch only stays on if the driver finds your chip. It doesn't overclock anything or change limits, the phone's own
heat protection keeps working. But 3D makes a phone warm and drains the battery, like a game does. If it gets too hot, or
windows stay black, flicker or crash, turn the switch off and reopen your Linux apps. If the whole phone freezes or
restarts, leave it off. Like everything here it comes without warranty.

## What Linux and agents can touch

- Every `purr` area is off until you switch it on
- Phone files are off too. You can share single folders, or give Linux the whole storage. **Whatever you share, every
  program in Linux can read, change and delete. That includes the agents.**
- No ads, no tracking, no account. The app itself connects to GitHub (updates, widget and icon store), archlinuxarm.org
  (Linux setup), huggingface.co (only if you download a speech model) and your Nextcloud if you share the cats
- Widgets, agents and Linux programs make their own connections. The built-in weather widget uses wttr.in

## Known problems

- Linux windows are drawn by the CPU, so games and videos are slow. On Adreno chips the [switch](#which-graphics-chips) helps
- Some phones kill Linux in the background to save battery. The welcome screens show how to stop that
- Synced folders take up their space twice

Tested on a Galaxy Z Flip5 and a Huawei P30 lite (Android 10). If something breaks on your phone, please
[open an issue](https://github.com/FaeArtz/kittylauncher/issues). For security problems see [SECURITY.md](SECURITY.md).

## Build it yourself

You need the Android SDK (platform 36), NDK `30.0.16248370`, Rust with `cargo-ndk` and a few build tools. The full list
and how the parts fit together is in [docs/ENTWICKLUNG.md](docs/ENTWICKLUNG.md).

```sh
source scripts/env.sh
./gradlew assembleDebug
```

## Thanks

- [Omalauncher](https://github.com/SimonSchubert/omalauncher) by Simon Schubert for the idea, the proot patches and OWL
- [MeIsGaming](https://github.com/MeIsGaming) for testing on Android 10 and a bunch of fixes

MIT, see [LICENSE](LICENSE). Other software in the app is listed in [THIRD_PARTY.md](THIRD_PARTY.md). kittylauncher is
not affiliated with Arch Linux or Arch Linux ARM.
