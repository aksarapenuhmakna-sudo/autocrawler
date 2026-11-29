package com.data.autocrawler.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Hasil crawl generik: bisa resep, tempat usaha, artikel, produk, atau halaman umum. */
@Entity(tableName = "items")
data class CrawledItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profile: String,
    val type: String,
    val title: String,
    val summary: String,
    val content: String,
    val url: String,
    val keyword: String,
    val fieldsJson: String,
    val createdAt: Long = System.currentTimeMillis()
)
