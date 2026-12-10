package com.wavetv.iptv.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY id ASC")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY id ASC")
    suspend fun getAll(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(playlist: PlaylistEntity): Long

    @Update
    suspend fun update(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET lastUpdatedMs = :updatedMs, channelCount = :count WHERE id = :id")
    suspend fun updateSyncMeta(id: Long, updatedMs: Long, count: Int)

    @Query("UPDATE playlists SET epgLastUpdatedMs = :updatedMs WHERE id = :id")
    suspend fun updateEpgSyncMeta(id: Long, updatedMs: Long)

    @Query("UPDATE playlists SET epgUrl = :epgUrl WHERE id = :id")
    suspend fun updateEpgUrl(id: Long, epgUrl: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ChannelDao {
    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        ORDER BY c.playlistId ASC, c.sortOrder ASC, c.channelNumber ASC
        """
    )
    fun observeVisibleChannels(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND c.isFavorite = 1
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        ORDER BY c.sortOrder ASC, c.channelNumber ASC
        """
    )
    fun observeFavorites(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND c.lastWatchedMs > 0
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        ORDER BY c.lastWatchedMs DESC
        LIMIT 30
        """
    )
    fun observeRecents(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT c.groupTitle AS groupTitle, COUNT(*) AS count
        FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        GROUP BY c.groupTitle
        ORDER BY MIN(c.sortOrder) ASC
        """
    )
    fun observeVisibleGroups(): Flow<List<GroupCount>>

    @Query(
        """
        SELECT c.groupTitle AS groupTitle, COUNT(*) AS count
        FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
        GROUP BY c.groupTitle
        ORDER BY MIN(c.sortOrder) ASC
        """
    )
    fun observeAllGroups(): Flow<List<GroupCount>>

    @Query("SELECT * FROM channels WHERE isHidden = 1 ORDER BY name ASC")
    fun observeHiddenChannels(): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE id = :channelId LIMIT 1")
    suspend fun getById(channelId: Long): ChannelEntity?

    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND (c.name LIKE '%' || :query || '%' OR c.groupTitle LIKE '%' || :query || '%')
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        ORDER BY CASE WHEN c.name LIKE :query || '%' THEN 0 ELSE 1 END, c.sortOrder ASC
        LIMIT 80
        """
    )
    suspend fun searchChannels(query: String): List<ChannelEntity>

    @Query("UPDATE channels SET isFavorite = :isFavorite WHERE id = :channelId")
    suspend fun setFavorite(channelId: Long, isFavorite: Boolean)

    @Query("UPDATE channels SET isHidden = :isHidden WHERE id = :channelId")
    suspend fun setHidden(channelId: Long, isHidden: Boolean)

    @Query("UPDATE channels SET lastWatchedMs = :timestampMs WHERE id = :channelId")
    suspend fun markWatched(channelId: Long, timestampMs: Long)

    @Query("SELECT id, streamUrl, tvgId, name, isFavorite, isHidden, lastWatchedMs FROM channels WHERE playlistId = :playlistId")
    suspend fun getSnapshotForPlaylist(playlistId: Long): List<ChannelStateSnapshot>

    @Query("SELECT COUNT(*) FROM channels")
    fun observeTotalChannelCount(): Flow<Int>

    @Query("SELECT DISTINCT tvgId FROM channels WHERE playlistId = :playlistId AND tvgId != ''")
    suspend fun getTvgIdsForPlaylist(playlistId: Long): List<String>

    @Query("SELECT id, name, tvgId, tvgName FROM channels WHERE playlistId = :playlistId")
    suspend fun getChannelIdentityForPlaylist(playlistId: Long): List<ChannelIdentity>

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    fun deleteByPlaylistSync(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<ChannelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAllSync(channels: List<ChannelEntity>)
}

data class ChannelIdentity(
    val id: Long,
    val name: String,
    val tvgId: String,
    val tvgName: String
)

@Dao
interface EpgDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programs: List<EpgProgramEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAllSync(programs: List<EpgProgramEntity>)

    @Query("DELETE FROM epg_programs WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Query("DELETE FROM epg_programs WHERE playlistId = :playlistId")
    fun deleteByPlaylistSync(playlistId: Long)

    @Query("SELECT COUNT(*) FROM epg_programs WHERE playlistId = :playlistId AND endTimeMs > :nowMs")
    suspend fun countActiveOrUpcomingForPlaylist(playlistId: Long, nowMs: Long): Int

    @Query("SELECT MAX(endTimeMs) FROM epg_programs WHERE playlistId = :playlistId AND endTimeMs > :nowMs")
    suspend fun getMaxEndTimeForPlaylist(playlistId: Long, nowMs: Long): Long?

    @Query("DELETE FROM epg_programs WHERE endTimeMs < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)

    @Query("DELETE FROM epg_programs")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM epg_programs")
    fun observeTotalProgramCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM epg_programs
        WHERE channelTvgId IN (:channelTvgIds)
          AND startTimeMs < :windowEndMs
          AND endTimeMs > :windowStartMs
        ORDER BY startTimeMs ASC
        """
    )
    suspend fun getProgramsInWindowChunk(
        channelTvgIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<EpgProgramEntity>

    @Transaction
    suspend fun getProgramsInWindow(
        channelTvgIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<EpgProgramEntity> {
        if (channelTvgIds.isEmpty()) return emptyList()
        val distinctIds = channelTvgIds.filter { it.isNotBlank() }.distinct()
        if (distinctIds.isEmpty()) return emptyList()
        val result = ArrayList<EpgProgramEntity>()
        for (chunk in distinctIds.chunked(400)) {
            result.addAll(getProgramsInWindowChunk(chunk, windowStartMs, windowEndMs))
        }
        return result
    }

    @Query(
        """
        SELECT e.id AS programId, e.title AS title, e.description AS description,
               e.category AS category, e.startTimeMs AS startTimeMs, e.endTimeMs AS endTimeMs,
               c.id AS channelId, c.name AS channelName, c.channelNumber AS channelNumber,
               c.logoUrl AS channelLogoUrl, c.groupTitle AS channelGroup
        FROM epg_programs e
        INNER JOIN channels c ON c.tvgId = e.channelTvgId AND c.playlistId = e.playlistId
        INNER JOIN playlists p ON p.id = c.playlistId
        WHERE p.enabled = 1
          AND c.isHidden = 0
          AND e.endTimeMs > :nowMs
          AND (e.title LIKE '%' || :query || '%' OR e.description LIKE '%' || :query || '%')
          AND NOT EXISTS (
            SELECT 1 FROM hidden_groups hg
            WHERE hg.playlistId = c.playlistId AND hg.groupTitle = c.groupTitle
          )
        ORDER BY e.startTimeMs ASC
        LIMIT 80
        """
    )
    suspend fun searchPrograms(query: String, nowMs: Long): List<ProgramSearchResult>

    @Query(
        """
        SELECT * FROM epg_programs
        WHERE startTimeMs <= :nowMs AND endTimeMs > :nowMs
        ORDER BY startTimeMs DESC
        LIMIT 1200
        """
    )
    suspend fun getCurrentlyAiringPrograms(nowMs: Long): List<EpgProgramEntity>
}

@Dao
interface HiddenGroupDao {
    @Query("SELECT * FROM hidden_groups")
    fun observeAll(): Flow<List<HiddenGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun hide(entity: HiddenGroupEntity)

    @Query("DELETE FROM hidden_groups WHERE playlistId = :playlistId AND groupTitle = :groupTitle")
    suspend fun unhide(playlistId: Long, groupTitle: String)

    @Query("DELETE FROM hidden_groups WHERE groupTitle = :groupTitle")
    suspend fun unhideByTitle(groupTitle: String)

    @Query(
        """
        INSERT OR IGNORE INTO hidden_groups (playlistId, groupTitle)
        SELECT DISTINCT playlistId, groupTitle FROM channels WHERE groupTitle = :groupTitle
        """
    )
    suspend fun hideByTitle(groupTitle: String)
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE status = 'SCHEDULED' ORDER BY scheduledStartMs ASC")
    fun observeScheduled(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE status IN ('RECORDING', 'UPLOADING') ORDER BY createdAtMs DESC")
    fun observeActive(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE status = 'SCHEDULED' AND scheduledStartMs <= :nowMs ORDER BY scheduledStartMs ASC")
    suspend fun getDueScheduled(nowMs: Long): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE status = 'SCHEDULED' ORDER BY scheduledStartMs ASC")
    suspend fun getAllScheduled(): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE status IN ('RECORDING', 'UPLOADING')")
    suspend fun getActiveSync(): List<RecordingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: RecordingEntity): Long

    @Update
    suspend fun update(recording: RecordingEntity)

    @Query("UPDATE recordings SET status = :status, bytesRecorded = :bytesRecorded, actualStartMs = :actualStartMs WHERE id = :id")
    suspend fun updateProgress(id: Long, status: String, bytesRecorded: Long, actualStartMs: Long)

    @Query(
        """
        UPDATE recordings
        SET status = 'COMPLETED',
            driveFileId = :driveFileId,
            driveFileName = :driveFileName,
            bytesRecorded = :bytesRecorded,
            actualEndMs = :actualEndMs,
            errorMessage = ''
        WHERE id = :id
        """
    )
    suspend fun markCompleted(
        id: Long,
        driveFileId: String,
        driveFileName: String,
        bytesRecorded: Long,
        actualEndMs: Long
    )

    @Query("UPDATE recordings SET status = 'FAILED', errorMessage = :error, actualEndMs = :actualEndMs WHERE id = :id")
    suspend fun markFailed(id: Long, error: String, actualEndMs: Long)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM recordings WHERE driveFileId = :driveFileId")
    suspend fun deleteByDriveFileId(driveFileId: String)
}
