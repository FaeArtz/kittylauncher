# Quelle für alle Build-Skripte: isoliertes Rust (Android-Target + cargo-ndk) und das SDK.
# Nutzung: source scripts/env.sh
T="$HOME/.local/share/kittylauncher-toolchain"
export RUSTUP_HOME="$T/rustup"
export CARGO_HOME="$T/cargo"
export PATH="$CARGO_HOME/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export NDK_VERSION="30.0.16248370"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/$NDK_VERSION"
export CARGO_TARGET_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/native/target"
