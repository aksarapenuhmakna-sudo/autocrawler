package com.data.autocrawler.data

import com.data.autocrawler.util.cleanHtml
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

object Profiles {
    const val AUTO = "Otomatis"
    const val RESEP = "Resep"
    const val TEMPAT = "Tempat Usaha"
    const val ARTIKEL = "Artikel"
    const val PRODUK = "Produk"
    const val UMUM = "Umum"
}

/**
 * Parser generik untuk halaman web.
 *
 * Mendukung:
 * - JSON-LD schema.org apa saja (Recipe, LocalBusiness/CafeOrCoffeeShop, Article, Product, ...)
 * - ItemList → satu baris per entri (misalnya artikel "10 coffee shop di Surabaya")
 * - Fallback meta tag + heuristik alamat/telepon untuk halaman tanpa JSON-LD
 */
object DataParser {

    private val PLACE_TYPES = arrayOf(
        "LocalBusiness", "CafeOrCoffeeShop", "CoffeeShop", "Restaurant",
        "FoodEstablishment", "BarOrPub", "Store", "Place"
    )
    private val RECIPE_TYPES = arrayOf("Recipe")
    private val ARTICLE_TYPES = arrayOf("Article", "NewsArticle", "BlogPosting")
    private val PRODUCT_TYPES = arrayOf("Product")

    /** Tipe yang jelas bukan tempat usaha; dipakai untuk menyaring ItemList. */
    private val NON_PLACE_TYPES = arrayOf(
        "Article", "NewsArticle", "BlogPosting", "Product", "Recipe", "WebPage"
    )

    /** Parse satu halaman menjadi 0..n baris. ItemList bisa menghasilkan banyak baris. */
    fun parse(
        html: String,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): List<CrawledItem> {
        val doc = Jsoup.parse(html)
        val nodes = readNodes(doc)
        val fallback = fallbackMeta(doc, sourceUrl, keyword)

        return when (profile) {
            Profiles.TEMPAT -> parsePlace(nodes, fallback, doc, sourceUrl, keyword, profile)
            Profiles.RESEP -> listOf(
                nodes.firstOrNull { hasType(it, *RECIPE_TYPES) }
                    ?.let { toRecipe(it, sourceUrl, keyword, profile) }
                    ?: fallback.copy(profile = profile)
            )
            Profiles.ARTIKEL -> listOf(
                nodes.firstOrNull { hasType(it, *ARTICLE_TYPES) }
                    ?.let { toArticle(it, sourceUrl, keyword, profile) }
                    ?: fallback.copy(profile = profile)
            )
            Profiles.PRODUK -> listOf(
                nodes.firstOrNull { hasType(it, *PRODUCT_TYPES) }
                    ?.let { toProduct(it, sourceUrl, keyword, profile) }
                    ?: fallback.copy(profile = profile)
            )
            Profiles.UMUM -> listOf(
                nodes.firstOrNull()
                    ?.let { toGeneric(it, typeOf(it), sourceUrl, keyword, profile) }
                    ?: fallback.copy(profile = profile)
            )
            else -> parseAuto(nodes, fallback, sourceUrl, keyword)
        }
    }

    private fun parseAuto(
        nodes: List<JSONObject>,
        fallback: CrawledItem,
        sourceUrl: String,
        keyword: String
    ): List<CrawledItem> {
        val place = nodes.firstOrNull { hasType(it, *PLACE_TYPES) }
        if (place != null) return listOf(toPlace(place, sourceUrl, keyword, Profiles.AUTO)!!)

        nodes.firstOrNull { hasType(it, "ItemList") }?.let { listNode ->
            val fromList = extractItemList(listNode, sourceUrl, keyword, Profiles.AUTO)
            if (fromList.isNotEmpty()) return fromList
        }

        nodes.firstOrNull { hasType(it, *RECIPE_TYPES) }?.let {
            return listOf(toRecipe(it, sourceUrl, keyword, Profiles.AUTO))
        }
        nodes.firstOrNull { hasType(it, *PRODUCT_TYPES) }?.let {
            return listOf(toProduct(it, sourceUrl, keyword, Profiles.AUTO))
        }
        nodes.firstOrNull { hasType(it, *ARTICLE_TYPES) }?.let {
            return listOf(toArticle(it, sourceUrl, keyword, Profiles.AUTO))
        }
        nodes.firstOrNull()?.let {
            return listOf(toGeneric(it, typeOf(it), sourceUrl, keyword, Profiles.AUTO))
        }
        return listOf(fallback)
    }

