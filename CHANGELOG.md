# Changelog

All notable changes to **OpenZ KISS** are documented in this file.

## [2.1.0-suckless] - 2026-12-20

### Changed
- **Extreme KISS / Suckless UI overhaul**: Replaced Jetpack Compose, Material 3, ViewModel, Settings, and Theme layers with a single-file pure Android SDK `Activity` (`MainActivity.kt`) using `ListView` + `BaseAdapter` + `Typeface.MONOSPACE` in a monochrome terminal palette (`#000000` background, `#00D26A` directories/active toggles, `#FFB000` archives, `#FF5555` destructive actions).
- **Minimal Gradle dependencies**: Stripped `compose`, `material3`, `material-icons-extended`, `activity-compose`, `lifecycle-viewmodel-compose`, `lifecycle-runtime-compose`, and `kotlin-plugin-compose`. Only `androidx.core:core:1.13.1` (for `FileProvider`) remains in runtime dependencies.
- **New suckless logo & theme**: Replaced `ic_launcher.xml` with a sharp brutalist geometric `Z` monogram inside a bordered black frame with a `#00D26A` terminal cursor accent, and updated `themes.xml` to pure `#000000`.
- **Android 15 edge-to-edge & lifecycle hardening**: Added `WindowInsets` handling for API 26–35 and guarded main-thread callbacks against destroyed/finishing activities with clean executor shutdown in `onDestroy()`.
- **Simplified navigation**: Added virtual `..` parent row, inline top-bar controls (`[/]` filter, `[N^]`/`[Sv]`/`[D^]` sort, `[.]` dotfiles, `[+]` new folder / `[EX]` extract), inline selection/clipboard bars, and tap-to-select monospace tags (`[D]`, `[Z]`, `[F]`, `[*]`).

### Removed
- `app/src/main/java/org/openz/kiss/data/Settings.kt`
- `app/src/main/java/org/openz/kiss/ui/BrowserScreen.kt`
- `app/src/main/java/org/openz/kiss/ui/BrowserViewModel.kt`
- `app/src/main/java/org/openz/kiss/ui/Dialogs.kt`
- `app/src/main/java/org/openz/kiss/ui/Theme.kt`
- `ThemeMode` enum from `Models.kt`
- `vectorDrawables.useSupportLibrary` from `app/build.gradle.kts`

## [2.0.0-kiss] - 2026-12-20

### Added
- Initial OpenZ KISS rewrite with pure-Rust `openz_core` engine (`zip`, `sevenz-rust2`, `tar`, `flate2`, `bzip2`, `lzma-rs`) via JNI.
- GitHub Actions CI workflow (`.github/workflows/android.yml`) building `arm64-v8a`, `armeabi-v7a`, and `x86_64` native libraries, running Rust and Kotlin unit tests, and publishing debug/release APKs.
- Indonesian `README.md` documentation.
