# OpenZ KISS

Manajer arsip dan penjelajah berkas Android yang minimalis (**Keep It Simple, Stupid**) dengan **engine 100% pure Rust** (`openz_core`) serta UI tipis **Kotlin + Jetpack Compose**.

- **Package**: `org.openz.kiss` (bisa terpasang berdampingan dengan OpenZ versi asli)
- **Engine**: Pure Rust (`zip`, `sevenz-rust2`, `tar`, `flate2`, `bzip2`, `lzma-rs`) lewat JNI
- **UI**: Kotlin + Jetpack Compose (Material 3: Sistem, Terang, Gelap, AMOLED)
- **Build / Test / Rilis**: **Hanya lewat GitHub Actions** (tidak perlu Android SDK maupun toolchain Rust di lokal)

## Format yang Didukung

| Format | Lihat Isi | Ekstrak | Buat | Kata Sandi |
| --- | :---: | :---: | :---: | :---: |
| ZIP (Deflate / AES-256) | Ya | Ya | Ya | Ya |
| 7Z (LZMA2 / AES-256) | Ya | Ya | Ya | Ya |
| TAR | Ya | Ya | Ya | — |
| TAR.GZ / TGZ | Ya | Ya | Ya | — |
| TAR.BZ2 / TBZ2 | Ya | Ya | Ya | — |
| TAR.XZ / TXZ | Ya | Ya | Ya | — |
| GZ / BZ2 / XZ | Ya | Ya | Engine | — |

## Fitur yang Sengaja Dihapus (KISS)

Agar kode tetap ringkas, cepat, dan mudah dirawat, OpenZ KISS sengaja tidak menyertakan:

- Shizuku / privileged shell service
- Penampil dan editor teks bawaan
- Sistem plugin pihak ketiga berbasis AIDL
- SAF `DocumentsProvider` / `PickerActivity`
- Binding C/C++ native untuk RAR4 / RAR5

## Build & Rilis

Seluruh proses build, pengujian, dan rilis berjalan otomatis di GitHub Actions (`.github/workflows/android.yml`):

- **Test Rust**: `cargo test --manifest-path rust/Cargo.toml`
- **Build library Android Rust**: `cargo ndk` membangun `arm64-v8a`, `armeabi-v7a`, dan `x86_64` ke `app/src/main/jniLibs/`
- **Test Kotlin**: `gradle :app:testDebugUnitTest`
- **APK**: `app-debug.apk` dan `app-release.apk` (diperkecil dengan R8)
- **Prerelease bergulir**: diperbarui otomatis setiap push ke `main` (tag `latest`)
- **Rilis bertag**: dibuat otomatis saat mendorong tag `v*`

### Signing Rilis (Opsional)

Tambahkan secrets berikut di pengaturan repository agar `app-release.apk` ditandatangani dengan keystore milikmu sendiri:

```
OPENZ_KEYSTORE_BASE64
OPENZ_KEYSTORE_PASSWORD
OPENZ_KEY_ALIAS
OPENZ_KEY_PASSWORD
```

## Lisensi

GNU General Public License v3.0 — lihat [LICENSE](LICENSE).
