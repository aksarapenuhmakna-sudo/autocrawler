package com.data.autocrawler.data

import com.data.autocrawler.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mengecek rilis terbaru lewat GitHub Releases API.
 *
 * Penamaan tag yang disarankan: v2, v3, … (angka setelah 'v' = versionCode).
 * Asset .apk dari release akan dipakai sebagai sumber unduhan.
 */
object UpdateChecker {

    private const val API_URL = "https://api.github.com/repos/%s/releases/latest"

    fun check(): UpdateInfo? {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isBlank() || repo.startsWith("ISI_")) return null

        val root = JSONObject(ApiClient.fetch(API_URL.format(repo)))

        val tag = root.optString("tag_name")
        val remoteCode = tag.removePrefix("v").substringBefore("-").toIntOrNull()
            ?: return null
        if (remoteCode <= BuildConfig.VERSION_CODE) return null

        val assets = root.optJSONArray("assets") ?: return null
        val apkUrl = findApkUrl(assets) ?: return null

        return UpdateInfo(
            versionCode = remoteCode,
            versionLabel = tag.ifBlank { "v$remoteCode" },
            apkUrl = apkUrl,
            notes = root.optString("body")
        )
    }

    private fun findApkUrl(assets: JSONArray): String? {
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                return asset.optString("browser_download_url").takeIf { it.startsWith("http") }
            }
        }
        return null
    }

    data class UpdateInfo(
        val versionCode: Int,
        val versionLabel: String,
        val apkUrl: String,
        val notes: String
    )
}
