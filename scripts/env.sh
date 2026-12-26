# Quelle für alle Build-Skripte: isoliertes Rust (Android-Target + cargo-ndk) und das SDK.
# Nutzung: source scripts/env.sh
T="$HOME/.local/share/kittylauncher-toolchain"
export RUSTUP_HOME="$T/rustup"
export CARGO_HOME="$T/cargo"
export PATH="$CARGO_HOME/bin:$PATH"
export NDK_VERSION="30.0.16248370"
# Ein schon gesetztes ANDROID_HOME (z. B. /opt/android-sdk) nur nehmen, wenn das passende NDK dort liegt:
# sonst bricht der Bau später an Lizenz oder fehlendem NDK ab.
if [ -z "${ANDROID_HOME:-}" ] || [ ! -d "$ANDROID_HOME/ndk/$NDK_VERSION" ]; then
  [ -n "${ANDROID_HOME:-}" ] && [ "$ANDROID_HOME" != "$HOME/Android/Sdk" ] && echo "env.sh: kein NDK $NDK_VERSION in $ANDROID_HOME, nehme ~/Android/Sdk" >&2
  ANDROID_HOME="$HOME/Android/Sdk"
fi
export ANDROID_HOME
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$NDK_VERSION"
export CARGO_TARGET_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/native/target"
