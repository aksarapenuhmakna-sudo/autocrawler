package com.data.autocrawler.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ResepDao {

    @Query("SELECT * FROM resep ORDER BY id DESC")
    fun observeAll(): Flow<List<Resep>>

    @Query("SELECT * FROM resep ORDER BY id DESC")
    suspend fun all(): List<Resep>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<Resep>)

    @Query("DELETE FROM resep")
    suspend fun clear()
}
