package com.wavetv.iptv.drive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class DriveUploadResult(
    val fileId: String,
    val fileName: String,
    val totalBytes: Long
)

class GoogleDriveResumableUploader(
    httpClient: OkHttpClient,
    private val driveClient: GoogleDriveClient
) {
    private val uploadHttpClient: OkHttpClient = httpClient.newBuilder()
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun openSession(
        cacheDir: File,
        channelName: String,
        programTitle: String,
        description: String,
        startMs: Long,
        isPlaybackActive: () -> Boolean = { false }
    ): DriveUploadSession {
        val fileName = buildSafeDriveFilename(channelName, programTitle, startMs)
        val folderId = driveClient.ensureFolderId()
        val token = driveClient.getValidAccessToken()

        val metadata = JSONObject()
            .put("name", fileName)
            .put("parents", JSONArray().put(folderId))
            .put("mimeType", TS_MIME_TYPE)
            .put("description", description.take(500))
            .put(
                "appProperties",
                JSONObject()
                    .put("wavetv_channel", channelName.take(100))
                    .put("wavetv_title", programTitle.take(100))
            )
            .toString()

        val initReq = Request.Builder()
            .url(RESUMABLE_INIT_URL)
            .header("Authorization", "Bearer $token")
            .header("X-Upload-Content-Type", TS_MIME_TYPE)
            .post(metadata.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val sessionUri = uploadHttpClient.newCall(initReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Failed to start Drive upload (${resp.code}): ${resp.body?.string().orEmpty()}")
            }
            resp.header("Location")?.takeIf { it.isNotBlank() }
                ?: throw IOException("Google Drive did not return resumable upload Location")
        }

        cacheDir.mkdirs()
        cleanupStaleScratchFiles(cacheDir)
        val sessionPrefix = "dvr_${UUID.randomUUID().toString().take(8)}_"
        return DriveUploadSession(
            httpClient = uploadHttpClient,
            driveClient = driveClient,
            sessionUri = sessionUri,
            fileName = fileName,
            cacheDir = cacheDir,
            sessionPrefix = sessionPrefix,
            isPlaybackActive = isPlaybackActive
        )
    }

    private fun cleanupStaleScratchFiles(cacheDir: File) {
        val cutoffMs = System.currentTimeMillis() - STALE_SCRATCH_AGE_MS
        runCatching {
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile &&
                    file.name.startsWith("dvr_") &&
                    file.name.endsWith(".bin") &&
                    file.lastModified() < cutoffMs
                ) {
                    file.delete()
                }
            }
        }
    }

    class DriveUploadSession internal constructor(
        private val httpClient: OkHttpClient,
        private val driveClient: GoogleDriveClient,
        private val sessionUri: String,
        val fileName: String,
        private val cacheDir: File,
        private val sessionPrefix: String,
        private val isPlaybackActive: () -> Boolean
    ) {
        private data class PendingChunk(val file: File, val byteCount: Int)

        private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val uploadQueue = Channel<PendingChunk>(capacity = MAX_QUEUED_CHUNKS)
        private val trackedFiles = Collections.synchronizedSet(HashSet<File>())

        private val recordedBytesAtom = AtomicLong(0L)
        private val uploadedBytesAtom = AtomicLong(0L)
        private val queuedChunkCount = AtomicInteger(0)
        private val recordingBytesPerSec = AtomicLong(DEFAULT_RECORDING_BPS)
        private val finalizing = AtomicBoolean(false)
        private val aborted = AtomicBoolean(false)
        private val uploadFailure = AtomicReference<Throwable?>(null)

        private var chunkSeq = 0
        private var activeChunkFile: File = createNextChunkFile()
        private var outStream: FileOutputStream? = FileOutputStream(activeChunkFile)
        private var bufferedBytes: Int = 0
        private var rateWindowStartMs: Long = System.currentTimeMillis()
        private var bytesInRateWindow: Long = 0L

        val uploadedBytes: Long
            get() = uploadedBytesAtom.get()
        val totalRecordedBytes: Long
            get() = recordedBytesAtom.get()

        private val uploaderJob: Job = sessionScope.launch {
            try {
                for (chunk in uploadQueue) {
                    try {
                        if (!aborted.get()) {
                            uploadIntermediateChunkFile(chunk.file, chunk.byteCount)
                        }
                    } finally {
                        queuedChunkCount.decrementAndGet()
                        deleteTrackedFile(chunk.file)
                    }
                }
            } catch (t: Throwable) {
                if (!aborted.get()) {
                    uploadFailure.compareAndSet(null, t)
                    uploadQueue.close(t)
                }
            }
        }

        private fun createNextChunkFile(): File {
            val file = File(cacheDir, "${sessionPrefix}${chunkSeq++}.bin")
            trackedFiles.add(file)
            return file
        }

        private fun deleteTrackedFile(file: File) {
            trackedFiles.remove(file)
            runCatching {
                if (file.exists()) file.delete()
            }
        }

        suspend fun write(buffer: ByteArray, offset: Int, length: Int) {
            uploadFailure.get()?.let {
                throw IOException("Google Drive upload failed: ${it.message}", it)
            }
            if (aborted.get()) {
                throw IOException("Google Drive upload aborted")
            }

            bytesInRateWindow += length
            val nowMs = System.currentTimeMillis()
            val elapsedMs = nowMs - rateWindowStartMs
            if (elapsedMs >= 1000L && bytesInRateWindow > 0L) {
                val instantBps = (bytesInRateWindow * 1000L) / elapsedMs
                val prev = recordingBytesPerSec.get()
                val smoothed = ((prev * 7L + instantBps * 3L) / 10L).coerceIn(250_000L, 6_000_000L)
                recordingBytesPerSec.set(smoothed)
                rateWindowStartMs = nowMs
                bytesInRateWindow = 0L
            }

            var pos = offset
            var remaining = length
            while (remaining > 0) {
                val space = CHUNK_SIZE_BYTES - bufferedBytes
                val toWrite = minOf(remaining, space)
                val os = outStream ?: FileOutputStream(activeChunkFile, true).also { outStream = it }
                os.write(buffer, pos, toWrite)
                bufferedBytes += toWrite
                recordedBytesAtom.addAndGet(toWrite.toLong())
                pos += toWrite
                remaining -= toWrite

                if (bufferedBytes >= CHUNK_SIZE_BYTES) {
                    outStream?.flush()
                    outStream?.close()
                    outStream = null

                    val completedFile = activeChunkFile
                    val completedLen = bufferedBytes
                    activeChunkFile = createNextChunkFile()
                    bufferedBytes = 0
                    outStream = FileOutputStream(activeChunkFile)

                    queuedChunkCount.incrementAndGet()
                    try {
                        uploadQueue.send(PendingChunk(completedFile, completedLen))
                    } catch (e: Throwable) {
                        queuedChunkCount.decrementAndGet()
                        deleteTrackedFile(completedFile)
                        val cause = uploadFailure.get()
                        if (cause != null) {
                            throw IOException("Google Drive upload failed: ${cause.message}", cause)
                        }
                        throw e
                    }
                }
            }
        }

        private suspend fun uploadIntermediateChunkFile(chunkFile: File, chunkLen: Int) {
            if (chunkLen <= 0) return
            var attempt = 0
            var chunkOffset = 0
            while (chunkOffset < chunkLen && !aborted.get()) {
                val remainingInChunk = chunkLen - chunkOffset
                val baseUploaded = uploadedBytesAtom.get()
                val contentRange = formatIntermediateContentRange(baseUploaded, remainingInChunk)
                val token = driveClient.getValidAccessToken()
                try {
                    val req = Request.Builder()
                        .url(sessionUri)
                        .header("Authorization", "Bearer $token")
                        .header("Content-Range", contentRange)
                        .put(
                            PacedFileSliceRequestBody(
                                file = chunkFile,
                                startOffset = chunkOffset.toLong(),
                                byteCount = remainingInChunk.toLong(),
                                bytesPerSecSupplier = {
                                    computeTargetUploadBytesPerSec(
                                        recordingBytesPerSec = recordingBytesPerSec.get(),
                                        queuedChunks = queuedChunkCount.get(),
                                        isPlaybackActive = isPlaybackActive(),
                                        isFinalizing = finalizing.get()
                                    )
                                },
                                isAborted = { aborted.get() }
                            )
                        )
                        .build()

                    val (code, rangeHdr, errBody) = httpClient.newCall(req).execute().use { resp ->
                        Triple(resp.code, resp.header("Range"), if (resp.code >= 400) resp.body?.string().orEmpty() else "")
                    }

                    if (code == 308 || code in 200..299) {
                        val acked = parseResumableAckOffset(rangeHdr)
                        // Per Google Drive resumable upload spec, 308 without Range means 0 bytes committed
                        val newUploaded = if (code == 308) {
                            acked ?: baseUploaded
                        } else {
                            acked ?: (baseUploaded + remainingInChunk)
                        }
                        val delta = (newUploaded - baseUploaded).toInt().coerceIn(0, remainingInChunk)
                        uploadedBytesAtom.set(newUploaded)
                        chunkOffset += delta
                        if (delta > 0 || code in 200..299) {
                            attempt = 0
                            continue
                        }
                        throw IOException("Drive 308 acknowledged 0 new bytes")
                    }

                    if (code in 500..599 || code == 429) {
                        throw IOException("Transient Drive error HTTP $code: $errBody")
                    }
                    throw IOException("Drive chunk rejected HTTP $code: $errBody")
                } catch (e: IOException) {
                    if (aborted.get()) throw e
                    attempt++
                    if (attempt > MAX_CHUNK_RETRIES) throw e
                    delay(RETRY_BACKOFF_MS[attempt - 1])
                    val remoteOffset = queryCommittedOffset(driveClient.getValidAccessToken())
                    if (remoteOffset != null && remoteOffset > uploadedBytesAtom.get()) {
                        val current = uploadedBytesAtom.get()
                        val advanced = (remoteOffset - current).toInt().coerceIn(0, remainingInChunk)
                        uploadedBytesAtom.set(remoteOffset)
                        chunkOffset += advanced
                    }
                }
            }
        }

        suspend fun finish(): Result<DriveUploadResult> {
            try {
                finalizing.set(true)
                outStream?.flush()
                outStream?.close()
                outStream = null

                uploadQueue.close()
                uploaderJob.join()
                uploadFailure.get()?.let { throw it }

                val remaining = bufferedBytes
                val total = uploadedBytesAtom.get() + remaining
                if (total <= 0L) {
                    throw IOException("Recording captured 0 bytes")
                }

                var attempt = 0
                while (true) {
                    val token = driveClient.getValidAccessToken()
                    val currentUploaded = uploadedBytesAtom.get()
                    val contentRange = formatFinalContentRange(currentUploaded, remaining)
                    val body: RequestBody = if (remaining > 0) {
                        PacedFileSliceRequestBody(
                            file = activeChunkFile,
                            startOffset = 0L,
                            byteCount = remaining.toLong(),
                            bytesPerSecSupplier = { Long.MAX_VALUE },
                            isAborted = { aborted.get() }
                        )
                    } else {
                        ByteArray(0).toRequestBody(TS_MEDIA_TYPE)
                    }
                    try {
                        val req = Request.Builder()
                            .url(sessionUri)
                            .header("Authorization", "Bearer $token")
                            .header("Content-Range", contentRange)
                            .put(body)
                            .build()

                        val (code, respBody) = httpClient.newCall(req).execute().use { resp ->
                            resp.code to resp.body?.string().orEmpty()
                        }
                        if (code in 200..299) {
                            val json = JSONObject(respBody)
                            val id = json.getString("id")
                            val returnedName = json.optString("name", fileName)
                            uploadedBytesAtom.set(total)
                            bufferedBytes = 0
                            cleanupAllScratchFiles()
                            sessionScope.cancel()
                            return Result.success(DriveUploadResult(id, returnedName, total))
                        }
                        if (code in 500..599 || code == 429) {
                            throw IOException("Transient Drive finalize HTTP $code: $respBody")
                        }
                        throw IOException("Drive finalize rejected HTTP $code: $respBody")
                    } catch (e: IOException) {
                        attempt++
                        if (attempt > MAX_CHUNK_RETRIES) throw e
                        delay(RETRY_BACKOFF_MS[attempt - 1])
                    }
                }
            } catch (e: Exception) {
                cleanupAllScratchFiles()
                sessionScope.cancel()
                return Result.failure(e)
            }
        }

        fun abort() {
            aborted.set(true)
            uploadQueue.close()
            uploaderJob.cancel()
            sessionScope.cancel()
            runCatching {
                outStream?.close()
                outStream = null
            }
            cleanupAllScratchFiles()
        }

        private fun queryCommittedOffset(accessToken: String): Long? {
            return try {
                val req = Request.Builder()
                    .url(sessionUri)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Content-Range", "bytes */*")
                    .put(ByteArray(0).toRequestBody(null))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 308) {
                        parseResumableAckOffset(resp.header("Range"))
                    } else {
                        null
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun cleanupAllScratchFiles() {
            val snapshot = synchronized(trackedFiles) { trackedFiles.toList() }
            for (file in snapshot) {
                deleteTrackedFile(file)
            }
        }
    }

    private class PacedFileSliceRequestBody(
        private val file: File,
        private val startOffset: Long,
        private val byteCount: Long,
        private val bytesPerSecSupplier: () -> Long,
        private val isAborted: () -> Boolean
    ) : RequestBody() {
        override fun contentType(): MediaType = TS_MEDIA_TYPE
        override fun contentLength(): Long = byteCount
        override fun isOneShot(): Boolean = false

        override fun writeTo(sink: BufferedSink) {
            FileInputStream(file).use { fis ->
                var toSkip = startOffset
                while (toSkip > 0) {
                    val skipped = fis.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                val buf = ByteArray(WRITE_SLICE_BYTES)
                var remaining = byteCount
                var windowStartNs = System.nanoTime()
                var bytesInWindow = 0L

                while (remaining > 0) {
                    if (isAborted()) {
                        throw IOException("Google Drive upload aborted")
                    }
                    val read = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (read <= 0) break
                    sink.write(buf, 0, read)
                    sink.flush()
                    remaining -= read
                    bytesInWindow += read

                    val rateLimit = bytesPerSecSupplier()
                    if (rateLimit != Long.MAX_VALUE && rateLimit > 0L) {
                        val elapsedNs = (System.nanoTime() - windowStartNs).coerceAtLeast(1L)
                        val expectedNs = (bytesInWindow * 1_000_000_000L) / rateLimit
                        val sleepNs = expectedNs - elapsedNs
                        if (sleepNs >= 2_000_000L) {
                            val sleepMs = (sleepNs / 1_000_000L).coerceAtMost(250L)
                            try {
                                Thread.sleep(sleepMs)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                throw IOException("Google Drive upload interrupted")
                            }
                        }
                        if (elapsedNs >= 500_000_000L || bytesInWindow >= 256 * 1024L) {
                            windowStartNs = System.nanoTime()
                            bytesInWindow = 0L
                        }
                    } else {
                        windowStartNs = System.nanoTime()
                        bytesInWindow = 0L
                    }
                }
            }
        }
    }

    companion object {
        const val CHUNK_SIZE_BYTES = 2 * 1024 * 1024 // 2 MiB (8 * 256 KiB alignment)
        private const val MAX_QUEUED_CHUNKS = 8
        private const val WRITE_SLICE_BYTES = 16 * 1024
        private const val DEFAULT_RECORDING_BPS = 750_000L
        private const val STALE_SCRATCH_AGE_MS = 6L * 3600_000L
        private const val MAX_CHUNK_RETRIES = 4
        private val RETRY_BACKOFF_MS = longArrayOf(1500L, 3000L, 6000L, 10000L)
        private const val TS_MIME_TYPE = "video/mp2t"
        private val TS_MEDIA_TYPE = TS_MIME_TYPE.toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val RESUMABLE_INIT_URL =
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable"

        private val FILE_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm", Locale.US)

        private val RANGE_REGEX = Regex("bytes=\\d+-(\\d+)")

        fun computeTargetUploadBytesPerSec(
            recordingBytesPerSec: Long,
            queuedChunks: Int,
            isPlaybackActive: Boolean,
            isFinalizing: Boolean
        ): Long {
            if (isFinalizing || !isPlaybackActive) return Long.MAX_VALUE
            val baseRate = recordingBytesPerSec.coerceAtLeast(250_000L)
            return when {
                queuedChunks >= 6 -> 3_500_000L
                queuedChunks >= 3 -> ((baseRate * 145L) / 100L).coerceIn(1_250_000L, 2_200_000L)
                else -> ((baseRate * 115L) / 100L).coerceIn(750_000L, 1_400_000L)
            }
        }

        fun formatIntermediateContentRange(offset: Long, chunkLength: Int): String {
            val end = offset + chunkLength - 1L
            return "bytes $offset-$end/*"
        }

        fun formatFinalContentRange(offset: Long, finalChunkLength: Int): String {
            return if (finalChunkLength > 0) {
                val total = offset + finalChunkLength
                "bytes $offset-${total - 1}/$total"
            } else {
                "bytes */$offset"
            }
        }

        fun parseResumableAckOffset(rangeHeader: String?): Long? {
            if (rangeHeader.isNullOrBlank()) return null
            val match = RANGE_REGEX.find(rangeHeader.trim()) ?: return null
            val endByte = match.groupValues[1].toLongOrNull() ?: return null
            return endByte + 1L
        }

        fun buildSafeDriveFilename(
            channelName: String,
            programTitle: String,
            startMs: Long,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val cleanChannel = sanitizePart(channelName).ifBlank { "Channel" }.take(40)
            val cleanTitle = sanitizePart(programTitle).ifBlank { "Live TV" }.take(60)
            val stamp = Instant.ofEpochMilli(startMs).atZone(zoneId).format(FILE_DATE_FORMATTER)
            return "$cleanChannel - $cleanTitle ($stamp).ts"
        }

        private fun sanitizePart(raw: String): String {
            return raw.replace(Regex("[\\\\/:*?\"<>|]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
