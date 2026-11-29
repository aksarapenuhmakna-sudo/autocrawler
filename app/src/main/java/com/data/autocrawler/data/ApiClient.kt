package com.data.autocrawler.data

import android.net.Uri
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

    /**
     * Selama kredensial belum diisi, pakai fallback DuckDuckGo (prototyping).
     * Untuk produksi, isi SEARCH_API_KEY + SEARCH_ENGINE_ID di build.gradle.kts.
     */
    suspend fun search(keyword: String, limit: Int): List<String> = withContext(Dispatchers.IO) {
        val useGoogle = !BuildConfig.SEARCH_API_KEY.startsWith("ISI_") &&
                !BuildConfig.SEARCH_ENGINE_ID.startsWith("ISI_")
        if (useGoogle) searchGoogle(keyword, limit) else searchDuckDuckGo(keyword, limit)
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
        }.distinct()
    }

    private fun searchDuckDuckGo(keyword: String, limit: Int): List<String> {
        val q = URLEncoder.encode(keyword, "UTF-8")
        val html = get("https://html.duckduckgo.com/html/?q=$q")
        val doc = Jsoup.parse(html)

        return doc.select("a.result__a").mapNotNull { a ->
            val href = a.attr("href").let { if (it.startsWith("//")) "https:$it" else it }
            val decoded = Uri.parse(href).getQueryParameter("uddg") ?: href
            decoded.takeIf { it.startsWith("http") }
        }.distinct().take(limit)
    }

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
            .header("User-Agent", "AutoCrawler/1.0 (Android; +https://example.local)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw NetworkException("HTTP ${response.code} ${response.message} untuk $url")
            }
            return response.body?.string().orEmpty()
        }
    }
}

class NetworkException(message: String, cause: Throwable? = null) : Exception(message, cause)
