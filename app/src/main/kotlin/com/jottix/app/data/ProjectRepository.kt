package com.jottix.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.Environment
import android.provider.MediaStore
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.jottix.app.domain.model.ExportFormat
import com.jottix.app.domain.model.LayerModel
import com.jottix.app.domain.model.ProjectMetadata
import com.jottix.app.domain.model.ProjectSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class LoadedProject(
    val metadata: ProjectMetadata,
    val layerBitmaps: Map<String, Bitmap>,
    val maskBitmaps: Map<String, Bitmap> = emptyMap(),
)

/**
 * Manages native multi-layer `.jottix` ZIP project archives, thumbnail caches, and MediaStore exports.
 *
 * Archive structure:
 * - manifest.json       : ProjectMetadata JSON
 * - thumbnail.png       : Preview image (<= 512px longest edge)
 * - layers/<id>.png     : Lossless ARGB_8888 layer pixel data
 * - masks/<id>.png      : Optional lossless ARGB_8888 layer mask pixel data
 */
class ProjectRepository(
    private val context: Context,
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    private val projectsDir: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    private val thumbnailsDir: File
        get() = File(context.filesDir, "thumbnails").apply { mkdirs() }

    private fun projectFile(projectId: String): File = File(projectsDir, "$projectId.jottix")
    private fun thumbnailFile(projectId: String): File = File(thumbnailsDir, "$projectId.png")

    suspend fun listProjects(): List<ProjectSummary> = withContext(Dispatchers.IO) {
        val files = projectsDir.listFiles { file -> file.isFile && file.name.endsWith(".jottix") }
            ?: return@withContext emptyList()

        files.mapNotNull { file ->
            runCatching {
                ZipFile(file).use { zip ->
                    val manifestEntry = zip.getEntry(MANIFEST_ENTRY) ?: return@use null
                    val json = zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() }
                    val meta = gson.fromJson(json, ProjectMetadata::class.java) ?: return@use null
                    val thumb = thumbnailFile(meta.id)
                    if (!thumb.exists()) {
                        zip.getEntry(THUMBNAIL_ENTRY)?.let { te ->
                            zip.getInputStream(te).use { input ->
                                FileOutputStream(thumb).use { output -> input.copyTo(output) }
                            }
                        }
                    }
                    ProjectSummary(
                        metadata = meta,
                        thumbnailPath = if (thumb.exists()) thumb.absolutePath else null,
                        archiveSizeBytes = file.length(),
                    )
                }
            }.getOrNull()
        }.sortedByDescending { it.metadata.updatedAtEpochMs }
    }

    suspend fun createProject(
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
        backgroundColorArgb: Int,
        backgroundVisible: Boolean,
        defaultLayerName: String = "Layer 1",
    ): ProjectMetadata = withContext(Dispatchers.IO) {
        val firstLayer = LayerModel(name = defaultLayerName)
        val now = System.currentTimeMillis()
        val metadata = ProjectMetadata(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifEmpty { "Untitled" },
            width = width,
            height = height,
            dpi = dpi,
            backgroundColorArgb = backgroundColorArgb,
            backgroundVisible = backgroundVisible,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            layers = listOf(firstLayer),
            activeLayerId = firstLayer.id,
        )

        // Generate initial blank thumbnail reflecting background color
        val thumbBmp = createThumbnailFromColor(width, height, backgroundColorArgb, backgroundVisible)
        writeArchiveAtomically(
            metadata = metadata,
            thumbnailBitmap = thumbBmp,
            layerBitmaps = emptyMap(),
        )
        thumbBmp.recycle()
        metadata
    }

    suspend fun loadProject(projectId: String): LoadedProject? = withContext(Dispatchers.IO) {
        val file = projectFile(projectId)
        if (!file.exists()) return@withContext null

        runCatching {
            ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry(MANIFEST_ENTRY) ?: return@use null
                val json = zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() }
                val meta = gson.fromJson(json, ProjectMetadata::class.java) ?: return@use null

                val bitmaps = LinkedHashMap<String, Bitmap>()
                val maskBitmaps = LinkedHashMap<String, Bitmap>()
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inPremultiplied = true
                }
                for (layer in meta.layers) {
                    zip.getEntry("$LAYERS_DIR/${layer.id}.png")?.let { entry ->
                        zip.getInputStream(entry).use { input ->
                            BitmapFactory.decodeStream(BufferedInputStream(input), null, opts)?.let { bmp ->
                                bitmaps[layer.id] = bmp
                            }
                        }
                    }
                    zip.getEntry("$MASKS_DIR/${layer.id}.png")?.let { maskEntry ->
                        zip.getInputStream(maskEntry).use { input ->
                            BitmapFactory.decodeStream(BufferedInputStream(input), null, opts)?.let { bmp ->
                                maskBitmaps[layer.id] = bmp
                            }
                        }
                    }
                }
                LoadedProject(metadata = meta, layerBitmaps = bitmaps, maskBitmaps = maskBitmaps)
            }
        }.getOrNull()
    }

    suspend fun saveProject(
        metadata: ProjectMetadata,
        compositeBitmap: Bitmap?,
        layerBitmaps: Map<String, Bitmap>,
        maskBitmaps: Map<String, Bitmap> = emptyMap(),
    ): ProjectMetadata = withContext(Dispatchers.IO) {
        val updated = metadata.copy(updatedAtEpochMs = System.currentTimeMillis())
        val thumb = compositeBitmap?.let { scaleForThumbnail(it) }
            ?: createThumbnailFromColor(updated.width, updated.height, updated.backgroundColorArgb, updated.backgroundVisible)

        try {
            writeArchiveAtomically(updated, thumb, layerBitmaps, maskBitmaps)
        } finally {
            thumb.recycle()
            compositeBitmap?.recycle()
            layerBitmaps.values.forEach { it.recycle() }
            maskBitmaps.values.forEach { it.recycle() }
        }
        updated
    }

    suspend fun renameProject(projectId: String, newTitle: String): Boolean = withContext(Dispatchers.IO) {
        val loaded = loadProject(projectId) ?: return@withContext false
        val updated = loaded.metadata.copy(
            title = newTitle.trim().ifEmpty { loaded.metadata.title },
            updatedAtEpochMs = System.currentTimeMillis(),
        )
        val thumbFile = thumbnailFile(projectId)
        val thumbBmp = if (thumbFile.exists()) {
            BitmapFactory.decodeFile(thumbFile.absolutePath)
        } else {
            createThumbnailFromColor(updated.width, updated.height, updated.backgroundColorArgb, updated.backgroundVisible)
        }
        try {
            writeArchiveAtomically(updated, thumbBmp, loaded.layerBitmaps, loaded.maskBitmaps)
        } finally {
            thumbBmp?.recycle()
            loaded.layerBitmaps.values.forEach { it.recycle() }
            loaded.maskBitmaps.values.forEach { it.recycle() }
        }
        true
    }

    suspend fun duplicateProject(projectId: String, copySuffix: String = "Copy"): ProjectMetadata? =
        withContext(Dispatchers.IO) {
            val loaded = loadProject(projectId) ?: return@withContext null
            val newId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val duplicated = loaded.metadata.copy(
                id = newId,
                title = "${loaded.metadata.title} ($copySuffix)",
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            )
            val srcThumb = thumbnailFile(projectId)
            val thumbBmp = if (srcThumb.exists()) {
                BitmapFactory.decodeFile(srcThumb.absolutePath)
            } else {
                createThumbnailFromColor(
                    duplicated.width,
                    duplicated.height,
                    duplicated.backgroundColorArgb,
                    duplicated.backgroundVisible,
                )
            }
            try {
                writeArchiveAtomically(duplicated, thumbBmp, loaded.layerBitmaps, loaded.maskBitmaps)
            } finally {
                thumbBmp?.recycle()
                loaded.layerBitmaps.values.forEach { it.recycle() }
                loaded.maskBitmaps.values.forEach { it.recycle() }
            }
            duplicated
        }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        projectFile(projectId).delete()
        thumbnailFile(projectId).delete()
    }

    /**
     * Exports a flattened Bitmap into device Pictures/Jottix via scoped MediaStore (no permissions required on API 31+).
     */
    suspend fun exportToDeviceGallery(
        bitmap: Bitmap,
        title: String,
        format: ExportFormat,
        quality: Int = 95,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = title.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim().ifEmpty { "Jottix" }
            val fileName = "${safeName}_${System.currentTimeMillis()}.${format.extension}"

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Jottix")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert returned null")

            try {
                // JPEG does not support alpha: flatten over white if needed
                val exportBmp = if (format == ExportFormat.JPEG) {
                    Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also { flat ->
                        val canvas = Canvas(flat)
                        canvas.drawColor(Color.WHITE)
                        canvas.drawBitmap(bitmap, 0f, 0f, null)
                    }
                } else {
                    bitmap
                }

                try {
                    val compressFormat = when (format) {
                        ExportFormat.PNG -> Bitmap.CompressFormat.PNG
                        ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
                        ExportFormat.WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
                    }
                    resolver.openOutputStream(uri)?.use { out ->
                        if (!exportBmp.compress(compressFormat, quality.coerceIn(50, 100), out)) {
                            throw IllegalStateException("Bitmap compression failed")
                        }
                    } ?: throw IllegalStateException("Cannot open output stream for $uri")
                } finally {
                    if (exportBmp !== bitmap) exportBmp.recycle()
                }

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Pictures/Jottix/$fileName"
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }

    private fun writeArchiveAtomically(
        metadata: ProjectMetadata,
        thumbnailBitmap: Bitmap?,
        layerBitmaps: Map<String, Bitmap>,
        maskBitmaps: Map<String, Bitmap> = emptyMap(),
    ) {
        val target = projectFile(metadata.id)
        val tmp = File(projectsDir, "${metadata.id}.jottix.tmp")

        ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { zos ->
            // 1. manifest.json
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zos.write(gson.toJson(metadata).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // 2. thumbnail.png
            if (thumbnailBitmap != null) {
                zos.putNextEntry(ZipEntry(THUMBNAIL_ENTRY))
                thumbnailBitmap.compress(Bitmap.CompressFormat.PNG, 90, zos)
                zos.closeEntry()

                // Update fast cached thumbnail on disk
                val thumbCache = thumbnailFile(metadata.id)
                FileOutputStream(thumbCache).use { fos ->
                    thumbnailBitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
                }
            }

            // 3. layers/<id>.png
            for (layer in metadata.layers) {
                val bmp = layerBitmaps[layer.id] ?: continue
                zos.putNextEntry(ZipEntry("$LAYERS_DIR/${layer.id}.png"))
                bmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
                zos.closeEntry()
            }

            // 4. masks/<id>.png (optional)
            for (layer in metadata.layers) {
                val maskBmp = maskBitmaps[layer.id] ?: continue
                zos.putNextEntry(ZipEntry("$MASKS_DIR/${layer.id}.png"))
                maskBmp.compress(Bitmap.CompressFormat.PNG, 100, zos)
                zos.closeEntry()
            }
        }

        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            FileInputStream(tmp).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            tmp.delete()
        }
    }

    private fun scaleForThumbnail(source: Bitmap): Bitmap {
        val maxEdge = max(source.width, source.height).coerceAtLeast(1)
        val scale = (MAX_THUMBNAIL_EDGE.toFloat() / maxEdge.toFloat()).coerceAtMost(1f)
        val w = (source.width * scale).roundToInt().coerceAtLeast(1)
        val h = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    private fun createThumbnailFromColor(
        width: Int,
        height: Int,
        bgColorArgb: Int,
        bgVisible: Boolean,
    ): Bitmap {
        val maxEdge = max(width, height).coerceAtLeast(1)
        val scale = (MAX_THUMBNAIL_EDGE.toFloat() / maxEdge.toFloat()).coerceAtMost(1f)
        val w = (width * scale).roundToInt().coerceAtLeast(64)
        val h = (height * scale).roundToInt().coerceAtLeast(64)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (bgVisible) bgColorArgb else Color.TRANSPARENT)
        return bmp
    }

    companion object {
        private const val MANIFEST_ENTRY = "manifest.json"
        private const val THUMBNAIL_ENTRY = "thumbnail.png"
        private const val LAYERS_DIR = "layers"
        private const val MASKS_DIR = "masks"
        private const val MAX_THUMBNAIL_EDGE = 512
    }
}
