package com.data.autocrawler.data

import com.data.autocrawler.util.cleanHtml
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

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

    /** Judul bagian pada artikel daftar (mis. "1. Toko Kopi Sian"). */
    private val LIST_HEADINGS = "h2, h3, h4"

    private val NOISE_HEADINGS = Regex(
        "^(take a deeper read|related|trending|rekomendasi|more from|curated|" +
                "baca juga|halaman|advertisement|hi,|ikuti|share|tags?|topik|komentar|" +
                "berita|ngopi yuk|daftar |tonton|dunia lagi|resep lainnya|artikel lainnya)",
        RegexOption.IGNORE_CASE
    )

    /** Singkatan yang lazim di alamat; titik setelahnya bukan akhir kalimat. */
    private val ADDRESS_ABBREVIATIONS = setOf(
        "jl", "no", "lt", "blok", "ruko", "rt", "rw", "kec", "kel", "gedung", "ged",
        "plat", "perum", "komp", "bar", "tim", "sel", "raya", "kav", "dusun", "ds"
    )

    /** Kata umum yang bukan penentu topik hasil (lokasi/admin). */
    private val LOCATION_WORDS = setOf(
        "surabaya", "jakarta", "bandung", "semarang", "malang", "medan", "makassar",
        "yogyakarta", "indonesia", "toko", "tempat", "usaha", "daftar", "terdekat",
        "sekitar", "murah", "bagus", "enak", "terbaik", "kota", "kabupaten", "dan",
        "yang", "untuk", "dengan", "dari", "paling", "rekomendasi"
    )

    /** Nama kota yang sering muncul di kata kunci dan alamat. */
    private val CITY_NAMES = listOf(
        "surabaya", "jakarta", "bandung", "semarang", "malang", "medan", "makassar",
        "yogyakarta", "solo", "surakarta", "denpasar", "balikpapan", "samarinda",
        "pontianak", "manado", "palembang", "pekanbaru", "padang", "lampung",
        "cirebon", "tasikmalaya", "purwokerto", "jember", "kediri", "madiun",
        "probolinggo", "pasuruan", "mojokerto", "batu", "sidoarjo", "gresik",
        "bekasi", "depok", "tangerang", "bogor", "sleman", "bantul", "kudus"
    )

    /** Pola tautan sosial; grup pertama adalah nama akun. */
    private val SOCIAL_LINK_PATTERNS = linkedMapOf(
        "instagram" to Regex("(?i)^https?://(?:www\\.)?instagram\\.com/([A-Za-z0-9._]{2,40})"),
        "facebook" to Regex("(?i)^https?://(?:www\\.|m\\.)?facebook\\.com/([A-Za-z0-9._-]{2,60})"),
        "tiktok" to Regex("(?i)^https?://(?:www\\.)?tiktok\\.com/@([A-Za-z0-9._]{2,40})")
    )

    /** Pola teks "IG : nama", "Facebook: nama", "TikTok @nama". */
    private val SOCIAL_TEXT_PATTERNS = linkedMapOf(
        "instagram" to Regex("(?i)\\b(?:IG|Instagram)\\s*[:@]\\s*@?([A-Za-z0-9._]{3,40})"),
        "facebook" to Regex("(?i)\\b(?:FB|Facebook)\\s*[:@]\\s*@?([A-Za-z0-9._-]{3,60})"),
        "tiktok" to Regex("(?i)\\bTikTok\\s*[:@]\\s*@?([A-Za-z0-9._]{3,40})")
    )

    /** Path sosial yang bukan nama akun. */
    private val SOCIAL_RESERVED = setOf(
        "p", "reel", "reels", "explore", "accounts", "stories", "tv", "about",
        "sharer", "share", "dialog", "plugins", "login", "help", "groups",
        "events", "watch", "photo", "permalink", "hashtag", "search",
        "video", "discover", "tag", "music", "live"
    )

    /** Kredit foto/documentation, bukan akun resmi toko. */
    private val CREDIT_CONTEXT = Regex("(?i)\\b(foto|dok\\.?|ilustrasi|sumber|credit)\\s*:")
    private val CREDIT_HANDLE = Regex(
        "(?i)(?:foto|dok\\.?|ilustrasi|sumber|credit)\\s*:\\s*" +
                "(?:instagram|ig|facebook|fb|tiktok)\\s*@?[A-Za-z0-9._-]+"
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

        // Artikel daftar ("5 Kedai Kopi Legendaris...") biasanya tidak punya
        // JSON-LD LocalBusiness, tetapi tiap toko ditulis sebagai sub-judul
        // dengan alamat/telepon di paragrafnya. Pecah jadi satu baris per toko.
        val fromListicle = extractListiclePlaces(doc, sourceUrl, keyword, profile)
        if (fromListicle.isNotEmpty()) return fromListicle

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
        socialsFromNode(node).forEach { (key, handle) -> fields.putIf(key, handle) }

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

    // ---------------------------------------------------------------- Listicle places

    /**
     * Artikel daftar seperti "5 Kedai Kopi Legendaris di Surabaya" menulis tiap
     * toko sebagai sub-judul, dengan alamat (dan kadang telepon) di paragraf
     * setelahnya. Ubah menjadi satu baris per toko.
     */
    private fun extractListiclePlaces(
        doc: Document,
        sourceUrl: String,
        keyword: String,
        profile: String
    ): List<CrawledItem> {
        val out = mutableListOf<CrawledItem>()
        val seen = mutableSetOf<String>()
        val topicTokens = keyword.lowercase()
            .split(Regex("\\s+"))
            .filter { it.length >= 4 && it !in LOCATION_WORDS }

        for (heading in doc.select(LIST_HEADINGS)) {
            val rawName = heading.text().replace(Regex("\\s+"), " ").trim()
            if (rawName.length !in 3..80) continue
            if (NOISE_HEADINGS.containsMatchIn(rawName)) continue

            val name = rawName
                .replace(Regex("^\\d{1,2}\\s*[.)]\\s*"), "")
                .trim()
                .cleanHtml()
            if (name.length < 3) continue

            val socials = linkedMapOf<String, String>()
            val block = collectBlockText(heading, socials)
            if (block.isBlank()) continue
            collectSocialsFromText(block, socials)

            // Untuk kata kunci bertopik (mis. "kopi"), jangan masukkan bagian
            // artikel yang jelas bukan topik tersebut (mis. daftar restoran lain).
            if (topicTokens.isNotEmpty()) {
                val haystack = (name + " " + block.take(300)).lowercase()
                if (topicTokens.none { haystack.contains(it) }) continue
            }

            val alamat = extractAddress(block)
            val telepon = extractPhone(block)
            if (alamat.isBlank() && telepon.isBlank()) continue

            // Kalau kata kunci menyebut kota, buang toko yang jelas berada di
            // kota lain (mis. hasil "Warkop Sarkam" beralamat di Jakarta).
            val requestedCity = CITY_NAMES.firstOrNull { keyword.contains(it, ignoreCase = true) }
            if (requestedCity != null && alamat.isNotBlank()) {
                val lowerAddress = alamat.lowercase()
                val otherCity = CITY_NAMES.firstOrNull {
                    it != requestedCity && lowerAddress.contains(it)
                }
                if (otherCity != null && !lowerAddress.contains(requestedCity)) continue
            }

            val key = name.lowercase() + "|" + alamat.lowercase()
            if (!seen.add(key)) continue

            val fields = JSONObject()
                .putIf("alamat", alamat)
                .putIf("telepon", telepon)
            socials.forEach { (key, handle) -> fields.putIf(key, handle) }

            out.add(
                CrawledItem(
                    profile = profile,
                    type = "LocalBusiness",
                    title = name,
                    summary = alamat,
                    content = block.take(1200),
                    url = sourceUrl,
                    keyword = keyword,
                    fieldsJson = fields.toString()
                )
            )
            if (out.size >= 30) break
        }
        return out
    }

    /** Ambil teks elemen setelah heading sampai heading berikutnya. */
    private fun collectBlockText(
        heading: Element,
        socials: MutableMap<String, String> = mutableMapOf()
    ): String {
        val sb = StringBuilder()
        var sibling = heading.nextElementSibling()
        while (sibling != null) {
            val tag = sibling.tagName().lowercase()
            if (tag == "h2" || tag == "h3" || tag == "h4") break
            sb.append(' ').append(sibling.text())
            collectSocialsFromElement(sibling, socials)
            if (sb.length > 3000) break
            sibling = sibling.nextElementSibling()
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Ambil akun sosial dari semua tautan di dalam sebuah elemen. */
    private fun collectSocialsFromElement(
        element: Element,
        socials: MutableMap<String, String>
    ) {
        if (element.tagName().equals("figure", ignoreCase = true) ||
            element.tagName().equals("figcaption", ignoreCase = true)
        ) {
            return
        }

        if (element.tagName().equals("a", ignoreCase = true)) {
            addSocialUrl(element.attr("abs:href").ifBlank { element.attr("href") }, socials)
        }
        element.select("a[href]").forEach { link ->
            // Tautan di dalam caption biasanya kredit fotografer, bukan akun toko.
            val inCaption = link.parents().any {
                it.tagName().equals("figure", ignoreCase = true) ||
                        it.tagName().equals("figcaption", ignoreCase = true)
            }
            if (inCaption) return@forEach

            val context = link.parent()?.text().orEmpty().take(60)
            if (CREDIT_CONTEXT.containsMatchIn(context)) return@forEach

            addSocialUrl(link.attr("abs:href").ifBlank { link.attr("href") }, socials)
        }
    }

    /** Ambil akun sosial dari teks seperti "IG : nama" atau "Facebook: nama". */
    private fun collectSocialsFromText(text: String, socials: MutableMap<String, String>) {
        // Buang "Foto: Instagram @fotografer" sebelum mencari akun toko.
        val cleaned = text.replace(CREDIT_HANDLE, " ")
        for ((key, pattern) in SOCIAL_TEXT_PATTERNS) {
            if (socials.containsKey(key)) continue
            val match = pattern.find(cleaned) ?: continue
            val handle = cleanSocialHandle(match.groupValues[1])
            if (handle.isNotBlank()) socials[key] = handle
        }
    }

    /** Cocokkan URL Instagram/Facebook/TikTok dan simpan nama akunnya. */
    private fun addSocialUrl(url: String, socials: MutableMap<String, String>) {
        if (url.isBlank()) return
        for ((key, pattern) in SOCIAL_LINK_PATTERNS) {
            if (socials.containsKey(key)) continue
            val match = pattern.find(url) ?: continue
            val handle = cleanSocialHandle(match.groupValues[1])
            if (handle.isNotBlank()) socials[key] = handle
        }
    }

    /** Normalisasi nama akun; buang path umum dan nilai yang bukan akun. */
    private fun cleanSocialHandle(raw: String): String {
        val handle = raw.trim()
            .trimStart('@')
            .trimEnd('.', ',', ')', ']', ';', ':', '/')
        if (handle.length < 3) return ""
        val lower = handle.lowercase()
        if (lower in SOCIAL_RESERVED) return ""
        if (lower.startsWith("http") || lower.contains("instagram") ||
            lower.contains("facebook") || lower.contains("tiktok")
        ) {
            return ""
        }
        if (!handle.matches(Regex("[A-Za-z0-9._-]+"))) return ""
        return handle
    }

    /** Ambil akun sosial dari properti JSON-LD "sameAs" / URL profil. */
    private fun socialsFromNode(node: JSONObject): Map<String, String> {
        val socials = linkedMapOf<String, String>()
        when (val sameAs = node.opt("sameAs")) {
            is JSONArray -> (0 until sameAs.length()).forEach {
                addSocialUrl(text(sameAs.opt(it)), socials)
            }
            is String -> addSocialUrl(sameAs, socials)
        }
        addSocialUrl(optText(node, "url"), socials)
        return socials
    }

    private fun extractAddress(block: String): String {
        val text = cutRelatedLinks(block)
        val patterns = listOf(
            Regex("(?i)(?:alamat|lokasi|address)\\s*[:\\-]\\s*(.{10,220})"),
            Regex("(?i)(?:^|\\s)((?:jl\\.?|jalan)\\s+.{5,200})")
        )
        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue
            val address = trimAddress(match.groupValues[1])
            if (address.length >= 10) return address
        }
        return ""
    }

    private fun extractPhone(block: String): String {
        Regex("(?:\\+62|62|0)[\\s-]?8[1-9][0-9\\s-]{6,13}")
            .find(block)?.let { return it.value.replace(Regex("[\\s-]+"), " ").trim() }
        Regex("\\(?0?31\\)?[\\s-]?[0-9]{3,4}[\\s-]?[0-9]{3,4}")
            .find(block)?.let { return it.value.trim() }
        return ""
    }

    /** Buang bagian "Baca juga: ..." agar alamat dari tautan terkait tidak ikut. */
    private fun cutRelatedLinks(text: String): String {
        val match = Regex("(?i)\\b(?:baca|simak|lihat)\\s+juga\\s*:?").find(text)
            ?: return text
        return text.substring(0, match.range.first)
    }

    private fun trimAddress(raw: String): String {
        var text = raw.replace(Regex("\\s+"), " ").trim()

        // Potong sebelum info yang bukan bagian alamat.
        val stop = Regex(
            "(?i)(?:\\s|^)(buka|jam|harga|telepon|telp|wa|whatsapp|instagram|" +
                    "website|phone|tel|rp|menu|minuman|makanan|fasilitas|jika|" +
                    "beralamatkan|terletak|tempat|ini|yang|sudah|merupakan|" +
                    "menawarkan|punya|berdiri|jangan|biar|dari)\\b"
        ).find(text, startIndex = 8)
        if (stop != null) text = text.substring(0, stop.range.first)

        // Potong di akhir kalimat, kecuali titik pada singkatan (Jl., No., dst).
        val boundary = Regex("\\.(?=\\s*[A-Z])")
        var from = 0
        while (true) {
            val match = boundary.find(text, from) ?: break
            val before = text.substring(0, match.range.first).trim()
            val lastWord = before.substringAfterLast(' ').trim()
                .lowercase()
                .trimEnd('.', ',')
            if (lastWord !in ADDRESS_ABBREVIATIONS) {
                text = before
                break
            }
            from = match.range.last + 1
        }

        // Buang potongan alamat yang berhenti di tengah jalan, mis. "... , Jln"
        // atau "... , Jl. Mayjend". Lebih baik alamat lebih singkat daripada
        // menggantung tanpa nama jalan.
        val dangling = listOf(
            Regex(
                "(?i)(?:^|,)\\s*(?:jl\\.?|jln\\.?|jalan|gang|gg\\.?|nomor|no\\.?|" +
                        "kav\\.?|blok|rt|rw|kel\\.?|kec\\.?)\\s*$"
            ),
            Regex(
                "(?i),\\s*(?:jl\\.?|jln\\.?|jalan|gang|gg\\.?)\\s+" +
                        "[A-Za-z]{1,20}(?:\\s+[A-Za-z]{1,20})?\\s*$"
            )
        )
        var changed = true
        while (changed) {
            changed = false
            for (pattern in dangling) {
                val match = pattern.find(text) ?: continue
                text = text.substring(0, match.range.first)
                    .trim()
                    .trimEnd(',', ';', ':', '-')
                    .trim()
                changed = true
            }
        }

        // Fragmen singkat di ujung (mis. "... Nomor 81, DR") biasanya sisa
        // singkatan yang terpotong, bukan bagian alamat yang utuh.
        text = text.replace(Regex("(?i),\\s*[A-Z]{1,3}\\s*$"), "")
            .trim()
            .trimEnd(',', ';', ':', '-', '.')
            .trim()

        return text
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
