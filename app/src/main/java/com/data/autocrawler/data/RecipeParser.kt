package com.data.autocrawler.data

import org.jsoup.Jsoup
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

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
            judul = title,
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
                    arr.optString(idx).takeIf { it.isNotBlank() }
                }
            }.orEmpty()

            val steps = when (val instructions = node.opt("recipeInstructions")) {
                is JSONArray -> (0 until instructions.length()).mapNotNull { idx ->
                    val obj = instructions.optJSONObject(idx)
                    when {
                        obj != null -> obj.optString("text").takeIf { it.isNotBlank() }
                        else -> instructions.optString(idx).takeIf { it.isNotBlank() }
                    }
                }
                is String -> listOf(instructions).filter { it.isNotBlank() }
                else -> emptyList()
            }

            result = Resep(
                judul = node.optString("name"),
                kategori = node.optString("recipeCategory"),
                bahan = ingredients.joinToString("; "),
                langkah = steps.joinToString(" | "),
                waktu = node.optString("totalTime"),
                porsi = node.optString("recipeYield"),
                sumber = node.optString("url").ifBlank { node.optString("@id") }
            )
        }
        result
    } catch (_: JSONException) {
        null
    }
}
