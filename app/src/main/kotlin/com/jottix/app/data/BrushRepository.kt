package com.jottix.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.jottix.app.domain.model.BrushCategory
import com.jottix.app.domain.model.BrushConfig
import com.jottix.app.domain.model.BrushTipType
import com.jottix.app.domain.model.DefaultBrushes
import com.jottix.app.domain.model.PressureCurve
import java.io.File
import java.util.UUID

/**
 * Persists custom and user-modified brushes to `context.filesDir/brushes.json` via Gson,
 * merging cleanly with [DefaultBrushes.all] so newly added built-in brushes always appear.
 */
class BrushRepository(
    private val storageFile: File,
) {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val ioLock = Any()

    private data class PersistedBrushLibrary(
        val version: Int = SCHEMA_VERSION,
        val brushes: List<BrushConfig> = emptyList(),
    )

    /**
     * Loads saved custom & modified brushes and merges them over [DefaultBrushes.all].
     * Always preserves all built-in brush IDs in canonical order followed by user custom brushes.
     */
    fun load(): List<BrushConfig> = synchronized(ioLock) {
        if (!storageFile.exists()) {
            return@synchronized DefaultBrushes.all
        }
        val savedList = runCatching {
            val json = storageFile.readText(Charsets.UTF_8)
            val parsed = gson.fromJson(json, PersistedBrushLibrary::class.java)
            @Suppress("USELESS_ELVIS")
            parsed?.brushes ?: emptyList()
        }.getOrDefault(emptyList())

        if (savedList.isEmpty()) {
            return@synchronized DefaultBrushes.all
        }

        val defaultsById = DefaultBrushes.all.associateBy { it.id }
        val savedById = LinkedHashMap<String, BrushConfig>()
        for (item in savedList) {
            @Suppress("USELESS_ELVIS")
            val id = item?.id?.takeIf { it.isNotBlank() } ?: continue
            savedById[id] = item
        }

        val merged = ArrayList<BrushConfig>(DefaultBrushes.all.size + savedById.size)
        for (defaultBrush in DefaultBrushes.all) {
            val override = savedById[defaultBrush.id]
            if (override != null) {
                merged.add(sanitize(override, fallback = defaultBrush))
            } else {
                merged.add(defaultBrush)
            }
        }

        for ((id, customRaw) in savedById) {
            if (id !in defaultsById) {
                merged.add(sanitize(customRaw, fallback = null))
            }
        }

        merged
    }

    /**
     * Saves all modified built-in brushes and all custom brushes to `brushes.json` atomically.
     */
    fun save(brushes: List<BrushConfig>) = synchronized(ioLock) {
        val defaultsById = DefaultBrushes.all.associateBy { it.id }
        val toPersist = brushes.mapNotNull { brush ->
            val clean = brush.clamped()
            val defaultMatch = defaultsById[clean.id]
            when {
                defaultMatch == null -> clean.copy(isCustom = true)
                clean.copy(isCustom = false) != defaultMatch.clamped().copy(isCustom = false) ->
                    clean.copy(isCustom = false)
                else -> null
            }
        }

        runCatching {
            storageFile.parentFile?.mkdirs()
            val json = gson.toJson(PersistedBrushLibrary(version = SCHEMA_VERSION, brushes = toPersist))
            val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tempFile.writeText(json, Charsets.UTF_8)
            if (storageFile.exists() && !tempFile.renameTo(storageFile)) {
                storageFile.writeText(json, Charsets.UTF_8)
                tempFile.delete()
            } else if (!storageFile.exists() && !tempFile.renameTo(storageFile)) {
                storageFile.writeText(json, Charsets.UTF_8)
                tempFile.delete()
            }
        }
    }

    /**
     * Creates a new custom duplicate of [source] with a unique ID and `isCustom = true`.
     */
    fun duplicateBrush(source: BrushConfig, copySuffix: String = "Copy"): BrushConfig {
        val suffix = copySuffix.trim().ifEmpty { "Copy" }
        return source.clamped().copy(
            id = "custom_${UUID.randomUUID()}",
            name = "${source.name} ($suffix)",
            isCustom = true,
        )
    }

    /**
     * Returns the built-in default configuration for [brushId], or `null` if it is a custom brush.
     */
    fun defaultFor(brushId: String): BrushConfig? =
        DefaultBrushes.all.firstOrNull { it.id == brushId }

    @Suppress("USELESS_ELVIS")
    private fun sanitize(raw: BrushConfig, fallback: BrushConfig?): BrushConfig {
        val safeName = (raw.name ?: fallback?.name ?: "Custom Brush")
            .trim()
            .ifEmpty { fallback?.name ?: "Custom Brush" }
        val safeCategory = raw.category ?: fallback?.category ?: BrushCategory.PAINTING
        val safeTip = raw.tipType ?: fallback?.tipType ?: BrushTipType.ROUND
        val safeSizeCurve = (raw.pressureSizeCurve ?: fallback?.pressureSizeCurve ?: PressureCurve.LINEAR).normalized()
        val safeOpacityCurve = (raw.pressureOpacityCurve ?: fallback?.pressureOpacityCurve ?: PressureCurve.LINEAR).normalized()
        val safeMinSize = if (raw.minSizePx > 0f) raw.minSizePx else (fallback?.minSizePx ?: 1f)
        val safeMaxSize = if (raw.maxSizePx >= safeMinSize) raw.maxSizePx else (fallback?.maxSizePx ?: 400f)
        val safeGrainScale = if (raw.grainScale > 0f) raw.grainScale else (fallback?.grainScale ?: 1.0f)
        val safeSmudgeStrength = if (raw.smudgeStrength > 0f) raw.smudgeStrength else (fallback?.smudgeStrength ?: 0.7f)
        val safeSmudgePull = if (raw.smudgePull > 0f) raw.smudgePull else (fallback?.smudgePull ?: 0.6f)

        return raw.copy(
            name = safeName,
            category = safeCategory,
            tipType = safeTip,
            isEraser = fallback?.isEraser ?: raw.isEraser,
            isSmudge = fallback?.isSmudge ?: raw.isSmudge,
            minSizePx = safeMinSize,
            maxSizePx = safeMaxSize,
            pressureSizeCurve = safeSizeCurve,
            pressureOpacityCurve = safeOpacityCurve,
            grainScale = safeGrainScale,
            smudgeStrength = safeSmudgeStrength,
            smudgePull = safeSmudgePull,
            isCustom = fallback == null,
        ).clamped()
    }

    companion object {
        const val FILE_NAME = "brushes.json"
        private const val SCHEMA_VERSION = 1
    }
}
