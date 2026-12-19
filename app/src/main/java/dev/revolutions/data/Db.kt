package dev.revolutions.data

import android.content.Context
import androidx.room.*
import dev.revolutions.core.Classifier
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "channels")
data class ChannelEntity(
    @PrimaryKey val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val uploadsPlaylistId: String,
    val lastSyncedAt: Long = 0,
    /** The @handle a built-in channel was resolved from; null for user-added channels. */
    val handle: String? = null,
    @ColumnInfo(defaultValue = "user") val origin: String = "user", // "builtin" | "user"
    /** Resume point for the first full import; survives the app being closed mid-import. */
    val backfillToken: String? = null,
    @ColumnInfo(defaultValue = "0") val backfillDone: Boolean = false,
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
    val publishedAt: String,
    val thumbnailUrl: String?,
    val favorite: Boolean = false,
    /** [Classifier.TUTORIAL] or [Classifier.OTHER]; null until classified. */
    val kind: String? = null,
    /** The user's override of [kind]; never touched by sync. */
    val userKind: String? = null,
    val durationSec: Int? = null,
    @ColumnInfo(defaultValue = "0") val wasLive: Boolean = false,
    /** Width / height of the video (below 1 is vertical); null until fetched. */
    val aspect: Float? = null,
    /** Where to pick up next time; null means start from the beginning. */
    val resumeSec: Float? = null,
    val lastPlayedAt: Long? = null,
    /** The user's trick for this video: null = automatic from the title, "" = not one trick. */
    val userTrick: String? = null,
    /** The [Elements.VERSION] its elements were found with; 0 = not looked at yet. */
    @ColumnInfo(defaultValue = "0") val elementsVersion: Int = 0,
) {
    val isVertical get() = aspect?.let { it < 1f } == true
    val inTricks get() = (userKind ?: kind) == Classifier.TUTORIAL
}

data class VideoTitle(val id: String, val title: String)

/** What the classifier needs to re-run offline. */
data class StoredClassification(val id: String, val title: String, val durationSec: Int?, val wasLive: Boolean, val kind: String)
data class KindUpdate(val id: String, val kind: String)

/** A stored channel with its counts, for the Sources screen. */
data class ChannelSummary(
    @Embedded val channel: ChannelEntity,
    val videoCount: Int,
    val trickCount: Int,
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
    /** Saved loops only: for the recent list and to restart at the speed last used. */
    val createdAt: Long? = null,
    val lastUsedAt: Long? = null,
    /** [dev.revolutions.ui.Speed.key]: a YouTube rate name, or "FRAMES" for frame by frame. */
    val lastRate: String? = null,
    /** Saved loops in the client build: the loop's id on the server (a UUID made here). */
    val syncId: String? = null,
)

/**
 * A trick renamed or merged by the user: every video whose trick key is [key] is shown under
 * [name] instead. Kept by key so videos imported later follow the same fix.
 */
@Entity(tableName = "trick_aliases")
data class TrickAlias(@PrimaryKey val key: String, val name: String)

/**
 * One mention of a known element (#13, [Elements]) in a video: from its title or description
 * ([sec] null), or a chapter that names it ([sec] its start).
 */
@Entity(
    tableName = "video_elements",
    indices = [Index("videoId"), Index("element")],
    foreignKeys = [ForeignKey(VideoEntity::class, ["id"], ["videoId"], onDelete = ForeignKey.CASCADE)],
)
data class VideoElement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val element: String,
    val sec: Float? = null,
)

/**
 * Client build: a change made on this device that the server hasn't confirmed yet. One row per
 * thing changed ([kind] + [key]); a newer change to the same thing replaces it. [json] is the
 * row as the server takes it (a SyncLoop, SyncVideoState, ...), made when the change happened.
 */
@Entity(tableName = "pending_changes", primaryKeys = ["kind", "key"])
data class PendingChange(val kind: String, val key: String, val json: String, val at: Long)

/** A video with its channel's name, for grouping by trick. */
data class VideoWithChannel(@Embedded val video: VideoEntity, val channelTitle: String)

/** When a video was last watched; kept to undo clearing the history. */
data class PlayedAt(val id: String, val lastPlayedAt: Long)

/** A saved loop for the recent list. [at] is when it was last used (or saved). */
data class RecentLoopRow(
    @Embedded val loop: SegmentEntity,
    val videoTitle: String,
    val thumbnailUrl: String?,
    val at: Long,
)

/** A partly watched video that has at least one saved loop. */
data class ContinueRow(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val resumeSec: Float,
    val lastPlayedAt: Long,
    val loopCount: Int,
)

@Dao
interface YoyoDao {
    @Query("SELECT * FROM channels ORDER BY title")
    fun channels(): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels")
    suspend fun channelsOnce(): List<ChannelEntity>

