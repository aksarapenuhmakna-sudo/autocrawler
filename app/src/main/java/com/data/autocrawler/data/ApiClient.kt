package com.data.autocrawler.data

import android.net.Uri
import android.util.Base64
import com.data.autocrawler.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object ApiClient {

    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Hasil pencarian beserta mesin yang dipakai (untuk ditampilkan di status). */
    data class SearchOutcome(val urls: List<String>, val source: String)

    /**
     * Urutan pencarian:
     * 1. Google Custom Search (kalau kredensial terisi & project masih berhak).
     * 2. DuckDuckGo HTML — fallback utama karena hasilnya relevan tanpa API key.
     * 3. Bing HTML — fallback terakhir, dengan filter relevansi.
     *
     * Custom Search JSON API sudah ditutup untuk pelanggan baru sejak 2023,
     * jadi 403/400 dari Google otomatis tidak membuat aplikasi gagal.
     * Bing tanpa cookie sering mengembalikan hasil acak, jadi dipakai paling akhir.
     */
    suspend fun search(keyword: String, limit: Int): SearchOutcome = withContext(Dispatchers.IO) {
        val useGoogle = !BuildConfig.SEARCH_API_KEY.startsWith("ISI_") &&
                !BuildConfig.SEARCH_ENGINE_ID.startsWith("ISI_")

        if (useGoogle) {
            try {
                val results = searchGoogle(keyword, limit)
                if (results.isNotEmpty()) return@withContext SearchOutcome(results, "Google")
            } catch (_: Exception) {
                // Lanjut ke fallback tanpa menggagalkan seluruh proses crawl.
            }
        }

        try {
            val ddg = searchDuckDuckGo(keyword, limit)
            if (ddg.isNotEmpty()) return@withContext SearchOutcome(ddg, "DuckDuckGo")
        } catch (_: Exception) {
            // Lanjut ke Bing.
        }

        val bing = try {
            searchBing(keyword, limit)
        } catch (_: Exception) {
            emptyList()
        }
        SearchOutcome(bing, "Bing")
    }

    private fun searchGoogle(keyword: String, limit: Int): List<String> {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val url = "https://www.googleapis.com/customsearch/v1" +
                "?key=${BuildConfig.SEARCH_API_KEY}" +
                "&cx=${BuildConfig.SEARCH_ENGINE_ID}" +
                "&q=$q&num=$limit"

        val body = get(url)
        val root = JSONObject(body)
        val items = root.optJSONArray("items") ?: JSONArray()

        return (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.optString("link")?.takeIf { it.startsWith("http") }
        }.distinct().take(limit)
    }

    private fun searchBing(keyword: String, limit: Int): List<String> {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val html = get("https://www.bing.com/search?q=$q&count=$limit&setlang=id&cc=ID")
        val doc = Jsoup.parse(html)
        val tokens = keywordTokens(keyword)

        return doc.select("li.b_algo").mapNotNull { li ->
            val a = li.selectFirst("h2 a") ?: return@mapNotNull null
            // Tanpa cookie, Bing kadang mengembalikan hasil yang tidak nyambung
            // dengan kata kunci. Buang hasil yang tidak memuat satu pun kata kunci.
            if (tokens.isNotEmpty() &&
                tokens.none { li.text().contains(it, ignoreCase = true) }
            ) {
                return@mapNotNull null
            }
            decodeBingUrl(a.attr("abs:href"))
        }.distinct().take(limit)
    }

    /** Bing membungkus URL hasil dengan base64 pada parameter "u" (prefiks "a1"). */
    private fun decodeBingUrl(href: String): String? {
        if (href.startsWith("http") && !href.contains("bing.com/ck/a")) return href

        val raw = Uri.parse(href).getQueryParameter("u") ?: return null
        val payload = if (raw.startsWith("a1")) raw.substring(2) else raw
        var base64 = payload.replace('-', '+').replace('_', '/')
        while (base64.length % 4 != 0) base64 += "="

        return try {
            String(Base64.decode(base64, Base64.DEFAULT), Charsets.UTF_8)
                .takeIf { it.startsWith("http") }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun searchDuckDuckGo(keyword: String, limit: Int): List<String> {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val html = get("https://html.duckduckgo.com/html/?q=$q")
        val doc = Jsoup.parse(html)

        return doc.select("a.result__a").mapNotNull { a ->
            val href = a.attr("href").let {
                when {
                    it.startsWith("//") -> "https:$it"
                    it.startsWith("/") -> "https://duckduckgo.com$it"
                    else -> it
                }
            }
            val decoded = Uri.parse(href).getQueryParameter("uddg") ?: href
            decoded.takeIf { it.startsWith("http") }
        }.distinct().take(limit)
    }

    /** Kata kunci bermakna (>= 4 huruf) untuk mengukur relevansi hasil. */
    private fun keywordTokens(keyword: String): List<String> =
        keyword.lowercase().split(Regex("\\s+")).filter { it.length >= 4 }

    suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        get(url)
    }

    /** Unduh file biner (dipakai oleh fitur auto-update). */
    suspend fun download(url: String, destination: File) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AutoCrawler/1.1 (Android; +https://example.local)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw NetworkException("HTTP ${response.code} saat mengunduh $url")
            }
            val body = response.body ?: throw NetworkException("Response body kosong")
            body.byteStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
            )
            .build()

        client.newCall(request).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // Sertakan potongan body supaya error Google (API key/CX/kuota) mudah didiagnosis.
                val detail = bodyText.take(300).replace(Regex("\\s+"), " ")
                throw NetworkException("HTTP ${response.code} untuk $url. $detail")
            }
            return bodyText
        }
    }
}

class NetworkException(message: String, cause: Throwable? = null) : Exception(message, cause)
