package com.data.autocrawler

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.data.autocrawler.data.ApiClient
import com.data.autocrawler.data.AppDatabase
import com.data.autocrawler.data.CrawledItem
import com.data.autocrawler.data.DataParser
import com.data.autocrawler.data.ExcelExporter
import com.data.autocrawler.data.Profiles
import com.data.autocrawler.data.UpdateChecker
import com.data.autocrawler.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val dao by lazy { AppDatabase.get(this).itemDao() }
    private var lastResults: List<CrawledItem> = emptyList()

    /** Kata kunci yang hasilnya sedang ditampilkan; null = semua hasil tersimpan. */
    private var activeKeyword: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnCrawl.setOnClickListener { crawl() }
        binding.btnExport.setOnClickListener { export() }

        checkUpdate()

        lifecycleScope.launch {
            dao.observeAll().collect { list ->
                // Tampilkan hasil kata kunci terakhir supaya daftar tetap sederhana
                // dan tidak tercampur hasil pencarian lama.
                val shown = activeKeyword
                    ?.let { key -> list.filter { it.keyword.equals(key, ignoreCase = true) } }
                    ?: list
                lastResults = shown
                binding.textResults.text = if (shown.isEmpty()) {
                    getString(R.string.result_empty)
                } else {
                    val builder = SpannableStringBuilder()
                    shown.forEachIndexed { index, item ->
                        if (index > 0) builder.append("\n\n")
                        appendItem(builder, index + 1, item)
                    }
                    builder
                }
                binding.textResults.movementMethod = LinkMovementMethod.getInstance()
            }
        }
    }

    /**
     * Format ringkas: nomor, nama, telepon, alamat, lalu akun sosial.
     * Handle IG/FB/TikTok diberi span agar bisa diklik dan membuka aplikasinya.
     */
    private fun appendItem(builder: SpannableStringBuilder, number: Int, item: CrawledItem) {
        val fields = runCatching { JSONObject(item.fieldsJson) }.getOrDefault(JSONObject())
        val phone = fields.optString("telepon").trim()
            .ifBlank { fields.optString("telephone").trim() }
        val address = fields.optString("alamat").trim()
            .ifBlank { fields.optString("address").trim() }

        builder.append("$number. ${item.title}")
        if (phone.isNotBlank()) builder.append(", $phone")
        if (address.isNotBlank()) builder.append(", Alamat: $address")

        val socials = listOf(
            Triple("IG", fields.optString("instagram"), "https://instagram.com/"),
            Triple("FB", fields.optString("facebook"), "https://facebook.com/"),
            Triple("TikTok", fields.optString("tiktok"), "https://tiktok.com/@")
        )
        var socialCount = 0
        for ((label, raw, prefix) in socials) {
            val handle = raw.trim().removePrefix("@").trim()
            if (handle.isBlank()) continue
            builder.append(", $label : ")
            val start = builder.length
            builder.append(handle)
            builder.setSpan(
                SocialSpan(prefix + handle),
                start,
                builder.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            socialCount++
        }

        if (phone.isBlank() && address.isBlank() && socialCount == 0) {
            val summary = item.summary.take(120).ifBlank { item.content.take(120) }
            if (summary.isNotBlank()) builder.append("\n   $summary")
        }
    }

    /** Span yang membuka tautan sosial saat diketuk. */
    private inner class SocialSpan(private val url: String) : ClickableSpan() {
        override fun onClick(widget: View) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                toast("Tidak ada aplikasi untuk membuka $url")
            }
        }

        override fun updateDrawState(ds: TextPaint) {
            super.updateDrawState(ds)
            ds.color = Color.parseColor("#1565C0")
            ds.isUnderlineText = true
        }
    }

    /** Skor kelengkapan data; dipakai saat nama toko yang sama muncul beberapa kali. */
    private fun resultScore(item: CrawledItem): Int {
        val fields = runCatching { JSONObject(item.fieldsJson) }.getOrDefault(JSONObject())
        val phone = fields.optString("telepon").trim()
            .ifBlank { fields.optString("telephone").trim() }
        val address = fields.optString("alamat").trim()
            .ifBlank { fields.optString("address").trim() }
        var score = address.length.coerceAtMost(120)
        if (phone.isNotBlank()) score += 500
        score += listOf("instagram", "facebook", "tiktok")
            .count { fields.optString(it).isNotBlank() } * 200
        return score
    }

    private fun selectedProfile(): String = when (binding.spinnerProfile.selectedItemPosition) {
        1 -> Profiles.RESEP
        2 -> Profiles.TEMPAT
        3 -> Profiles.ARTIKEL
        4 -> Profiles.PRODUK
        5 -> Profiles.UMUM
        else -> Profiles.AUTO
    }

    private fun crawl() {
        val keyword = binding.editKeyword.text.toString().trim()
        if (keyword.isEmpty()) {
            toast("Kata kunci belum diisi")
            return
        }

        val limit = binding.editLimit.text.toString().toIntOrNull()?.coerceIn(1, 20) ?: 10
        val profile = selectedProfile()
        val unit = when (profile) {
            Profiles.RESEP -> "resep"
            Profiles.TEMPAT -> "tempat usaha"
            Profiles.ARTIKEL -> "artikel"
            Profiles.PRODUK -> "produk"
            Profiles.UMUM -> "halaman"
            else -> "item"
        }

        binding.btnCrawl.isEnabled = false
        binding.textStatus.text = "Mencari '$keyword' ($profile)…"

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val outcome = ApiClient.search(keyword, limit)
                val urls = outcome.urls
                if (urls.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        binding.textStatus.text =
                            "Tidak ada hasil untuk '$keyword' (${outcome.source})."
                    }
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    binding.textStatus.text =
                        "Mencari '$keyword' ($profile) via ${outcome.source}…"
                }

                // Satu toko bisa muncul di beberapa artikel; simpan sekali saja.
                // Kalau nama sama, pilih data yang paling lengkap (alamat panjang/bertelepon).
                val found = linkedMapOf<String, CrawledItem>()
                urls.forEachIndexed { index, url ->
                    withContext(Dispatchers.Main) {
                        binding.textStatus.text = "Mengambil ${index + 1}/${urls.size}: $url"
                    }

                    try {
                        val html = ApiClient.fetch(url)
                        DataParser.parse(html, url, keyword, profile).forEach { item ->
                            val key = item.title.lowercase()
                                .replace(Regex("[^a-z0-9]+"), " ")
                                .trim()
                            val existing = found[key]
                            if (existing == null || resultScore(item) > resultScore(existing)) {
                                found[key] = item
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Dilewati: $url", e)
                    }

                    delay(1200) // beri jeda agar tidak membebani situs sumber
                }

                val results = found.values.toList()
                activeKeyword = keyword
                dao.deleteByKeyword(keyword)
                dao.insertAll(results)

                withContext(Dispatchers.Main) {
                    binding.textStatus.text =
                        if (results.isEmpty()) {
                            "Selesai: tidak ada data yang cocok dari ${urls.size} URL " +
                                    "(${outcome.source})."
                        } else {
                            "Selesai: ${results.size} $unit berhasil diekstrak dari " +
                                    "${urls.size} URL (${outcome.source})."
                        }
                    toast("Berhasil ${results.size} $unit")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Crawl gagal", e)
                withContext(Dispatchers.Main) {
                    binding.textStatus.text = "Gagal: ${e.message}"
                    toast(e.message ?: "Terjadi kesalahan")
                }
            } finally {
                withContext(Dispatchers.Main) {
                    binding.btnCrawl.isEnabled = true
                }
            }
        }
    }

    private fun export() {
        if (lastResults.isEmpty()) {
            toast("Belum ada data untuk diekspor")
            return
        }

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_TITLE, "crawl_${System.currentTimeMillis()}.xlsx")
        }
        exportLauncher.launch(intent)
    }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val uri = result.data?.data ?: return@registerForActivityResult

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val stream = contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Tidak bisa membuka file tujuan")
                    stream.use { ExcelExporter.write(lastResults, it, selectedProfile()) }
                    withContext(Dispatchers.Main) { toast("File XLSX tersimpan") }
                } catch (e: Throwable) {
                    // Throwable sengaja dipakai agar NoClassDefFoundError tidak menutup aplikasi.
                    Log.e(TAG, "Export gagal", e)
                    withContext(Dispatchers.Main) {
                        toast("Gagal export: ${e.message}")
                    }
                }
            }
        }

    private var pendingApk: File? = null

    private val installPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            pendingApk?.let { apk ->
                pendingApk = null
                installApk(apk)
            }
        }

    /** Cek rilis terbaru di GitHub saat aplikasi dibuka. */
    private fun checkUpdate() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val info = UpdateChecker.check() ?: return@launch
                withContext(Dispatchers.Main) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Versi terbaru tersedia")
                        .setMessage(
                            "Versi ${info.versionLabel} sudah dirilis di GitHub.\n\n" +
                                    info.notes.take(300).ifBlank { "Perbarui aplikasi sekarang?" }
                        )
                        .setPositiveButton("Unduh & pasang") { _, _ -> downloadUpdate(info) }
                        .setNegativeButton("Nanti", null)
                        .show()
                }
            } catch (e: Exception) {
                // Update bukan fitur inti; gagal cek tidak boleh mengganggu pemakaian.
                Log.w(TAG, "Cek update gagal", e)
            }
        }
    }

    private fun downloadUpdate(info: UpdateChecker.UpdateInfo) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                withContext(Dispatchers.Main) {
                    binding.textStatus.text = "Mengunduh versi ${info.versionLabel}…"
                }

                val dir = File(cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "app-update.apk")
                if (apk.exists()) apk.delete()
                ApiClient.download(info.apkUrl, apk)

                withContext(Dispatchers.Main) { installApk(apk) }
            } catch (e: Exception) {
                Log.e(TAG, "Unduh update gagal", e)
                withContext(Dispatchers.Main) {
                    binding.textStatus.text = "Gagal mengunduh update: ${e.message}"
                    toast("Gagal mengunduh update")
                }
            }
        }
    }

    private fun installApk(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            if (pendingApk == null) {
                pendingApk = apk
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
                installPermissionLauncher.launch(intent)
            } else {
                pendingApk = null
                toast("Izin memasang dari sumber tidak dikenal diperlukan")
            }
            return
        }

        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "AutoCrawler"
    }
}
