package com.tgmedia.app.downloads

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Phase 2: the download list used to live in a SharedPreferences JSON blob, keyed by TDLib's
 * numeric fileId. fileId is only valid for the current session, so a saved list could point at
 * the wrong file (or nothing at all) after a restart. The stable identity of a download is now
 * chatId + messageId (checked against [uniqueId], the remote file's own stable id) - fileId is
 * kept only as a cache of the last fileId TDLib gave us, refreshed before it is used.
 */
@Entity(tableName = "downloads")
data class DownloadEntity(
    // messageId is unique within this app's single channel, so it is used as the row id directly.
    @PrimaryKey val messageId: Long,
    val chatId: Long,
    val fileId: Int,
    // remote.uniqueId of the video file, checked before an entry is ever reused/overwritten.
    val uniqueId: String,
    val title: String,
    val groupId: String?,
    val groupTitle: String?,
    // this episode's position in its group at the time it was saved, used to sort offline
    // when the live group (from the config channel) has not been loaded yet.
    val episodeOrder: Int,
    val sizeBytes: Long,
    val durationSec: Int,
    val thumbFileId: Int,
    val state: String,
    val downloadedBytes: Long,
    val localPath: String?,
    val thumbLocalPath: String?,
    // true when this entry could not be matched to a real message (e.g. migrated from the old
    // list with no chatId, or the message/file no longer resolves). Shown as "Needs re-download".
    val needsRedownload: Boolean,
    // Phase 3: set when a download request itself came back as an error (not just offline/paused),
    // so the Downloads screen can show why, instead of a frozen progress bar.
    val failReason: String? = null,
    // The main video of this download (0 = messageId itself) and its quality label.
    val mainId: Long = 0L,
    val quality: String? = null
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT COUNT(*) FROM downloads")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(entity: DownloadEntity)

    @Upsert
    suspend fun upsertAll(entities: List<DownloadEntity>)

    @Query("DELETE FROM downloads WHERE messageId = :messageId")
    suspend fun deleteByMessageId(messageId: Long)

    @Query("DELETE FROM downloads")
    suspend fun deleteAll()
}

/** Phase 3: adds the [DownloadEntity.failReason] column without losing any already-saved rows. */
val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN failReason TEXT")
    }
}

/** Adds the quality columns. Saved downloads stay. */
val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN mainId INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE downloads ADD COLUMN quality TEXT")
    }
}

@Database(entities = [DownloadEntity::class], version = 3, exportSchema = false)
abstract class TgDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
}
