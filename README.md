# AutoCrawler (Android)

Aplikasi Android untuk mencari data dari **hasil pencarian umum**, mengekstrak data terstruktur, lalu mengekspornya ke file `.xlsx`. Tidak terbatas pada resep: tersedia mode Otomatis, Resep, Tempat Usaha, Artikel, Produk, dan Umum.

Package: `com.data.autocrawler`

## Fitur

- Input kata kunci (contoh: `resep rendang` atau `toko kopi di Surabaya`), jumlah hasil, dan mode ekstraksi.
- Pencarian memakai **Tavily Search API** bila `TAVILY_API_KEY` diisi (free tier 1.000 kredit/bulan), lalu **Google Custom Search JSON API**, lalu **DuckDuckGo HTML/Lite**.
- **Fallback otomatis** ke DuckDuckGo, lalu Bing HTML, jika mesin sebelumnya menolak (403/400/202) atau kredensial belum diisi. DuckDuckGo dicoba lewat dua endpoint (html + lite) karena salah satunya kadang membalas halaman tantangan. Hasil Bing disaring berdasarkan kata kunci karena tanpa cookie Bing sering mengembalikan hasil yang tidak relevan.
- Untuk artikel daftar (mis. "5 Kedai Kopi Legendaris di Surabaya"), tiap toko dipecah menjadi **satu baris**: nomor, nama, telepon (bila ada), dan alamat. Duplikat antar-artikel digabung dengan memilih data terlengkap, dan toko yang jelas berada di kota lain disaring.
- Tampilan hasil dibuat ringkas seperti daftar belanja: `1. Nama Toko, +62..., Alamat: ..., IG : nama` (tanpa ringkasan/URL).
- Akun **Instagram / Facebook / TikTok** diambil dari JSON-LD `sameAs` atau tautan/teks di halaman toko (kredit foto diabaikan). Handle tampil biru di akhir baris dan bisa diketuk untuk membuka aplikasi atau situsnya; kolomnya juga ikut terekspor ke XLSX.
- Ekstrak JSON-LD `schema.org` apa saja:
  - Resep → `Recipe` (Bahan, Langkah, Waktu, Porsi).
  - Tempat usaha → `LocalBusiness` / `CafeOrCoffeeShop` / `Restaurant` / `Store` (Alamat, Telepon, Jam, Rating, Harga, Koordinat, akun Instagram/Facebook/TikTok).
  - Artikel → `Article` / `NewsArticle` / `BlogPosting` (Penulis, Tanggal).
  - Produk → `Product` (Merek, Harga, SKU).
  - `ItemList` → dipecah jadi satu baris per entri (misalnya artikel “10 coffee shop di Surabaya”).
  - Fallback meta tag + heuristik alamat/telepon bila tidak ada JSON-LD.
- Simpan hasil ke **Room** agar tidak perlu crawl ulang.
- Export `.xlsx` dengan sheet:
  - `Data` — satu baris per hasil + kolom dinamis + `Detail JSON`.
  - `Detail` — satu baris per field.
  - `Bahan` — khusus mode Resep, satu baris per bahan.

## Cara menjalankan

1. Buka folder `autocrawler` dengan **Android Studio** (butuh JDK 17+, bukan Java 8).
2. Biarkan Gradle sync (atau jalankan `gradlew.bat` / `./gradlew`). `gradle-wrapper.jar` sudah disertakan.
   - `gradlew.bat` memakai **`JAVA_HOME`** bila diisi. Pastikan variabel itu mengarah ke JDK 17/21, misalnya:
     ```powershell
     setx JAVA_HOME "C:\Users\<nama>\.jdks\jbr-21.0.11"
     ```
   - Kalau `JAVA_HOME` kosong, wrapper memakai `java` dari `PATH`. Jangan biarkan `PATH` menunjuk ke Java 8.
3. Isi kredensial di file **`local.properties`** (file ini sudah ada dan **tidak ikut ke GitHub**):

```properties
SEARCH_API_KEY=AIza...
SEARCH_ENGINE_ID=xxxx:yyyy
TAVILY_API_KEY=tvly-...   # opsional; kalau kosong otomatis pakai DuckDuckGo
```

   - **API key**: Google Cloud Console → aktifkan **Custom Search API** → **Credentials → Create API key**.
   - **CX**: https://programmablesearchengine.google.com/ → buat search engine (centang *Search the entire web*) → salin **Search engine ID**.
   - **Batasi API key** dengan package `com.data.autocrawler` + SHA-1:
     `EE:77:47:0B:D1:55:2C:B3:FD:60:91:DD:B6:F1:6F:EB:C9:BF:EE:A7`
   - Untuk build GitHub, daftarkan juga Repository Secrets: `SEARCH_API_KEY`, `SEARCH_ENGINE_ID`, dan `TAVILY_API_KEY` (opsional). Workflow akan menulis ketiganya ke `local.properties` saat build.

