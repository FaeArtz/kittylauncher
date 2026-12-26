# Third party software

kittylauncher itself is MIT, see [LICENSE](LICENSE). It builds on and ships these:

| What | License | Where |
|---|---|---|
| [Omalauncher](https://github.com/SimonSchubert/omalauncher), (c) 2026 Simon Schubert and contributors | MIT | proot build script and patches, parts of the Linux setup, the OWL widget language and its test cases (`native/crates/kitty-owl/tests`) |
| [proot](https://github.com/termux/proot), Termux fork | GPL-2.0 | separate program in the APK, `libproot.so` and `libproot-loader.so`, patched with `patches/proot` |
| [talloc](https://talloc.samba.org) | LGPL-3.0-or-later | `libtalloc.so`, used by proot |
| [libandroid-shmem](https://github.com/termux/libandroid-shmem) | BSD-3-Clause | `libandroid-shmem.so`, used by proot |
| [libxkbcommon](https://github.com/xkbcommon/libxkbcommon) | MIT/X11 | linked into the Rust core |
| [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) | MIT/X11 | compiled keymaps in `native/crates/kitty-compositor/xkb` |
| [alacritty_terminal](https://github.com/alacritty/alacritty) | Apache-2.0 | terminal emulation |
| [Smithay](https://github.com/Smithay/smithay) | MIT | Wayland compositor |
| [pulseaudio-rs](https://github.com/colinmarc/pulseaudio-rs), (c) Colin Marc | MIT | PulseAudio protocol, for sound from Linux |
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp) with ggml | MIT | offline speech recognition, `libkitty_speech*.so` (`native/speech`) |
| [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts), symbols only | MIT and OFL-1.1, the icon sets have their own licenses (see their license audit) | `assets/fonts`, icons in the terminal |
| [Mesa](https://mesa3d.org) (Turnip), patched with `patches/mesa` | MIT | `assets/gpu`, Vulkan driver for Linux windows, not in the F-Droid version |
| [AndroidSVG](https://github.com/BigBadaboom/androidsvg) | Apache-2.0 | icons of Linux apps |
| AndroidX, Jetpack Compose, Kotlin | Apache-2.0 | the app |

The themes dracula, catppuccin mocha, rosé pine, tokyo night and nord use the color values of the projects with the same
names. No code or files of theirs are included, and in the launcher some colors are lighter so text stays readable.

All other Rust crates are listed in `native/Cargo.lock`. They are under MIT, Apache-2.0, BSD, Zlib,
Unlicense, 0BSD, bzip2 or Unicode terms.

The exact sources of proot, talloc and libandroid-shmem, with the patches and the build script, are attached to
every release as `third-party-sources-<version>.tar.gz`.

The Whisper speech models (OpenAI, MIT) are not part of the app either. They are downloaded from huggingface.co when you
choose offline recognition in the settings.

Arch Linux ARM is not part of the app. It is downloaded from archlinuxarm.org when you set up Linux, and its packages
have their own licenses.
