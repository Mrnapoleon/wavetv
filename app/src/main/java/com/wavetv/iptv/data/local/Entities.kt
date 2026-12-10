package com.wavetv.iptv.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val m3uUrl: String,
    val epgUrl: String = "",
    val userAgent: String = "",
    val epgOffsetMinutes: Int = 0,
    val autoRefreshHours: Int = 12,
    val lastUpdatedMs: Long = 0L,
    val epgLastUpdatedMs: Long = 0L,
    val channelCount: Int = 0,
    val enabled: Boolean = true,
    val localFilePath: String = ""
)

@Entity(
    tableName = "channels",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("playlistId"),
        Index("groupTitle"),
        Index("tvgId"),
        Index("isFavorite"),
        Index("lastWatchedMs"),
        Index("streamUrl")
    ]
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val channelNumber: Int,
    val name: String,
    val tvgId: String = "",
    val tvgName: String = "",
    val logoUrl: String = "",
    val groupTitle: String = "Uncategorized",
    val streamUrl: String,
    val userAgentOverride: String = "",
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val lastWatchedMs: Long = 0L,
    val sortOrder: Int = 0
)

@Entity(
    tableName = "epg_programs",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["channelTvgId", "startTimeMs", "endTimeMs"]),
        Index("playlistId"),
        Index("endTimeMs")
    ]
)
data class EpgProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val channelTvgId: String,
    val title: String,
    val description: String = "",
    val category: String = "",
    val iconUrl: String = "",
    val startTimeMs: Long,
    val endTimeMs: Long
)

@Entity(
    tableName = "hidden_groups",
    primaryKeys = ["playlistId", "groupTitle"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class HiddenGroupEntity(
    val playlistId: Long,
    val groupTitle: String
)

data class GroupCount(
    val groupTitle: String,
    val count: Int
)

data class ChannelStateSnapshot(
    val id: Long,
    val streamUrl: String,
    val tvgId: String,
    val name: String,
    val isFavorite: Boolean,
    val isHidden: Boolean,
    val lastWatchedMs: Long
)

data class ProgramSearchResult(
    val programId: Long,
    val title: String,
    val description: String,
    val category: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val channelId: Long,
    val channelName: String,
    val channelNumber: Int,
    val channelLogoUrl: String,
    val channelGroup: String
)

@Entity(
    tableName = "recordings",
    indices = [
        Index("status"),
        Index("scheduledStartMs"),
        Index("driveFileId")
    ]
)
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelId: Long,
    val channelName: String,
    val channelLogoUrl: String = "",
    val streamUrl: String,
    val userAgent: String = "",
    val programTitle: String,
    val programDescription: String = "",
    val scheduledStartMs: Long,
    val scheduledEndMs: Long,
    val actualStartMs: Long = 0L,
    val actualEndMs: Long = 0L,
    val status: String,
    val bytesRecorded: Long = 0L,
    val driveFileId: String = "",
    val driveFileName: String = "",
    val errorMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)
