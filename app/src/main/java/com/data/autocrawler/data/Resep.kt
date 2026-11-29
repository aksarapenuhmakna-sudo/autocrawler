package com.data.autocrawler.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "resep")
data class Resep(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val judul: String,
    val kategori: String,
    val bahan: String,
    val langkah: String,
    val waktu: String,
    val porsi: String,
    val sumber: String,
    val keyword: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
