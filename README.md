# AutoCrawler (Android)

Aplikasi Android untuk mencari resep dari **hasil pencarian umum**, mengekstrak data terstruktur, lalu mengekspornya ke file `.xlsx`.

Package: `com.data.autocrawler`

## Fitur

- Input kata kunci / subject (contoh: `resep rendang`) dan jumlah hasil (1–20).
- Pencarian memakai **Google Custom Search JSON API**.
- **Fallback otomatis** ke endpoint HTML DuckDuckGo jika API key belum diisi (untuk prototyping).
- Ekstrak `schema.org/Recipe` dari **JSON-LD**; fallback ke meta tag bila tidak ada.
- Simpan hasil ke **Room** agar tidak perlu crawl ulang.
- Export `.xlsx` dengan dua sheet:
  - `Resep` — satu baris per resep.
  - `Bahan` — satu baris per bahan.

## Cara menjalankan

1. Buka folder `autocrawler` dengan **Android Studio** (butuh JDK 17, bukan Java 8).
2. Biarkan Gradle sync (atau jalankan `gradlew.bat` / `./gradlew`). `gradle-wrapper.jar` sudah disertakan.
3. Isi kredensial di `app/build.gradle.kts`:

```kotlin
buildConfigField("String", "SEARCH_API_KEY", "\"API_KEY_ANDA\"")
buildConfigField("String", "SEARCH_ENGINE_ID", "\"CX_ANDA\"")
```

   - Buat Custom Search Engine di https://programmablesearchengine.google.com/
   - Aktifkan **Custom Search API** di Google Cloud Console.
   - **Batasi API key** dengan package name `com.data.autocrawler` + SHA-1 debug/release agar tidak disalahgunakan.

4. Jalankan ke emulator/HP. Jika kredensial masih berisi `ISI_API_KEY_ANDA`, aplikasi memakai fallback DuckDuckGo (tidak resmi; bisa berubah kapan saja).

## Struktur utama

```
app/src/main/java/com/data/autocrawler/
├── AutoCrawlerApp.kt        # MultiDex application
├── MainActivity.kt          # UI + orkestrasi coroutine
└── data/
    ├── Resep.kt             # Entity Room / model
    ├── ResepDao.kt
    ├── AppDatabase.kt
    ├── ApiClient.kt         # Google CSE / DuckDuckGo + fetch halaman
    ├── RecipeParser.kt      # Jsoup + JSON-LD parser
    └── ExcelExporter.kt     # Apache POI → XSSFWorkbook
```

## Catatan penting

- Jangan scrape halaman hasil Google/Bing secara langsung (captcha + ToS).
- Beri jeda antar-request; kode sudah membersihkan `delay(1200)` per URL.
- Banyak situs resep menyisipkan JSON-LD `Recipe` — ini sumber paling mudah diparse.
- `.xlsx` dipilih daripada `.xls` karena batas baris `.xls` hanya 65.536.
- Proyek ini untuk data publik. Cek `robots.txt`/ToS situs sebelum memakai hasilnya secara komersial.

## GitHub build + auto-update

Repositori default yang dipakai fitur update: `aksarapenuhmakna-sudo/autocrawler`.
Kalau nama repo Anda berbeda, ubah di `app/build.gradle.kts`:

```kotlin
buildConfigField("String", "UPDATE_REPO", "\"USER/NAMA_REPO\"")
```

### Menyiapkan repo

```bash
cd autocrawler
git remote add origin https://github.com/aksarapenuhmakna-sudo/autocrawler.git
git push -u origin main
```

### Build otomatis

`.github/workflows/build.yml` akan:

- Build APK setiap `push` ke `main` → tersimpan sebagai **Artifact** Actions.
- Saat ada tag `v2`, `v3`, … → APK dipublikasikan sebagai **GitHub Release**.

Contoh rilis baru:

```bash
git tag v3
git push origin v3
```

Angka pada tag (`v3`) harus sama dengan `versionCode` di `build.gradle.kts`. Aplikasi membandingkan angka ini dengan `BuildConfig.VERSION_CODE`; kalau lebih baru, muncul dialog **“Versi terbaru tersedia”** dan APK langsung diunduh serta dipasang.

### Catatan auto-update

- Perlu izin **Install unknown apps**; aplikasi akan mengarahkan ke Pengaturan bila belum diizinkan.
- Pemeriksaan update memakai GitHub Releases API tanpa token (batas 60 request/jam per IP) — cukup untuk pemakaian normal.
- Sync dan run di Android Studio tetap bisa dilakukan seperti biasa; GitHub hanya dipakai untuk build rilis dan distribusi APK.