    @Query(
        """SELECT c.*,
             (SELECT COUNT(*) FROM videos v WHERE v.channelId = c.id) AS videoCount,
             (SELECT COUNT(*) FROM videos v WHERE v.channelId = c.id
                AND COALESCE(v.userKind, v.kind) = 'tutorial') AS trickCount
           FROM channels c ORDER BY c.title"""
    )
    fun channelSummaries(): Flow<List<ChannelSummary>>

    /** Saved loops (user segments) on a channel's videos; shown before deleting the channel. */
    @Query(
        """SELECT COUNT(*) FROM segments s JOIN videos v ON s.videoId = v.id
           WHERE v.channelId = :channelId AND s.source = 'user'"""
    )
    suspend fun loopCount(channelId: String): Int

    @Upsert suspend fun upsertChannel(c: ChannelEntity)
    @Query("DELETE FROM channels WHERE id = :id") suspend fun deleteChannel(id: String)
    @Query("UPDATE channels SET lastSyncedAt = :t WHERE id = :id") suspend fun markSynced(id: String, t: Long)
    @Query("UPDATE channels SET backfillToken = :token, backfillDone = :done WHERE id = :id")
    suspend fun setBackfill(id: String, token: String?, done: Boolean)
    @Query("UPDATE channels SET handle = :handle, origin = :origin WHERE id = :id")
    suspend fun setOrigin(id: String, handle: String?, origin: String)
    @Query("SELECT handle FROM channels WHERE handle IS NOT NULL") suspend fun handles(): List<String>
    @Query("SELECT EXISTS(SELECT 1 FROM channels WHERE id = :id)") suspend fun hasChannel(id: String): Boolean

    /** No channel: the Tricks view (tutorials only). A channel: every video from it. */
    @Query(
        """SELECT * FROM videos
           WHERE (CASE WHEN :channelId IS NULL THEN COALESCE(userKind, kind) = 'tutorial'
                       ELSE channelId = :channelId END)
             AND (:onlyFav = 0 OR favorite = 1)
             AND title LIKE '%' || :q || '%'
           ORDER BY publishedAt DESC"""
    )
    fun videos(channelId: String?, q: String, onlyFav: Boolean): Flow<List<VideoEntity>>

