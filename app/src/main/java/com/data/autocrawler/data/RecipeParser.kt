package com.data.autocrawler.data

import com.data.autocrawler.util.cleanHtml
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup

object RecipeParser {

    /** Parse satu halaman menjadi Resep. JSON-LD lebih diutamakan. */
    fun parse(html: String, sourceUrl: String, keyword: String): Resep? {
        val doc = Jsoup.parse(html)

        doc.select("script[type=application/ld+json]").forEach { script ->
            val raw = script.data().trim()
            if (raw.isEmpty()) return@forEach
            extractRecipe(raw)?.let { resep ->
                return resep.copy(
                    sumber = resep.sumber.ifBlank { sourceUrl },
                    keyword = keyword
                )
            }
        }

        // Fallback sederhana kalau tidak ada JSON-LD Recipe.
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?: doc.title().takeIf { it.isNotBlank() }
            ?: return null

        return Resep(
            judul = title.cleanHtml(),
            kategori = "",
            bahan = "",
            langkah = "",
            waktu = "",
            porsi = "",
            sumber = sourceUrl,
            keyword = keyword
        )
    }

    private fun extractRecipe(json: String): Resep? = try {
        val root = JSONObject(json)
        val nodes = if (root.has("@graph")) root.getJSONArray("@graph")
        else JSONArray().put(root)

        var result: Resep? = null
        for (i in 0 until nodes.length()) {
            if (result != null) break
            val node = nodes.optJSONObject(i) ?: continue
            val type = when (val rawType = node.opt("@type")) {
                is JSONArray -> (0 until rawType.length()).joinToString(" ") {
                    rawType.optString(it)
                }
                is String -> rawType
                else -> ""
            }
            if (!type.contains("Recipe", ignoreCase = true)) continue

            val ingredients = node.optJSONArray("recipeIngredient")?.let { arr ->
                (0 until arr.length()).mapNotNull { idx ->
                    arr.optString(idx).takeIf { it.isNotBlank() }?.cleanHtml()
                }
            }.orEmpty()

            val steps = parseInstructions(node.opt("recipeInstructions"))

            result = Resep(
                judul = node.optString("name").cleanHtml(),
                kategori = node.optString("recipeCategory").cleanHtml(),
                bahan = ingredients.joinToString("; "),
                langkah = steps.joinToString(" | "),
                waktu = node.optString("totalTime").cleanHtml(),
                porsi = node.optString("recipeYield").cleanHtml(),
                sumber = node.optString("url").ifBlank { node.optString("@id") }
            )
        }
        result
    } catch (_: JSONException) {
        null
    }

    private fun parseInstructions(instructions: Any?): List<String> = when (instructions) {
        is JSONArray -> (0 until instructions.length()).flatMap { idx ->
            val item = instructions.opt(idx)
            when (item) {
                is JSONObject -> {
                    val text = item.optString("text").takeIf { it.isNotBlank() }
                    if (text != null) listOf(text.cleanHtml())
                    else parseInstructions(item.opt("itemListElement"))
                }
                is String -> if (item.isNotBlank()) listOf(item.cleanHtml()) else emptyList()
                else -> emptyList()
            }
        }
        is String -> if (instructions.isNotBlank()) listOf(instructions.cleanHtml()) else emptyList()
        else -> emptyList()
    }
}
