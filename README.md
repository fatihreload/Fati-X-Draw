# Fati-X Draw
## Build lewat GitHub
1. Buat repo baru di GitHub, upload semua isi folder ini (termasuk `.github`).
2. Tab **Actions** → workflow **Android Build** → **Run workflow** (otomatis juga jalan tiap push).
3. Setelah hijau, buka run tersebut → **Artifacts** → unduh `FatiXDraw-debug-apk`, ekstrak, install `app-debug.apk`.
## APK release bertanda tangan
Buat keystore: `keytool -genkey -v -keystore release.jks -alias fatix -keyalg RSA -keysize 2048 -validity 10000`
Tambahkan Secrets repo: `KEYSTORE_BASE64` (`base64 -w0 release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Lalu push tag: `git tag v0.1.0 && git push origin v0.1.0`.
