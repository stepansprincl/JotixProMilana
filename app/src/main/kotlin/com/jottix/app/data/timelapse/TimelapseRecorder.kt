package com.jottix.app.data.timelapse

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Records per-project timelapse JPEG frames and exports H.264 `.mp4` videos to `Movies/Jottix`
 * using Android `MediaCodec` (`video/avc`) + `Surface` input + `MediaMuxer` + scoped `MediaStore`.
 */
class TimelapseRecorder(
    private val context: Context,
) {
    private val lastAppendMsByProject = ConcurrentHashMap<String, Long>()
    private val projectLocks = ConcurrentHashMap<String, Any>()

    private fun projectDir(projectId: String): File =
        File(File(context.filesDir, TIMELAPSE_ROOT_DIR), sanitizeProjectId(projectId))

    private fun lockFor(projectId: String): Any =
        projectLocks.getOrPut(projectId) { Any() }

    /**
     * Appends a downscaled JPEG frame (max 1280px longest edge, even width/height, quality 85)
     * for [projectId]. Safe to call frequently: throttled to avoid disk churn and capped at 1200 frames.
     *
     * Does NOT recycle [compositeBitmap]; caller retains ownership.
     */
    suspend fun appendFrame(projectId: String, compositeBitmap: Bitmap) = withContext(Dispatchers.IO) {
        if (compositeBitmap.isRecycled || compositeBitmap.width <= 0 || compositeBitmap.height <= 0) {
            return@withContext
        }
        val now = System.currentTimeMillis()
        val last = lastAppendMsByProject[projectId] ?: 0L
        if (now - last < MIN_FRAME_INTERVAL_MS) {
            return@withContext
        }

        synchronized(lockFor(projectId)) {
            val recheckedLast = lastAppendMsByProject[projectId] ?: 0L
            if (System.currentTimeMillis() - recheckedLast < MIN_FRAME_INTERVAL_MS) {
                return@synchronized
            }

            val dir = projectDir(projectId).apply { mkdirs() }
            val existing = listSortedFrames(dir)
            if (existing.size >= MAX_FRAMES) {
                return@synchronized
            }

            val nextIndex = (existing.lastOrNull()?.let { parseFrameNumber(it.name) } ?: 0) + 1
            val targetFile = File(dir, String.format(Locale.US, "frame_%06d.jpg", nextIndex))
            val tmpFile = File(dir, "${targetFile.name}.tmp")

            val (targetW, targetH) = computeEvenScaledSize(compositeBitmap.width, compositeBitmap.height)
            val frameBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(frameBmp)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val dstRect = Rect(0, 0, targetW, targetH)
                canvas.drawBitmap(compositeBitmap, null, dstRect, paint)

                FileOutputStream(tmpFile).use { fos ->
                    if (!frameBmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)) {
                        tmpFile.delete()
                        return@synchronized
                    }
                }
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                lastAppendMsByProject[projectId] = System.currentTimeMillis()
            } finally {
                frameBmp.recycle()
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    /**
     * Returns the number of recorded timelapse frames for [projectId].
     */
    fun getFrameCount(projectId: String): Int {
        val dir = projectDir(projectId)
        if (!dir.exists() || !dir.isDirectory) return 0
        return listSortedFrames(dir).size
    }

    /**
     * Deletes all recorded timelapse frames for [projectId].
     */
    fun clearTimelapse(projectId: String) {
        synchronized(lockFor(projectId)) {
            val dir = projectDir(projectId)
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
                dir.delete()
            }
            lastAppendMsByProject.remove(projectId)
        }
    }

    /**
     * Encodes all recorded frames for [projectId] into an H.264 `.mp4` video using `MediaCodec` +
     * `Surface` input + `MediaMuxer`, and saves it to `Movies/Jottix/<title>_timelapse.mp4` via MediaStore.
     */
    suspend fun exportMp4ToGallery(
        projectId: String,
        title: String,
        fps: Int = 24,
        onProgress: (Float) -> Unit = {},
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = projectDir(projectId)
            val frames = synchronized(lockFor(projectId)) { listSortedFrames(dir) }
            if (frames.isEmpty()) {
                throw IllegalStateException("No timelapse frames recorded for project")
            }

            val safeFps = fps.coerceIn(1, 60)
            val (videoWidth, videoHeight) = readVideoDimensions(frames.first())

            val safeTitle = title.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim().ifEmpty { "Jottix" }
            val fileName = "${safeTitle}_timelapse.mp4"
            val tempMp4 = File.createTempFile("jottix_timelapse_", ".mp4", context.cacheDir)

            try {
                encodeFramesToMp4(
                    frames = frames,
                    outputMp4 = tempMp4,
                    width = videoWidth,
                    height = videoHeight,
                    fps = safeFps,
                    onProgress = { progress -> onProgress((progress * 0.95f).coerceIn(0f, 0.95f)) },
                )

                val displayPath = publishMp4ToMediaStore(tempMp4, fileName)
                onProgress(1f)
                displayPath
            } finally {
                if (tempMp4.exists()) tempMp4.delete()
            }
        }
    }

    private fun encodeFramesToMp4(
        frames: List<File>,
        outputMp4: File,
        width: Int,
        height: Int,
        fps: Int,
        onProgress: (Float) -> Unit,
    ) {
        val bitrate = (width.toLong() * height.toLong() * 4L).coerceIn(2_000_000L, 12_000_000L).toInt()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        var codec: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrackIndex = -1
        val bufferInfo = MediaCodec.BufferInfo()
        val frameDurationUs = 1_000_000L / fps.toLong()
        var outputFrameIndex = 0L

        fun drainEncoder(endOfStream: Boolean) {
            val encoder = codec ?: return
            if (endOfStream) {
                encoder.signalEndOfInputStream()
            }
            while (true) {
                val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (muxerStarted) {
                            throw IllegalStateException("MediaCodec output format changed twice")
                        }
                        val activeMuxer = muxer ?: throw IllegalStateException("MediaMuxer not initialized")
                        videoTrackIndex = activeMuxer.addTrack(encoder.outputFormat)
                        activeMuxer.start()
                        muxerStarted = true
                    }
                    outputIndex >= 0 -> {
                        val encodedData = encoder.getOutputBuffer(outputIndex)
                            ?: throw IllegalStateException("Encoder output buffer $outputIndex was null")

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }

                        if (bufferInfo.size > 0) {
                            if (!muxerStarted) {
                                throw IllegalStateException("MediaMuxer has not started before frame output")
                            }
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            // Override wall-clock Surface PTS with deterministic monotonic frame PTS
                            bufferInfo.presentationTimeUs = outputFrameIndex * frameDurationUs
                            outputFrameIndex++
                            muxer?.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                        }

                        encoder.releaseOutputBuffer(outputIndex, false)

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        }

        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val dstRect = Rect(0, 0, width, height)
            val total = frames.size

            for ((idx, frameFile) in frames.withIndex()) {
                val bmp = BitmapFactory.decodeFile(frameFile.absolutePath) ?: continue
                try {
                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.WHITE)
                        canvas.drawBitmap(bmp, null, dstRect, drawPaint)
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                } finally {
                    bmp.recycle()
                }
                drainEncoder(endOfStream = false)
                onProgress((idx + 1).toFloat() / total.toFloat())
            }

            drainEncoder(endOfStream = true)
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                inputSurface?.release()
            } catch (_: Exception) {
            }
            if (muxerStarted) {
                try {
                    muxer?.stop()
                } catch (_: Exception) {
                }
            }
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun publishMp4ToMediaStore(sourceMp4: File, fileName: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Jottix")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore video insert returned null")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceMp4).use { input ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Cannot open output stream for $uri")

            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Movies/Jottix/$fileName"
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun readVideoDimensions(firstFrame: File): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(firstFrame.absolutePath, opts)
        val rawW = opts.outWidth.coerceAtLeast(16)
        val rawH = opts.outHeight.coerceAtLeast(16)
        return computeEvenScaledSize(rawW, rawH)
    }

    private fun computeEvenScaledSize(width: Int, height: Int): Pair<Int, Int> {
        val maxEdge = max(width, height).coerceAtLeast(1)
        val scale = (MAX_LONGEST_EDGE.toFloat() / maxEdge.toFloat()).coerceAtMost(1f)
        val scaledW = ((width * scale).roundToInt() and -2).coerceAtLeast(2)
        val scaledH = ((height * scale).roundToInt() and -2).coerceAtLeast(2)
        return scaledW to scaledH
    }

    private fun listSortedFrames(dir: File): List<File> {
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("frame_") && f.name.endsWith(".jpg")
        } ?: return emptyList()
        return files.sortedBy { it.name }
    }

    private fun parseFrameNumber(name: String): Int =
        name.removePrefix("frame_").removeSuffix(".jpg").toIntOrNull() ?: 0

    private fun sanitizeProjectId(projectId: String): String =
        projectId.replace(Regex("[^a-zA-Z0-9._\\-]"), "_").ifEmpty { "default" }

    companion object {
        private const val TIMELAPSE_ROOT_DIR = "timelapse"
        private const val MAX_LONGEST_EDGE = 1280
        private const val JPEG_QUALITY = 85
        private const val MAX_FRAMES = 1200
        private const val MIN_FRAME_INTERVAL_MS = 250L
        private const val DEQUEUE_TIMEOUT_US = 10_000L
    }
}
