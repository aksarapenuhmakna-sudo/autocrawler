package com.data.autocrawler.data

import android.net.Uri
import android.util.Base64
import com.data.autocrawler.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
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
     * 1. Tavily (kalau API key diisi) — hasil bersih dan relevan untuk ekstraksi.
     * 2. Google Custom Search (kalau kredensial terisi & project masih berhak).
     * 3. DuckDuckGo HTML/Lite — fallback utama tanpa API key.
     * 4. Bing HTML — fallback terakhir, dengan filter relevansi.
     *
     * Custom Search JSON API sudah ditutup untuk pelanggan baru sejak 2023,
     * jadi 403/400 dari Google otomatis tidak membuat aplikasi gagal.
     * Bing tanpa cookie sering mengembalikan hasil acak, jadi dipakai paling akhir.
     */
    suspend fun search(keyword: String, limit: Int): SearchOutcome = withContext(Dispatchers.IO) {
        if (!BuildConfig.TAVILY_API_KEY.startsWith("ISI_") &&
            BuildConfig.TAVILY_API_KEY.isNotBlank()
        ) {
            try {
                val results = searchTavily(keyword, limit)
                if (results.isNotEmpty()) return@withContext SearchOutcome(results, "Tavily")
            } catch (_: Exception) {
                // Lanjut ke mesin berikutnya kalau kredit habis / key salah.
            }
        }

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

    /** Tavily Search API: kirim JSON, ambil daftar URL hasil teratas. */
    private fun searchTavily(keyword: String, limit: Int): List<String> {
        val payload = JSONObject()
            .put("query", keyword)
            .put("max_results", limit.coerceIn(1, 20))
            .put("search_depth", "basic")
            .put("topic", "general")
            .put("country", "indonesia")
            .put("language", "id")
            .put("include_answer", false)
            .put("include_raw_content", false)

        val body = postJson(
            "https://api.tavily.com/search",
            payload.toString(),
            bearer = BuildConfig.TAVILY_API_KEY
        )
        val root = JSONObject(body)
        val items = root.optJSONArray("results") ?: JSONArray()

        return (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.optString("url")?.takeIf { it.startsWith("http") }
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

    /**
     * DuckDuckGo punya dua halaman HTML tanpa JavaScript: versi "html" dan
     * versi "lite". Kadang salah satunya membalas halaman tantangan (HTTP 202),
     * jadi keduanya dicoba sebelum menyerah.
     */
    private suspend fun searchDuckDuckGo(keyword: String, limit: Int): List<String> {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val endpoints = listOf(
            "https://html.duckduckgo.com/html/?q=$q" to "a.result__a",
            "https://lite.duckduckgo.com/lite/?q=$q" to "a.result-link"
        )

        for ((url, selector) in endpoints) {
            try {
                val html = get(url, referer = "https://duckduckgo.com/")
                val doc = Jsoup.parse(html)
                val urls = doc.select(selector)
                    .mapNotNull { decodeDuckDuckGoUrl(it.attr("href")) }
                    .distinct()
                    .take(limit)
                if (urls.isNotEmpty()) return urls
            } catch (_: Exception) {
                // Coba endpoint berikutnya.
            }
            delay(1500)
        }
        return emptyList()
    }

    /** Ambil URL asli dari tautan DuckDuckGo (parameter "uddg"). */
    private fun decodeDuckDuckGoUrl(href: String): String? {
        if (href.isBlank()) return null
        val normalized = when {
            href.startsWith("//") -> "https:$href"
            href.startsWith("/") -> "https://duckduckgo.com$href"
            else -> href
        }
        val decoded = Uri.parse(normalized).getQueryParameter("uddg") ?: normalized
        if (!decoded.startsWith("http")) return null
        if (decoded.contains("duckduckgo.com")) return null
        return decoded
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

    private fun postJson(url: String, json: String, bearer: String? = null): String {
        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val builder = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
            )
        if (bearer != null) builder.header("Authorization", "Bearer $bearer")

        client.newCall(builder.build()).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = bodyText.take(300).replace(Regex("\\s+"), " ")
                throw NetworkException("HTTP ${response.code} untuk $url. $detail")
            }
            return bodyText
        }
    }

    private fun get(url: String, referer: String? = null): String {
        val builder = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
            )
            .header("Accept-Language", "id-ID,id;q=0.9,en;q=0.8")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        if (referer != null) builder.header("Referer", referer)

        client.newCall(builder.build()).execute().use { response ->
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
