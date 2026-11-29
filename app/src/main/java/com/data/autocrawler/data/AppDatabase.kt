package com.data.autocrawler.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [CrawledItem::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {

    abstract fun itemDao(): ItemDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "autocrawler.db"
            )
                // Struktur tabel berubah dari "resep" ke "items". Data lama hanya uji coba.
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }
    }
}
