# Fati-X Draw
## Build lewat GitHub
1. Buat repo baru di GitHub, upload semua isi folder ini (termasuk `.github`).
2. Tab **Actions** → workflow **Android Build** → **Run workflow** (otomatis juga jalan tiap push).
3. Setelah hijau, buka run tersebut → **Artifacts** → unduh `FatiXDraw-debug-apk`, ekstrak, install `app-debug.apk`.
## APK release bertanda tangan
Buat keystore: `keytool -genkey -v -keystore release.jks -alias fatix -keyalg RSA -keysize 2048 -validity 10000`
Tambahkan Secrets repo: `KEYSTORE_BASE64` (`base64 -w0 release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Lalu push tag: `git tag v0.1.0 && git push origin v0.1.0`.

## Stage 2 — Drawing canvas & brush engine
Modul: `brush-engine` (stamp brush, 6 kuas + eraser, simetri), `drawing-engine` (CanvasSurface, DrawingView, undo/redo berbasis patch).
Gestur: 1 jari/stylus = menggambar, 2 jari = geser / zoom / putar kanvas. Unit test: `gradle testDebugUnitTest`.

## Stage 3 — Layers, Color Studio, editing tools
Modul baru: `layer-engine` (layer, grup, blend, mask, clipping, compositor, undo), `color-studio` (HEX/RGB/HSV, harmoni, palet), `drawing-engine` (seleksi, transform, gradient, eyedropper).
Unit test: `gradle testDebugUnitTest`.

## Stage 4 — Animation studio
Modul baru: `animation-studio` (frame, timeline, onion skin, undo), `export-engine` (encoder GIF + MP4).
Lapisan di bawah layer animasi = background, di atasnya = foreground. Frame lama dikompres ke PNG di latar belakang.

## Stage 5 — 3D studio
Modul `three-d-engine`: viewport Filament (material PBR custom `lit_tex.filamat` yang dikompilasi dengan `matc` v1.51.0 — versi runtime Filament di Gradle harus sama), primitif, transformasi, cahaya, kamera orbit, 3D painting lewat UV, import/export GLB & OBJ, render PNG.
Jika memperbarui versi Filament, kompilasi ulang material: `matc -p mobile -a opengl -o lit_tex.filamat lit_tex.mat`.
