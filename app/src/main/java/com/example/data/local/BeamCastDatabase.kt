package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val url: String,
    val subtitleUrl: String? = null,
    val category: String = "Web",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "cast_history")
data class CastHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val streamUrl: String,
    val deviceName: String,
    val protocol: String,
    val castAtMs: Long = System.currentTimeMillis()
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAtMs DESC")
    fun getAllBookmarks(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmarkById(id: Int)
}

@Dao
interface CastHistoryDao {
    @Query("SELECT * FROM cast_history ORDER BY castAtMs DESC LIMIT 30")
    fun getRecentHistory(): Flow<List<CastHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: CastHistoryEntity)

    @Query("DELETE FROM cast_history")
    suspend fun clearHistory()
}

@Database(
    entities = [BookmarkEntity::class, CastHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class BeamCastDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun castHistoryDao(): CastHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: BeamCastDatabase? = null

        fun getInstance(context: Context): BeamCastDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    BeamCastDatabase::class.java,
                    "beamcast_local.db"
                )
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            CoroutineScope(Dispatchers.IO).launch {
                                INSTANCE?.bookmarkDao()?.let { dao ->
                                    seedDefaultBookmarks(dao)
                                }
                            }
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }

        private suspend fun seedDefaultBookmarks(dao: BookmarkDao) {
            val defaults = listOf(
                BookmarkEntity(
                    title = "Mux Big Buck Bunny (HLS ABR)",
                    url = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
                    category = "HLS",
                    createdAtMs = 1700000004000L
                ),
                BookmarkEntity(
                    title = "Sintel Multi-Audio & Subtitles (HLS)",
                    url = "https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8",
                    category = "HLS",
                    createdAtMs = 1700000003000L
                ),
                BookmarkEntity(
                    title = "Tears of Steel (MPEG-DASH)",
                    url = "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd",
                    category = "DASH",
                    createdAtMs = 1700000002000L
                ),
                BookmarkEntity(
                    title = "HLS.js Public Test Player",
                    url = "https://hlsjs.video-dev.org/demo/",
                    category = "Portal",
                    createdAtMs = 1700000001000L
                )
            )
            defaults.forEach { dao.insertBookmark(it) }
        }
    }
}

class MediaLibraryRepository(
    private val bookmarkDao: BookmarkDao,
    private val historyDao: CastHistoryDao
) {
    val bookmarks: Flow<List<BookmarkEntity>> = bookmarkDao.getAllBookmarks()
    val castHistory: Flow<List<CastHistoryEntity>> = historyDao.getRecentHistory()

    suspend fun addBookmark(title: String, url: String, category: String = "Web") {
        bookmarkDao.insertBookmark(BookmarkEntity(title = title, url = url, category = category))
    }

    suspend fun removeBookmark(id: Int) {
        bookmarkDao.deleteBookmarkById(id)
    }

    suspend fun recordCast(title: String, streamUrl: String, deviceName: String, protocol: String) {
        historyDao.insertHistory(
            CastHistoryEntity(
                title = title,
                streamUrl = streamUrl,
                deviceName = deviceName,
                protocol = protocol
            )
        )
    }

    suspend fun clearHistory() {
        historyDao.clearHistory()
    }
}
