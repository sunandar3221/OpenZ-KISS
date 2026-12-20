# OpenZ KISS

Minimal Android archive manager & file browser (**Keep It Simple, Stupid**) powered by a **100% pure-Rust engine** (`openz_core`) and a thin **Kotlin + Jetpack Compose** UI.

- **Package**: `org.openz.kiss` (can be installed alongside the original OpenZ)
- **Engine**: Pure Rust (`zip`, `sevenz-rust2`, `tar`, `flate2`, `bzip2`, `lzma-rs`) via JNI
- **UI**: Kotlin + Jetpack Compose (Material 3: System, Light, Dark, AMOLED)
- **Build / Test / Release**: **GitHub Actions only** (no local Android SDK or Rust toolchain needed)

## Supported Formats

| Format | List | Extract | Create | Password |
| --- | :---: | :---: | :---: | :---: |
| ZIP (Deflate / AES-256) | Yes | Yes | Yes | Yes |
| 7Z (LZMA2 / AES-256) | Yes | Yes | Yes | Yes |
| TAR | Yes | Yes | Yes | — |
| TAR.GZ / TGZ | Yes | Yes | Yes | — |
| TAR.BZ2 / TBZ2 | Yes | Yes | Yes | — |
| TAR.XZ / TXZ | Yes | Yes | Yes | — |
| GZ / BZ2 / XZ | Yes | Yes | Engine | — |

## What Was Removed (KISS)

To keep the codebase small, fast, and easy to maintain, OpenZ KISS intentionally omits:

- Shizuku / privileged shell service
- Built-in text viewer/editor
- Third-party AIDL plugin system
- SAF `DocumentsProvider` / `PickerActivity`
- RAR4 / RAR5 native C/C++ bindings

## Build & Release

All builds, tests, and releases run automatically in GitHub Actions (`.github/workflows/android.yml`):

- **Rust tests**: `cargo test --manifest-path rust/Cargo.toml`
- **Rust Android libs**: `cargo ndk` builds `arm64-v8a`, `armeabi-v7a`, `x86_64` into `app/src/main/jniLibs/`
- **Kotlin tests**: `gradle :app:testDebugUnitTest`
- **APKs**: `app-debug.apk` and `app-release.apk` (R8 minified)
- **Rolling prerelease**: updated automatically on every push to `main` (`latest`)
- **Tagged release**: created automatically on tags matching `v*`

### Optional Release Signing

Add these repository secrets to sign `app-release.apk` with your own keystore:

```
OPENZ_KEYSTORE_BASE64
OPENZ_KEYSTORE_PASSWORD
OPENZ_KEY_ALIAS
OPENZ_KEY_PASSWORD
```

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE).
