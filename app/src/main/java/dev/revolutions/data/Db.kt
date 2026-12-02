package dev.revolutions.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "channels")
data class ChannelEntity(
    @PrimaryKey val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val uploadsPlaylistId: String,
    val lastSyncedAt: Long = 0,
)

@Entity(
    tableName = "videos",
    indices = [Index("channelId")],
    foreignKeys = [ForeignKey(ChannelEntity::class, ["id"], ["channelId"], onDelete = ForeignKey.CASCADE)],
)
data class VideoEntity(
    @PrimaryKey val id: String,
    val channelId: String,
    val title: String,
    val description: String,
    val publishedAt: String,
    val thumbnailUrl: String?,
    val favorite: Boolean = false,
)

/**
 * A loop region. endSec == null means "until end of video" (last chapter).
 * elementId is reserved for linking to the trick-graph element (edge) database.
 */
@Entity(
    tableName = "segments",
    indices = [Index("videoId")],
    foreignKeys = [ForeignKey(VideoEntity::class, ["id"], ["videoId"], onDelete = ForeignKey.CASCADE)],
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val label: String,
    val startSec: Float,
    val endSec: Float?,
    val source: String, // "chapter" | "user"
    val elementId: String? = null,
)

@Dao
interface YoyoDao {
    @Query("SELECT * FROM channels ORDER BY title")
    fun channels(): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels")
    suspend fun channelsOnce(): List<ChannelEntity>

    @Upsert suspend fun upsertChannel(c: ChannelEntity)
    @Query("DELETE FROM channels WHERE id = :id") suspend fun deleteChannel(id: String)
    @Query("UPDATE channels SET lastSyncedAt = :t WHERE id = :id") suspend fun markSynced(id: String, t: Long)

    @Query(
        """SELECT * FROM videos
           WHERE (:channelId IS NULL OR channelId = :channelId)
             AND (:onlyFav = 0 OR favorite = 1)
             AND title LIKE '%' || :q || '%'
           ORDER BY publishedAt DESC"""
    )
    fun videos(channelId: String?, q: String, onlyFav: Boolean): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE id = :id") suspend fun video(id: String): VideoEntity?
    @Query("SELECT EXISTS(SELECT 1 FROM videos WHERE id = :id)") suspend fun hasVideo(id: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertVideos(v: List<VideoEntity>)
    @Query("UPDATE videos SET favorite = NOT favorite WHERE id = :id") suspend fun toggleFavorite(id: String)

    @Query("SELECT * FROM segments WHERE videoId = :videoId ORDER BY startSec")
    fun segments(videoId: String): Flow<List<SegmentEntity>>
    @Insert suspend fun insertSegments(s: List<SegmentEntity>)
    @Insert suspend fun insertSegment(s: SegmentEntity): Long
    @Delete suspend fun deleteSegment(s: SegmentEntity)
}

@Database(entities = [ChannelEntity::class, VideoEntity::class, SegmentEntity::class], version = 1)
abstract class YoyoDb : RoomDatabase() {
    abstract fun dao(): YoyoDao

    companion object {
        fun create(ctx: Context) = Room.databaseBuilder(ctx, YoyoDb::class.java, "yoyo.db").build()
    }
}
