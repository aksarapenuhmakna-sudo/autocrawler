package com.data.autocrawler.data

import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.Font
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExcelExporter {

    fun write(items: List<Resep>, out: OutputStream) {
        XSSFWorkbook().use { wb ->
            val boldFont: Font = wb.createFont().apply { isBold = true }
            val headerStyle: CellStyle = wb.createCellStyle().apply { setFont(boldFont) }
            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

            // Sheet 1: satu baris per resep
            val sheet = wb.createSheet("Resep")
            val headers = listOf(
                "No", "Judul", "Subject", "Bahan", "Langkah",
                "Waktu", "Porsi", "Sumber", "Keyword", "Tanggal diambil"
            )
            fillHeader(sheet.createRow(0), headers, headerStyle)

            items.forEachIndexed { idx, r ->
                val row = sheet.createRow(idx + 1)
                row.createCell(0).setCellValue((idx + 1).toDouble())
                row.createCell(1).setCellValue(r.judul)
                row.createCell(2).setCellValue(r.kategori)
                row.createCell(3).setCellValue(r.bahan)
                row.createCell(4).setCellValue(r.langkah)
                row.createCell(5).setCellValue(r.waktu)
                row.createCell(6).setCellValue(r.porsi)
                row.createCell(7).setCellValue(r.sumber)
                row.createCell(8).setCellValue(r.keyword)
                row.createCell(9).setCellValue(dateFormat.format(Date(r.createdAt)))
            }

            // Sheet 2: satu baris per bahan (lebih mudah difilter di Excel)
            val sheetBahan = wb.createSheet("Bahan")
            val bahanHeaders = listOf("Judul", "Bahan", "Sumber")
            fillHeader(sheetBahan.createRow(0), bahanHeaders, headerStyle)

            var rowIndex = 1
            items.forEach { r ->
                r.bahan.split(";")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { bahan ->
                        val row = sheetBahan.createRow(rowIndex++)
                        row.createCell(0).setCellValue(r.judul)
                        row.createCell(1).setCellValue(bahan)
                        row.createCell(2).setCellValue(r.sumber)
                    }
            }

            headers.indices.forEach { sheet.autoSizeColumn(it) }
            bahanHeaders.indices.forEach { sheetBahan.autoSizeColumn(it) }
            sheet.createFreezePane(0, 1)
            sheetBahan.createFreezePane(0, 1)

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
}
