package com.data.autocrawler.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {

    @Query("SELECT * FROM items ORDER BY id ASC")
    fun observeAll(): Flow<List<CrawledItem>>

    @Query("SELECT * FROM items ORDER BY id ASC")
    suspend fun all(): List<CrawledItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<CrawledItem>)

    @Query("DELETE FROM items WHERE keyword = :keyword")
    suspend fun deleteByKeyword(keyword: String)

    @Query("DELETE FROM items")
    suspend fun clear()
}
