package com.data.autocrawler.data

import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.Font
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.json.JSONObject
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExcelExporter {

    private const val MAX_CELL = 32_000
    private const val MAX_EXTRA_COLUMNS = 15

    fun write(items: List<CrawledItem>, out: OutputStream, profile: String = Profiles.AUTO) {
        XSSFWorkbook().use { wb ->
            val boldFont: Font = wb.createFont().apply { bold = true }
            val headerStyle: CellStyle = wb.createCellStyle().apply { setFont(boldFont) }
            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

            val objects = items.associateWith { item ->
                runCatching { JSONObject(item.fieldsJson) }.getOrNull() ?: JSONObject()
            }

            // Kumpulkan field dinamis dari semua item, lalu batasi agar Excel tetap enak dibaca.
            val labels = linkedMapOf<String, String>()
            objects.values.forEach { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    labels.putIfAbsent(key, labelOf(key))
                }
            }
            val extras = labels.keys.take(MAX_EXTRA_COLUMNS).toList()

            val baseHeaders = listOf(
                "No", "Tipe", "Judul", "Ringkasan", "Konten",
                "Sumber", "Keyword", "Tanggal diambil"
            )
            val headers = baseHeaders + extras.map { labels[it]!! } + "Detail JSON"

            // Sheet 1: satu baris per hasil crawl.
            val sheet = wb.createSheet("Data")
            fillHeader(sheet.createRow(0), headers, headerStyle)

            items.forEachIndexed { idx, item ->
                val row = sheet.createRow(idx + 1)
                val obj = objects[item] ?: JSONObject()

                row.createCell(0).setCellValue((idx + 1).toDouble())
                setCell(row, 1, item.type)
                setCell(row, 2, item.title)
                setCell(row, 3, item.summary)
                setCell(row, 4, item.content)
                setCell(row, 5, item.url)
                setCell(row, 6, item.keyword)
                setCell(row, 7, dateFormat.format(Date(item.createdAt)))

                extras.forEachIndexed { i, key ->
                    setCell(row, baseHeaders.size + i, obj.optString(key))
                }
                setCell(row, headers.size - 1, item.fieldsJson)
            }

            // Sheet 2: satu baris per field. Berguna kalau field tiap item berbeda-beda.
            val detail = wb.createSheet("Detail")
            val detailHeaders = listOf("Judul", "Tipe", "Field", "Value")
            fillHeader(detail.createRow(0), detailHeaders, headerStyle)

            var detailRow = 1
            items.forEach { item ->
                val obj = objects[item] ?: JSONObject()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val row = detail.createRow(detailRow++)
                    setCell(row, 0, item.title)
                    setCell(row, 1, item.type)
                    setCell(row, 2, labelOf(key))
                    setCell(row, 3, obj.optString(key))
                }
            }

            // Sheet khusus resep: satu baris per bahan, seperti versi sebelumnya.
            if (profile == Profiles.RESEP) {
                val sheetBahan = wb.createSheet("Bahan")
                val bahanHeaders = listOf("Judul", "Bahan", "Sumber")
                fillHeader(sheetBahan.createRow(0), bahanHeaders, headerStyle)

                var rowIndex = 1
                items.forEach { item ->
                    val bahan = objects[item]?.optString("bahan").orEmpty()
                    bahan.split(";")
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .forEach { value ->
                            val row = sheetBahan.createRow(rowIndex++)
                            setCell(row, 0, item.title)
                            setCell(row, 1, value)
                            setCell(row, 2, item.url)
                        }
                }
                setWidths(sheetBahan, bahanHeaders)
                sheetBahan.createFreezePane(0, 1)
            }

            // Jangan pakai autoSizeColumn(): POI membutuhkan java.awt yang tidak ada di Android.
            setWidths(sheet, headers)
            setWidths(detail, detailHeaders)
            sheet.createFreezePane(0, 1)
            detail.createFreezePane(0, 1)

            wb.write(out)
        }
    }

    private fun fillHeader(row: Row, headers: List<String>, style: CellStyle) {
        headers.forEachIndexed { i, title ->
            row.createCell(i).apply {
                setCellValue(title)
                cellStyle = style
            }
        }
    }

    private fun setCell(row: Row, column: Int, value: String) {
        row.createCell(column).setCellValue(value.take(MAX_CELL))
    }

    /** Lebar kolom statis: aman di Android, tidak memakai java.awt. */
    private fun setWidths(sheet: Sheet, headers: List<String>) {
        headers.forEachIndexed { i, header ->
            val chars = header.length.coerceIn(12, 60)
            sheet.setColumnWidth(i, chars * 256)
        }
    }

    private fun labelOf(key: String): String = when (key) {
        "bahan" -> "Bahan"
        "langkah" -> "Langkah"
        "waktu" -> "Waktu"
        "porsi" -> "Porsi"
        "kategori" -> "Kategori"
        "alamat" -> "Alamat"
        "telepon" -> "Telepon"
        "jam_buka" -> "Jam buka"
        "rating" -> "Rating"
        "ulasan" -> "Ulasan"
        "harga" -> "Harga"
        "koordinat" -> "Koordinat"
        "instagram" -> "Instagram"
        "facebook" -> "Facebook"
        "tiktok" -> "TikTok"
        "penulis" -> "Penulis"
        "tanggal" -> "Tanggal"
        "merek" -> "Merek"
        "sku" -> "SKU"
        "kondisi" -> "Kondisi"
        else -> key.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}
