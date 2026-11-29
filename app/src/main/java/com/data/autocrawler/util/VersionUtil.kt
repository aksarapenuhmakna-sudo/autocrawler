package com.data.autocrawler.util

object VersionUtil {

    /**
     * Mengekstrak versionCode dari tag versi (contoh: "v12" -> 12, "v2-beta" -> 2, "v1.0" -> 1).
     */
    fun parseVersionCode(tag: String): Int? {
        val clean = tag.trim().removePrefix("v").removePrefix("V")
        return clean.substringBefore("-").substringBefore(".").toIntOrNull()
    }

    /**
     * Membandingkan apakah remote versionCode lebih baru dibanding currentCode.
     */
    fun isUpdateAvailable(remoteTag: String, currentCode: Int): Boolean {
        val remoteCode = parseVersionCode(remoteTag) ?: return false
        return remoteCode > currentCode
    }
}
