# Nanda Drive Android (WebView + Auto-Backup WorkManager + GitHub Actions CI)

Project Android Studio (Kotlin) siap build menjadi `.apk` menggunakan **GitHub Actions** tanpa perlu menginstal Android Studio di laptop.

## Cara Build `.apk` Otomatis via GitHub Actions
1. Buat repositori baru di GitHub (misalnya `nanda-drive-android`).
2. Buka `app/build.gradle.kts`, ganti `GANTI_DENGAN_DEPLOYMENT_ID_KAMU` dengan URL Web App Google Apps Script `/exec` kamu (atau ubah langsung dari dalam aplikasi lewat tombol Back di halaman utama -> *Ubah URL Web App*).
3. Upload seluruh isi folder project ini ke repositori GitHub tersebut (pastikan folder `.github/workflows/build-apk.yml` ikut terunggah).
4. Buka tab **Actions** di GitHub -> pilih workflow **Build Nanda Drive Android APK** -> klik **Run workflow** (atau otomatis berjalan saat *push* ke branch `main`).
5. Setelah selesai (sekitar 2–3 menit), buka hasil run tersebut dan unduh file **`NandaDrive-debug-apk`** di bagian **Artifacts**, ekstrak `.zip`-nya, lalu instal `app-debug.apk` di HP Android kamu.

## Fitur Native di Dalam Aplikasi Android
- **WebView Full-Screen & Cookie Persistence**: Menjalankan tampilan Nanda Drive dengan sesi login tersimpan.
- **External Link & `.url` Handler**: Tautan Google Drive dan file `.url` otomatis dibuka di browser/aplikasi eksternal tanpa terblokir WebView.
- **Menu Pengaturan Perangkat (Tekan Tombol Back di Halaman Utama)**:
  - Pilih folder lokal HP (misalnya `DCIM/Camera`, `Documents`, `Download`) via Android Storage Access Framework (`OpenDocumentTree`).
  - Aktifkan/matikan **Backup Otomatis** (berjalan tiap 1 jam via `WorkManager` saat terhubung Wi-Fi dan baterai aman, langsung mengunggah ke folder `Backup Perangkat / [Model HP]` di pool).
  - Tombol **Jalankan Backup Sekarang** untuk sinkronisasi manual instan.