    /** Videos left out of Tricks (or not classified yet) whose title matches, for searches. */
    @Query(
        """SELECT * FROM videos
           WHERE COALESCE(userKind, kind, '') != 'tutorial'
             AND (:onlyFav = 0 OR favorite = 1)
             AND title LIKE '%' || :q || '%'
           ORDER BY publishedAt DESC"""
    )
    fun outOfTricks(q: String, onlyFav: Boolean): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE id = :id") suspend fun video(id: String): VideoEntity?
    @Query("SELECT EXISTS(SELECT 1 FROM videos WHERE id = :id)") suspend fun hasVideo(id: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertVideos(v: List<VideoEntity>)
    @Query("UPDATE videos SET favorite = NOT favorite WHERE id = :id") suspend fun toggleFavorite(id: String)
    @Query("SELECT id, title FROM videos WHERE kind IS NULL LIMIT :limit")
    suspend fun unclassified(limit: Int): List<VideoTitle>
    @Query("UPDATE videos SET kind = :kind, durationSec = :durationSec, wasLive = :wasLive, aspect = :aspect WHERE id = :id")
    suspend fun setKind(id: String, kind: String, durationSec: Int?, wasLive: Boolean, aspect: Float?)
    @Query("UPDATE videos SET aspect = :aspect WHERE id = :id") suspend fun setAspect(id: String, aspect: Float)
    @Query("UPDATE videos SET resumeSec = :resumeSec, lastPlayedAt = :at WHERE id = :id")
    suspend fun setResume(id: String, resumeSec: Float?, at: Long)
    @Query("UPDATE videos SET userKind = :userKind WHERE id = :id") suspend fun setUserKind(id: String, userKind: String?)
    @Query("SELECT id, title, durationSec, wasLive, kind FROM videos WHERE kind IS NOT NULL")
    suspend fun classified(): List<StoredClassification>
    /** Partial update of `kind` only; runs as one transaction. */
    @Update(entity = VideoEntity::class) suspend fun setKinds(updates: List<KindUpdate>)

    @Query("SELECT * FROM segments WHERE videoId = :videoId ORDER BY startSec")
    fun segments(videoId: String): Flow<List<SegmentEntity>>
    @Insert suspend fun insertSegments(s: List<SegmentEntity>)
    @Insert suspend fun insertSegment(s: SegmentEntity): Long
    @Query(
        """SELECT v.*, c.title AS channelTitle FROM videos v JOIN channels c ON c.id = v.channelId
           WHERE COALESCE(v.userKind, v.kind) = 'tutorial' ORDER BY v.publishedAt DESC"""
    )
    fun tricksWithChannel(): Flow<List<VideoWithChannel>>
    /** Every video, for the Contests tab (#68), which reads contest freestyles from any kind's titles. */
    @Query("SELECT v.*, c.title AS channelTitle FROM videos v JOIN channels c ON c.id = v.channelId ORDER BY v.publishedAt DESC")
    fun allWithChannel(): Flow<List<VideoWithChannel>>
    @Query("SELECT * FROM trick_aliases") fun trickAliases(): Flow<List<TrickAlias>>
    @Upsert suspend fun upsertAliases(a: List<TrickAlias>)
    @Query("SELECT * FROM trick_aliases WHERE `key` IN (:keys)") suspend fun aliases(keys: List<String>): List<TrickAlias>
    @Query("DELETE FROM trick_aliases WHERE `key` IN (:keys)") suspend fun deleteAliases(keys: List<String>)
    @Query("UPDATE videos SET userTrick = :name WHERE id = :id") suspend fun setUserTrick(id: String, name: String?)
    @Query("UPDATE videos SET userTrick = :name WHERE id IN (:ids) AND userTrick IS NOT NULL AND userTrick != ''")
    suspend fun renameUserTricks(ids: List<String>, name: String)
    @Query("SELECT * FROM segments WHERE id = :id") suspend fun segment(id: Long): SegmentEntity?
    @Query("UPDATE segments SET lastUsedAt = :at, lastRate = :rate WHERE id = :id")
    suspend fun markLoopUsed(id: Long, at: Long, rate: String)
    // Loops saved before v5 have no times; they fall back to when their video was last played.
    @Query(
        """SELECT s.*, v.title AS videoTitle, v.thumbnailUrl AS thumbnailUrl,
               COALESCE(s.lastUsedAt, s.createdAt, v.lastPlayedAt, 0) AS at
           FROM segments s JOIN videos v ON s.videoId = v.id
           WHERE s.source = 'user' ORDER BY at DESC LIMIT :limit"""
    )
    fun recentLoops(limit: Int): Flow<List<RecentLoopRow>>
    @Query(
        """SELECT v.id, v.title, v.thumbnailUrl, v.resumeSec, v.lastPlayedAt,
               (SELECT COUNT(*) FROM segments s WHERE s.videoId = v.id AND s.source = 'user') AS loopCount
           FROM videos v
           WHERE v.resumeSec IS NOT NULL AND v.lastPlayedAt IS NOT NULL
             AND EXISTS (SELECT 1 FROM segments s WHERE s.videoId = v.id AND s.source = 'user')
           ORDER BY v.lastPlayedAt DESC LIMIT :limit"""
    )
    fun continueVideos(limit: Int): Flow<List<ContinueRow>>
    /** Every video the user has watched, most recently watched first. */
    @Query(
        """SELECT v.*, c.title AS channelTitle FROM videos v JOIN channels c ON c.id = v.channelId
           WHERE v.lastPlayedAt IS NOT NULL ORDER BY v.lastPlayedAt DESC"""
    )
    fun history(): Flow<List<VideoWithChannel>>
    /** The Favorites tab: every favorite, newest video first (as on the web). */
    @Query(
        """SELECT v.*, c.title AS channelTitle FROM videos v JOIN channels c ON c.id = v.channelId
           WHERE v.favorite = 1 ORDER BY v.publishedAt DESC"""
    )
    fun favorites(): Flow<List<VideoWithChannel>>
    @Query("UPDATE videos SET lastPlayedAt = :at WHERE id = :id") suspend fun setLastPlayed(id: String, at: Long?)
    @Query("UPDATE videos SET lastPlayedAt = NULL") suspend fun clearHistory()
    @Query("SELECT id, lastPlayedAt FROM videos WHERE lastPlayedAt IS NOT NULL") suspend fun playedAt(): List<PlayedAt>
    /** Partial update of `lastPlayedAt` only; runs as one transaction. */
    @Update(entity = VideoEntity::class) suspend fun setPlayedAt(rows: List<PlayedAt>)
    @Query("SELECT * FROM video_elements") fun videoElements(): Flow<List<VideoElement>>
    @Query("SELECT * FROM video_elements WHERE videoId = :videoId ORDER BY sec") fun elementsOf(videoId: String): Flow<List<VideoElement>>
    @Insert suspend fun insertElements(e: List<VideoElement>)
    @Query("DELETE FROM video_elements WHERE videoId IN (:ids)") suspend fun deleteElements(ids: List<String>)
    @Query("UPDATE videos SET elementsVersion = :version WHERE id IN (:ids)") suspend fun setElementsVersion(ids: List<String>, version: Int)
    /** Tutorials whose elements were found with an older list (or never), to look again. */
    @Query("SELECT id FROM videos WHERE elementsVersion < :version AND COALESCE(userKind, kind) = 'tutorial' LIMIT :limit")
    suspend fun elementsPending(version: Int, limit: Int): List<String>

    @Delete suspend fun deleteSegment(s: SegmentEntity)
    @Update suspend fun updateSegment(s: SegmentEntity)

    // ---- Client build: syncing with the server ------------------------------------------------

    @Upsert suspend fun putPending(c: PendingChange)
    /** What goes up with POST /me/sync ("add" rows are channels waiting for POST /channels). */
    @Query("SELECT * FROM pending_changes WHERE kind != 'add' ORDER BY at LIMIT :limit") suspend fun pendingUploads(limit: Int): List<PendingChange>
    @Query("SELECT * FROM pending_changes WHERE kind = 'add' ORDER BY at") suspend fun pendingAdds(): List<PendingChange>
    @Query("SELECT kind || ':' || `key` FROM pending_changes") suspend fun pendingKeys(): List<String>
    /** Only rows not changed again since they were read, so a newer change still goes up. */
    @Query("DELETE FROM pending_changes WHERE kind = :kind AND `key` = :key AND at = :at")
    suspend fun donePending(kind: String, key: String, at: Long)
    @Query("SELECT COUNT(*) FROM pending_changes") fun pendingCount(): Flow<Int>

    @Query("SELECT * FROM segments WHERE source = 'user'") suspend fun userLoops(): List<SegmentEntity>
    @Query("SELECT * FROM segments WHERE syncId = :syncId") suspend fun loopBySyncId(syncId: String): SegmentEntity?
    @Query("UPDATE segments SET syncId = :syncId WHERE id = :id") suspend fun setSyncId(id: Long, syncId: String)
    @Query("DELETE FROM segments WHERE syncId = :syncId") suspend fun deleteLoopBySyncId(syncId: String)
    @Query("DELETE FROM segments WHERE videoId IN (:ids) AND source = 'chapter'") suspend fun deleteChapters(ids: List<String>)

    /** Videos with anything of the user's on them: favorite, fixes, resume point or history. */
    @Query(
        """SELECT * FROM videos WHERE favorite = 1 OR userKind IS NOT NULL OR userTrick IS NOT NULL
             OR resumeSec IS NOT NULL OR lastPlayedAt IS NOT NULL"""
    )
    suspend fun videosWithUserData(): List<VideoEntity>
    @Query("SELECT * FROM videos WHERE id IN (:ids)") suspend fun videosByIds(ids: List<String>): List<VideoEntity>
    /** The library's rows for videos the server listed (their favorites and the like). */
    @Query("SELECT * FROM videos WHERE id IN (:ids)") fun videosFlow(ids: List<String>): Flow<List<VideoEntity>>
    @Query("SELECT * FROM trick_aliases") suspend fun aliasesOnce(): List<TrickAlias>
    @Query(
        """UPDATE videos SET favorite = :favorite, userKind = :userKind, userTrick = :userTrick,
             resumeSec = :resumeSec, lastPlayedAt = :lastPlayedAt WHERE id = :id"""
    )
    suspend fun setUserState(id: String, favorite: Boolean, userKind: String?, userTrick: String?, resumeSec: Float?, lastPlayedAt: Long?)
    /** The catalog's part of a video, keeping the user's fields. */
    @Query(
        """UPDATE videos SET channelId = :channelId, title = :title, publishedAt = :publishedAt,
             thumbnailUrl = :thumbnailUrl, kind = :kind, durationSec = :durationSec, wasLive = :wasLive,
             aspect = :aspect, elementsVersion = :elementsVersion WHERE id = :id"""
    )
    suspend fun setCatalog(
        id: String, channelId: String, title: String, publishedAt: String, thumbnailUrl: String?, kind: String,
        durationSec: Int?, wasLive: Boolean, aspect: Float?, elementsVersion: Int,
    )
    @Query("DELETE FROM videos WHERE id IN (:ids)") suspend fun deleteVideos(ids: List<String>)
    @Query("DELETE FROM trick_aliases WHERE `key` = :key") suspend fun deleteAlias(key: String)
    @Query("UPDATE channels SET backfillDone = :done, lastSyncedAt = :t WHERE id = :id") suspend fun setImported(id: String, done: Boolean, t: Long)
    @Query("SELECT * FROM channels WHERE id = :id") suspend fun channel(id: String): ChannelEntity?
}

@Database(
    entities = [ChannelEntity::class, VideoEntity::class, SegmentEntity::class, TrickAlias::class, VideoElement::class, PendingChange::class],
    version = 8,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
    ],
)
abstract class YoyoDb : RoomDatabase() {
    abstract fun dao(): YoyoDao

    companion object {
        fun create(ctx: Context) = Room.databaseBuilder(ctx, YoyoDb::class.java, "yoyo.db").build()
    }
}