    private fun parsePlace(
        nodes: List<JSONObject>,
        fallback: CrawledItem,
        doc: Document,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): List<CrawledItem> {
        nodes.firstOrNull { hasType(it, "ItemList") }?.let { listNode ->
            val fromList = extractItemList(listNode, sourceUrl, keyword, profile)
            if (fromList.isNotEmpty()) return fromList
        }

        val places = nodes.filter { hasType(it, *PLACE_TYPES) }
            .mapNotNull { toPlace(it, sourceUrl, keyword, profile) }
        if (places.isNotEmpty()) return places.distinctBy { it.title to it.url }

        return listOfNotNull(heuristicPlace(fallback, doc, profile))
    }

    // ---------------------------------------------------------------- JSON-LD

    private fun readNodes(doc: Document): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        doc.select("script[type=application/ld+json]").forEach { script ->
            val raw = cleanJson(script.data())
            if (raw.isEmpty()) return@forEach
            val value = try {
                if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw)
            } catch (_: JSONException) {
                return@forEach
            }
            flatten(value, out)
        }
        return out
    }

    private fun cleanJson(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("<!--")) s = s.removePrefix("<!--").removeSuffix("-->").trim()
        if (s.startsWith("//<![CDATA[")) {
            s = s.removePrefix("//<![CDATA[").removeSuffix("//]]>").trim()
        }
        return s
    }

    private fun flatten(value: Any?, out: MutableList<JSONObject>) {
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) flatten(value.opt(i), out)
            is JSONObject -> {
                if (value.has("@graph")) flatten(value.opt("@graph"), out) else out.add(value)
            }
        }
    }

    private fun typeOf(node: JSONObject): String = when (val raw = node.opt("@type")) {
        is String -> raw.cleanHtml()
        is JSONArray -> (0 until raw.length()).joinToString(" ") { text(raw.opt(it)) }
        else -> ""
    }

    private fun hasType(node: JSONObject, vararg names: String): Boolean {
        val type = typeOf(node)
        return names.any { type.contains(it, ignoreCase = true) }
    }

    private fun extractItemList(
        listNode: JSONObject,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): List<CrawledItem> {
        val elements = listNode.optJSONArray("itemListElement") ?: return emptyList()
        val result = mutableListOf<CrawledItem>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val item = when {
                el.has("item") -> el.opt("item")
                hasType(el, *PLACE_TYPES) -> el
                else -> null
            }
            if (item is JSONObject) {
                // ItemList sering berisi artikel, bukan tempat. Lewati tipe non-tempat
                // supaya tidak muncul baris "LocalBusiness" palsu.
                if (hasType(item, *NON_PLACE_TYPES) && !hasType(item, *PLACE_TYPES)) continue
                toPlace(item, sourceUrl, keyword, profile)?.let { result.add(it) }
            }
        }
        return result.distinctBy { it.title to it.url }
    }

    // ---------------------------------------------------------------- Mapping

    private fun toPlace(
        node: JSONObject,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): CrawledItem? {
        val name = optText(node, "name").ifBlank { optText(node, "headline") }
        if (name.isBlank()) return null

        val alamat = addressText(node)
        val telepon = optText(node, "telephone")
        val jam = optText(node, "openingHours")
        val rating = nestedText(node, "aggregateRating.ratingValue")
        val ulasan = nestedText(node, "aggregateRating.reviewCount")
        val harga = priceText(node)
        val koordinat = geoText(node)
        val deskripsi = optText(node, "description")
        val url = optText(node, "url")
            .ifBlank { optText(node, "@id") }
            .ifBlank { sourceUrl }

        val fields = JSONObject()
            .putIf("alamat", alamat)
            .putIf("telepon", telepon)
            .putIf("jam_buka", jam)
            .putIf("rating", rating)
            .putIf("ulasan", ulasan)
            .putIf("harga", harga)
            .putIf("koordinat", koordinat)

        return CrawledItem(
            profile = profile,
            type = typeOf(node).ifBlank { "LocalBusiness" },
            title = name,
            summary = deskripsi,
            content = deskripsi.ifBlank { alamat },
            url = url,
            keyword = keyword,
            fieldsJson = fields.toString()
        )
    }

    private fun toRecipe(
        node: JSONObject,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): CrawledItem {
        val judul = optText(node, "name")
        val kategori = optText(node, "recipeCategory")
        val bahan = node.optJSONArray("recipeIngredient")?.let { arr ->
            (0 until arr.length()).mapNotNull { idx ->
                text(arr.opt(idx)).takeIf { it.isNotBlank() }
            }
        }.orEmpty()
        val langkah = parseInstructions(node.opt("recipeInstructions"))
        val waktu = optText(node, "totalTime")
        val porsi = optText(node, "recipeYield")
        val deskripsi = optText(node, "description")
        val url = optText(node, "url")
            .ifBlank { optText(node, "@id") }
            .ifBlank { sourceUrl }

        val fields = JSONObject()
            .putIf("kategori", kategori)
            .putIf("bahan", bahan.joinToString("; "))
            .putIf("langkah", langkah.joinToString(" | "))
            .putIf("waktu", waktu)
            .putIf("porsi", porsi)

        return CrawledItem(
            profile = profile,
            type = "Recipe",
            title = judul,
            summary = deskripsi,
            content = langkah.joinToString("\n"),
            url = url,
            keyword = keyword,
            fieldsJson = fields.toString()
        )
    }

    private fun toArticle(
        node: JSONObject,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): CrawledItem {
        val judul = optText(node, "headline").ifBlank { optText(node, "name") }
        val deskripsi = optText(node, "description")
        val isi = optText(node, "articleBody").ifBlank { optText(node, "text") }
        val penulis = authorText(node)
        val tanggal = optText(node, "datePublished").ifBlank { optText(node, "dateModified") }
        val url = optText(node, "url")
            .ifBlank { optText(node, "@id") }
            .ifBlank { sourceUrl }

        val fields = JSONObject()
            .putIf("penulis", penulis)
            .putIf("tanggal", tanggal)

        return CrawledItem(
            profile = profile,
            type = typeOf(node).ifBlank { "Article" },
            title = judul,
            summary = deskripsi,
            content = isi.ifBlank { deskripsi },
            url = url,
            keyword = keyword,
            fieldsJson = fields.toString()
        )
    }

    private fun toProduct(
        node: JSONObject,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): CrawledItem {
        val nama = optText(node, "name")
        val deskripsi = optText(node, "description")
        val merek = when (val brand = node.opt("brand")) {
            is JSONObject -> optText(brand, "name")
            else -> text(brand)
        }
        val harga = priceText(node)
        val sku = optText(node, "sku")
        val kondisi = optText(node, "itemCondition")
        val url = optText(node, "url")
            .ifBlank { optText(node, "@id") }
            .ifBlank { sourceUrl }

        val fields = JSONObject()
            .putIf("merek", merek)
            .putIf("harga", harga)
            .putIf("sku", sku)
            .putIf("kondisi", kondisi)

        return CrawledItem(
            profile = profile,
            type = "Product",
            title = nama,
            summary = deskripsi,
            content = deskripsi,
            url = url,
            keyword = keyword,
            fieldsJson = fields.toString()
        )
    }

    private fun toGeneric(
        node: JSONObject,
        type: String,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): CrawledItem {
        val judul = optText(node, "name").ifBlank { optText(node, "headline") }
        val deskripsi = optText(node, "description")
        val url = optText(node, "url")
            .ifBlank { optText(node, "@id") }
            .ifBlank { sourceUrl }

        val fields = JSONObject()
        val skip = setOf("@context", "@type", "@id", "name", "headline", "description", "url")
        val keys = node.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in skip) continue
            val value = node.opt(key)
            if (value is String || value is Number || value is Boolean) {
                fields.putIf(key, text(value))
            }
        }

        return CrawledItem(
            profile = profile,
            type = type.ifBlank { "WebPage" },
            title = judul,
            summary = deskripsi,
            content = deskripsi,
            url = url,
            keyword = keyword,
            fieldsJson = fields.toString()
        )
    }

    // ---------------------------------------------------------------- Fallback

    private fun fallbackMeta(doc: Document, sourceUrl: String, keyword: String): CrawledItem {
        val judul = doc.selectFirst("meta[property=\"og:title\"]")?.attr("content")
            ?: doc.selectFirst("meta[name=\"twitter:title\"]")?.attr("content")
            ?: doc.title()
        val deskripsi = doc.selectFirst("meta[name=\"description\"]")?.attr("content")
            ?: doc.selectFirst("meta[property=\"og:description\"]")?.attr("content").orEmpty()
        val isi = doc.select("p")
            .map { it.text().trim() }
            .filter { it.length > 20 }
            .take(5)
            .joinToString(" ")

        return CrawledItem(
            profile = Profiles.AUTO,
            type = "WebPage",
            title = judul.cleanHtml(),
            summary = deskripsi.cleanHtml(),
            content = isi.cleanHtml(),
            url = sourceUrl,
            keyword = keyword,
            fieldsJson = "{}"
        )
    }

    private fun heuristicPlace(
        fallback: CrawledItem,
        doc: Document,
        profile: String
    ): CrawledItem? {
        val fullText = doc.body().text()
        val telepon = Regex("""(?:\+?62|0)[0-9\s\-()]{8,18}""")
            .find(fullText)?.value?.trim().orEmpty()
        val alamat = doc.select("p, div, span")
            .map { it.text().trim() }
            .firstOrNull {
                it.length in 10..200 && Regex("""(?i)\b(jl\.?|jalan)\b""").containsMatchIn(it)
            }.orEmpty()

        // Tanpa alamat maupun telepon, halaman ini bukan data tempat usaha.
        // Dulu hasilnya tetap dipaksa menjadi LocalBusiness sehingga muncul
        // baris sampah (mis. halaman bantuan YouTube).
        if (alamat.isBlank() && telepon.isBlank()) return null

        val base = runCatching { JSONObject(fallback.fieldsJson) }.getOrDefault(JSONObject())
        val fields = base
            .putIf("alamat", alamat)
            .putIf("telepon", telepon)

        return fallback.copy(
            profile = profile,
            type = "LocalBusiness",
            fieldsJson = fields.toString()
        )
    }

    // ---------------------------------------------------------------- Helpers

    private fun addressText(node: JSONObject): String = when (val address = node.opt("address")) {
        is String -> text(address)
        is JSONObject -> listOf(
            "streetAddress", "addressLocality", "addressRegion", "postalCode", "addressCountry"
        ).map { optText(address, it) }.filter { it.isNotBlank() }.joinToString(", ")
        is JSONArray -> (0 until address.length())
            .map { text(address.opt(it)) }
            .filter { it.isNotBlank() }
            .joinToString("; ")
        else -> ""
    }

    private fun priceText(node: JSONObject): String = offerText(node.opt("offers"))

    private fun offerText(value: Any?): String = when (value) {
        is JSONObject -> listOf(
            optText(value, "price"),
            optText(value, "priceCurrency"),
            optText(value, "availability")
        ).filter { it.isNotBlank() }.joinToString(" ")
        is JSONArray -> (0 until value.length())
            .map { offerText(value.opt(it)) }
            .filter { it.isNotBlank() }
            .joinToString("; ")
        else -> text(value)
    }

    private fun geoText(node: JSONObject): String {
        val geo = node.optJSONObject("geo") ?: return ""
        return listOf(optText(geo, "latitude"), optText(geo, "longitude"))
            .filter { it.isNotBlank() }
            .joinToString(", ")
    }

    private fun authorText(node: JSONObject): String = when (val author = node.opt("author")) {
        is JSONObject -> optText(author, "name").ifBlank { text(author) }
        is JSONArray -> (0 until author.length())
            .map { i ->
                val value = author.opt(i)
                if (value is JSONObject) optText(value, "name") else text(value)
            }
            .filter { it.isNotBlank() }
            .joinToString(", ")
        else -> text(author)
    }

    private fun parseInstructions(instructions: Any?): List<String> = when (instructions) {
        is JSONArray -> (0 until instructions.length()).flatMap { idx ->
            when (val item = instructions.opt(idx)) {
                is JSONObject -> {
                    val t = optText(item, "text")
                    if (t.isNotBlank()) listOf(t) else parseInstructions(item.opt("itemListElement"))
                }
                else -> text(item).takeIf { it.isNotBlank() }?.let { listOf(it) }.orEmpty()
            }
        }
        is String -> listOf(instructions.cleanHtml()).filter { it.isNotBlank() }
        else -> emptyList()
    }

    private fun optText(node: JSONObject, key: String): String = text(node.opt(key))

    private fun nestedText(node: JSONObject, path: String): String {
        var current: Any? = node
        for (part in path.split('.')) {
            val obj = current as? JSONObject ?: return ""
            current = obj.opt(part)
        }
        return text(current)
    }

    private fun text(value: Any?): String = when (value) {
        null -> ""
        JSONObject.NULL -> ""
        is String -> value.cleanHtml()
        is Number, is Boolean -> value.toString()
        is JSONArray -> (0 until value.length()).joinToString(", ") { text(value.opt(it)) }
        else -> value.toString().cleanHtml()
    }

    private fun JSONObject.putIf(key: String, value: String): JSONObject = apply {
        if (value.isNotBlank()) put(key, value)
    }
}
