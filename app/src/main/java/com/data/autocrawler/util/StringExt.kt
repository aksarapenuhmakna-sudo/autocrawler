package com.data.autocrawler.util

import org.jsoup.Jsoup

/**
 * Utilitas untuk membersihkan entitas dan tag HTML dari string.
 */
fun String.cleanHtml(): String {
    if (isBlank()) return ""
    return Jsoup.parse(this).text().trim()
}
