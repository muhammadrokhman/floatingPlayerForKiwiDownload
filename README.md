Saya mulai dengan mengecek versi terbaru action yang akan dipakai, lalu menulis workflow dan memeriksa sintaksnya.

Versi action sudah saya cek. Saya pakai `checkout@v7`, `setup-java@v5`, `setup-android@v4.0.0`, dan `upload-artifact@v7`. Sekarang saya tulis workflow-nya.

File `build-apk.yml` sudah saya kirim, dan sintaks YAML serta semua skripnya sudah saya periksa. Workflow ini membangun APK debug, menandatanganinya dengan keystore tetap (dibuat otomatis pada build pertama dan disimpan di repo), lalu mengunggahnya ke Releases supaya bisa diunduh langsung dari HP tanpa ZIP.

Langkah dari HP (cukup browser):
1. Buka repo Anda di github.com lewat browser. Kalau tombolnya tidak terlihat, aktifkan "Desktop site" di menu browser.
2. Pilih Add file → Create new file. Di kolom nama ketik `.github/workflows/build-apk.yml` (tanda garis miring otomatis membuat folder).
3. Buka file `build-apk.yml`, salin seluruh isinya ke editor GitHub, lalu tekan Commit changes.
4. Buka tab Actions → Build APK → Run workflow. Build pertama kira-kira 5–8 menit.
5. Setelah ada centang hijau, buka bagian Releases di halaman utama repo (gulir ke bawah) → Build #… → ketuk `app-debug-signed.apk`.
6. Izinkan "Install unknown apps" untuk browser Anda, lalu pasang. Kalau Play Protect memberi peringatan, pilih Install anyway.

Hal yang perlu diketahui:
- Keystore tetap membuat versi baru bisa dipasang menimpa versi lama tanpa uninstall, sehingga izin yang sudah diberikan tidak ter-reset. Tanpanya, tiap build punya tanda tangan acak. Keystore tidak memberi izin otomatis, jadi izin seperti akses semua file tetap diberikan sekali lewat Pengaturan Android.
- Keystore dan sandinya (`android`) tersimpan di repo, jadi pakai repo private. Ini cukup untuk pemakaian pribadi, tapi jangan dipakai untuk Play Store.
- Repo harus punya `gradlew` dan folder `gradle/wrapper` (Android Studio membuatnya otomatis). Build memakai JDK 17.
- Build jalan otomatis setiap commit ke `main` atau `master`. Hapus blok `push:` di file kalau ingin manual saja.

Proses build sungguhan hanya bisa dicoba di GitHub, jadi saya belum bisa mengujinya. Kalau ada langkah yang merah, kirim potongan lognya ke saya. Kalau log berkata "Unable to resolve action", turunkan angka versi action itu ke `@v4`. Anda juga bisa kirim nama repo (`pemilik/nama-repo`), lalu saya cek struktur proyeknya dan coba memasang file ini langsung tanpa salin-tempel.

Sources:
- [setup-android v4.0.0](https://github.com/android-actions/setup-android/releases/tag/v4.0.0)
- [actions/setup-java releases](https://github.com/actions/setup-java/releases)
- [setup-java v5.5.0 (GitHub Changelog)](https://github.blog/changelog/2026-07-08-setup-java-v5-5-0-signature-verification-kona-jdk-and-maven-fixes)# floatingPlayerForKiwiDownload
