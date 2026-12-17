# 🍡 MochiLive

Video → Live Photo (Motion Photo) untuk Android. Kotlin, Jetpack Compose, CameraX, Media3.

## Fitur
- Konversi video ke Live Photo, durasi 1–60 detik, sampul dari frame video atau dari galeri
- Galeri: Semua / Live Photo / Video / Foto (tekan & tahan Live Photo untuk memutar)
- Live Photo → Video (MP4 ke Movies/MochiLive)
- Edit Live Photo (potong, ganti sampul, simpan sebagai salinan baru)
- Kamera: mode Foto / Live / Video, durasi Live 3/5/10 detik, zoom, torch, timer, grid, balik kamera
- Format hasil: Google Motion Photo (JPEG + MP4 tertanam), disimpan di Pictures/MochiLive

## Build
Push ke GitHub (branch `main`), lalu buka tab Actions → "Build APK" → unduh artifact `MochiLive-apk`.
Untuk rilis: buat tag `v0.1.0`, APK otomatis terlampir di Releases.

Build lokal: `gradle assembleDebug` (Gradle 8.9, JDK 17).
