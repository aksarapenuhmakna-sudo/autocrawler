package com.data.autocrawler.data

import com.data.autocrawler.BuildConfig
import com.data.autocrawler.util.VersionUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isBlank() || repo.startsWith("ISI_")) return@withContext null

        val jsonBody = ApiClient.fetch(API_URL.format(repo))
        if (jsonBody.isBlank()) return@withContext null

        val root = JSONObject(jsonBody)

        val tag = root.optString("tag_name")
        if (!VersionUtil.isUpdateAvailable(tag, BuildConfig.VERSION_CODE)) return@withContext null

        val assets = root.optJSONArray("assets") ?: return@withContext null
        val apkUrl = findApkUrl(assets) ?: return@withContext null

        val remoteCode = VersionUtil.parseVersionCode(tag) ?: BuildConfig.VERSION_CODE

        UpdateInfo(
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