4. Jalankan ke emulator/HP. Jika Google menolak atau kredensial kosong, aplikasi otomatis memakai fallback DuckDuckGo/Bing (tidak resmi; bisa berubah kapan saja).

### Menyesuaikan CSE untuk query non-resep

Untuk query seperti `toko kopi di Surabaya`, hapus entri lama di **Sites to search** (misalnya `www.google.com/*` atau domain resep). Aktifkan **Search the entire web** bila tersedia, atau tambahkan domain artikel/direktori lokal, misalnya `kompas.com`, `detik.com`, `suara.com`, `tribunnews.com`, `tripadvisor.com`.

> CSE mencari **halaman web**, bukan database Google Maps. Untuk data tempat yang paling lengkap (alamat, jam, rating, koordinat), Google Places API lebih akurat, tetapi memerlukan kredensial dan pengaturan billing terpisah.

## Struktur utama

```
app/src/main/java/com/data/autocrawler/
├── AutoCrawlerApp.kt        # MultiDex application
├── MainActivity.kt          # UI + orkestrasi coroutine + pilihan mode
└── data/
    ├── CrawledItem.kt       # Entity Room / model generik
    ├── ItemDao.kt
    ├── AppDatabase.kt
    ├── ApiClient.kt         # Google CSE / DuckDuckGo + fetch halaman
    ├── DataParser.kt        # Jsoup + JSON-LD parser generik + ItemList
    └── ExcelExporter.kt     # Apache POI → XSSFWorkbook (kolom dinamis)
```

## Catatan penting

- Jangan scrape halaman hasil Google/Bing secara langsung (captcha + ToS).
- Beri jeda antar-request; kode sudah membersihkan `delay(1200)` per URL.
- Banyak situs menyisipkan JSON-LD `schema.org` — ini sumber paling mudah diparse. Kualitas data tempat bergantung pada situs yang terindeks CSE.
- `.xlsx` dipilih daripada `.xls` karena batas baris `.xls` hanya 65.536.
- Proyek ini untuk data publik. Cek `robots.txt`/ToS situs sebelum memakai hasilnya secara komersial.

## GitHub build + auto-update (satu klik dari Android Studio)

Repositori default: `aksarapenuhmakna-sudo/autocrawler`. Kalau nama repo berbeda, ubah `UPDATE_REPO` di `app/build.gradle.kts`.

### Setup sekali

1. Buat repo kosong bernama `autocrawler` di GitHub.
2. Di Android Studio: **File → Settings → Version Control → Git** → pastikan path `git.exe` benar → **Test**.
3. Login GitHub pertama kali lewat Git Credential Manager (browser akan muncul saat push pertama).
4. Tambah External Tool:
   **File → Settings → Tools → External Tools → +**
   - **Name:** `Publish Update to GitHub`
   - **Program:** `powershell.exe`
   - **Arguments:** `-ExecutionPolicy Bypass -File "$ProjectFileDir$\publish.ps1"`
   - **Working directory:** `$ProjectFileDir$`
5. Push awal (cukup sekali):
   ```bash
   cd autocrawler
   git push -u origin main
   ```

### Cara rilis setiap kali ada perubahan

1. Klik **Tools → External Tools → Publish Update to GitHub**.
2. `publish.ps1` otomatis:
   - menaikkan `VERSION_CODE` (2 → 3) dan `VERSION_NAME` (1.1 → 1.2) di `app/version.properties`,
   - `git add` + `git commit` + `git push origin main`.
3. GitHub Actions otomatis:
   - build APK debug,
   - baca versi dari `version.properties`,
   - bandingkan dengan Release terakhir,
   - kalau lebih baru → buat **GitHub Release** berisi `app-debug.apk`.
4. Aplikasi di HP saat dibuka mendeteksi versi baru → dialog **“Versi terbaru tersedia”** → unduh & pasang.

**Tidak perlu lagi membuat tag manual.**

### Versi & tanda tangan

- Versi disimpan di `app/version.properties` dan dibaca oleh `build.gradle.kts`.
- `app/debug.keystore` dipakai bersama Android Studio **dan** GitHub Actions supaya APK baru bisa menimpa APK lama.
- ⚠️ **Uninstall APK lama di HP sekali** setelah perubahan ini, karena kunci debugnya sekarang memakai keystore repo.

### Catatan auto-update

- Push biasa tanpa tombol Publish tetap build, tapi tidak membuat Release karena versinya sama.
- Perlu izin **Install unknown apps**; aplikasi akan mengarahkan ke Pengaturan bila belum aktif.
- Cek update memakai GitHub Releases API tanpa token (batas 60 request/jam per IP) — cukup untuk pemakaian normal.
- Build di Android Studio tetap bisa seperti biasa; GitHub hanya dipakai untuk rilis & distribusi APK.
