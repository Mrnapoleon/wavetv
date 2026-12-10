package com.wavetv.iptv.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PlaylistEntity::class,
        ChannelEntity::class,
        EpgProgramEntity::class,
        HiddenGroupEntity::class,
        RecordingEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class WaveTvDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun epgDao(): EpgDao
    abstract fun hiddenGroupDao(): HiddenGroupDao
    abstract fun recordingDao(): RecordingDao

    companion object {
        @Volatile
        private var INSTANCE: WaveTvDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recordings` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `channelId` INTEGER NOT NULL,
                        `channelName` TEXT NOT NULL,
                        `channelLogoUrl` TEXT NOT NULL,
                        `streamUrl` TEXT NOT NULL,
                        `userAgent` TEXT NOT NULL,
                        `programTitle` TEXT NOT NULL,
                        `programDescription` TEXT NOT NULL,
                        `scheduledStartMs` INTEGER NOT NULL,
                        `scheduledEndMs` INTEGER NOT NULL,
                        `actualStartMs` INTEGER NOT NULL,
                        `actualEndMs` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `bytesRecorded` INTEGER NOT NULL,
                        `driveFileId` TEXT NOT NULL,
                        `driveFileName` TEXT NOT NULL,
                        `errorMessage` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_status` ON `recordings` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_scheduledStartMs` ON `recordings` (`scheduledStartMs`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_driveFileId` ON `recordings` (`driveFileId`)")
            }
        }

        fun getInstance(context: Context): WaveTvDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WaveTvDatabase::class.java,
                    "wavetv.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
