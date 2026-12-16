package com.jottix.app.ui.studio

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jottix.app.R
import com.jottix.app.data.BrushRepository
import com.jottix.app.data.LoadedProject
import com.jottix.app.data.ProjectRepository
import com.jottix.app.data.SettingsRepository
import com.jottix.app.data.psd.PsdCodec
import com.jottix.app.data.timelapse.TimelapseRecorder
import com.jottix.app.domain.guides.DrawingGuideConfig
import com.jottix.app.domain.guides.GuideMode
import com.jottix.app.domain.model.ActiveTool
import com.jottix.app.domain.model.BlendMode
import com.jottix.app.domain.model.BrushConfig
import com.jottix.app.domain.model.DefaultBrushes
import com.jottix.app.domain.model.ExportFormat
import com.jottix.app.domain.model.InputMode
import com.jottix.app.domain.model.LayerModel
import com.jottix.app.domain.model.LayerType
import com.jottix.app.domain.model.ProjectMetadata
import com.jottix.app.domain.model.ProjectSummary
import com.jottix.app.domain.model.StudioSettings
import com.jottix.app.domain.model.ThemeMode
import com.jottix.app.domain.selection.SelectionEngine
import com.jottix.app.domain.selection.SelectionMode
import com.jottix.app.domain.selection.SelectionState
import com.jottix.app.domain.text.TextLayerConfig
import com.jottix.app.domain.text.TextLayerRenderer
import com.jottix.app.domain.transform.LayerTransformState
import com.jottix.app.engine.gl.CanvasTransform
import com.jottix.app.engine.input.EyedropperLoupeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

enum class StudioPopover {
    NONE,
    BRUSHES,
    LAYERS,
    COLOR,
    GUIDES,
}

data class ColorDropState(
    val isDragging: Boolean = false,
    val screenX: Float = 0f,
    val screenY: Float = 0f,
    val targetScreenX: Float = 0f,
    val targetScreenY: Float = 0f,
    val isAdjustingTolerance: Boolean = false,
    val tolerance: Float = 0.15f,
)

data class ColorDropCommit(
    val screenX: Float,
    val screenY: Float,
    val tolerance: Float,
)

data class JottixUiState(
    val projects: List<ProjectSummary> = emptyList(),
    val isLoadingProjects: Boolean = true,
    val activeProject: ProjectMetadata? = null,
    val pendingLoadedProject: LoadedProject? = null,
    val settings: StudioSettings = StudioSettings(),
    val activeTool: ActiveTool = ActiveTool.BRUSH,
    val brushes: List<BrushConfig> = DefaultBrushes.all,
    val activeBrushId: String = DefaultBrushes.studioInk.id,
    val activeEraserId: String = DefaultBrushes.hardEraser.id,
    val activeSmudgeId: String = DefaultBrushes.softBlender.id,
    val selectedColorArgb: Int = 0xFF1A1C20.toInt(),
    val previousColorArgb: Int = 0xFF1A1C20.toInt(),
    val transform: CanvasTransform = CanvasTransform(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val activePopover: StudioPopover = StudioPopover.NONE,
    val guideConfig: DrawingGuideConfig = DrawingGuideConfig(),
    val isEditingGuides: Boolean = false,
    val collapsedGroupIds: Set<String> = emptySet(),
    val editingMaskLayerId: String? = null,
    val layerThumbnails: Map<String, Bitmap> = emptyMap(),
    val maskThumbnails: Map<String, Bitmap> = emptyMap(),
    val canvasPreviewBitmap: Bitmap? = null,
    val referenceImageBitmap: Bitmap? = null,
    val isZenMode: Boolean = false,
    val quickMenuPosition: Offset? = null,
    val eyedropperLoupe: EyedropperLoupeState = EyedropperLoupeState(),
    val colorDropState: ColorDropState = ColorDropState(),
    val selectionState: SelectionState = SelectionState(),
    val liveSelectionDragPoints: List<Pair<Float, Float>> = emptyList(),
    val liveSelectionDragStart: Pair<Float, Float>? = null,
    val liveSelectionDragCurrent: Pair<Float, Float>? = null,
    val transformState: LayerTransformState = LayerTransformState(),
    val isFiltersSheetOpen: Boolean = false,
    val filterTab: FilterTab = FilterTab.HSB,
    val filterParams: FilterPreviewParams = FilterPreviewParams(),
    val liquifyParams: LiquifyParams = LiquifyParams(),
    val pendingTextConfig: TextLayerConfig? = null,
    val isImportingPsd: Boolean = false,
    val timelapseFrameCount: Int = 0,
    val isExportingTimelapse: Boolean = false,
    val timelapseExportProgress: Float = 0f,
    val showExportDialog: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val isSaving: Boolean = false,
    val isExporting: Boolean = false,
    val hasUnsavedChanges: Boolean = false,
    val statusMessage: String? = null,
) {
    val activeBrush: BrushConfig
        get() = brushes.firstOrNull { it.id == activeBrushId } ?: DefaultBrushes.studioInk

    val activeEraser: BrushConfig
        get() = brushes.firstOrNull { it.id == activeEraserId } ?: DefaultBrushes.hardEraser

    val activeSmudge: BrushConfig
        get() = brushes.firstOrNull { it.id == activeSmudgeId } ?: DefaultBrushes.softBlender

    val currentToolBrush: BrushConfig
        get() = when (activeTool) {
            ActiveTool.ERASER -> activeEraser
            ActiveTool.SMUDGE -> activeSmudge
            else -> activeBrush
        }

    val activeLayer: LayerModel?
        get() = activeProject?.let { p -> p.layers.firstOrNull { it.id == p.activeLayerId } }

    val referenceLayerId: String?
        get() = activeProject?.layers?.firstOrNull {
            it.isReference && it.isVisible && it.type != LayerType.GROUP
        }?.id

    val canMergeActiveLayerDown: Boolean
        get() {
            val project = activeProject ?: return false
            val idx = project.layers.indexOfFirst { it.id == project.activeLayerId }
            if (idx <= 0) return false
            val active = project.layers[idx]
            if (active.type == LayerType.GROUP) return false
            return (0 until idx).any { project.layers[it].type != LayerType.GROUP }
        }
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val projectRepo = ProjectRepository(application)
    private val settingsRepo = SettingsRepository(application)
    private val brushRepo = BrushRepository(application)
    private val timelapseRecorder = TimelapseRecorder(application)

    private val initialSettings = settingsRepo.load()
    private val initialBrushes = brushRepo.load()

    private val _uiState = MutableStateFlow(
        JottixUiState(
            settings = initialSettings,
            brushes = initialBrushes,
            guideConfig = DrawingGuideConfig(quickShapeEnabled = initialSettings.quickShapeEnabled),
        ),
    )
    val uiState: StateFlow<JottixUiState> = _uiState.asStateFlow()

    private var autoSaveJob: Job? = null
    private var brushSaveJob: Job? = null
    private var statusClearJob: Job? = null
    private var colorDropHoldJob: Job? = null
    private var timelapseCaptureJob: Job? = null

    private var activeSelectionMask: ByteArray? = null
    private var eyedropperSessionPrevColor: Int? = null
    private var colorDropHoldAnchor = Offset.Zero
    private var colorDropToleranceAnchorX = 0f
    private var colorDropToleranceAnchorValue = 0.15f

    /**
     * Registered by StudioScreen while active so the ViewModel can request GPU snapshot capture
     * including optional layer masks for native `.jottix` ZIP saving.
     */
    var snapshotRequester: (
        (
            includeLayers: Boolean,
            includeBackground: Boolean,
            onDone: (Bitmap?, Map<String, Bitmap>, Map<String, Bitmap>) -> Unit,
        ) -> Unit
    )? = null

    /**
     * Registered by StudioScreen so [importPhotoAsLayer] can upload the decoded bitmap directly
     * to the newly created GPU layer texture.
     */
    var photoImportHandler: ((layerId: String, bitmap: Bitmap) -> Unit)? = null

    init {
        refreshProjects()
    }

    override fun onCleared() {
        super.onCleared()
        brushSaveJob?.cancel()
        colorDropHoldJob?.cancel()
        brushRepo.save(_uiState.value.brushes)
    }

    // -------------------------------------------------------------------------
    // Gallery Actions
    // -------------------------------------------------------------------------

    fun refreshProjects() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProjects = true) }
            val list = projectRepo.listProjects()
            _uiState.update { it.copy(projects = list, isLoadingProjects = false) }
        }
    }

    fun createAndOpenProject(
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
        bgColorArgb: Int,
        bgVisible: Boolean,
    ) {
        viewModelScope.launch {
            val layerName = getApplication<Application>().getString(R.string.default_layer_name, 1)
            val created = projectRepo.createProject(
                title = title,
                width = width,
                height = height,
                dpi = dpi,
                backgroundColorArgb = bgColorArgb,
                backgroundVisible = bgVisible,
                defaultLayerName = layerName,
            )
            _uiState.update {
                it.copy(
                    activeProject = created,
                    pendingLoadedProject = LoadedProject(created, emptyMap(), emptyMap()),
                    activeTool = ActiveTool.BRUSH,
                    activePopover = StudioPopover.NONE,
                    isEditingGuides = false,
                    collapsedGroupIds = emptySet(),
                    editingMaskLayerId = null,
                    layerThumbnails = emptyMap(),
                    maskThumbnails = emptyMap(),
                    canvasPreviewBitmap = null,
                    isZenMode = false,
                    quickMenuPosition = null,
                    eyedropperLoupe = EyedropperLoupeState(),
                    colorDropState = ColorDropState(),
                    selectionState = SelectionState(),
                    liveSelectionDragPoints = emptyList(),
                    liveSelectionDragStart = null,
                    liveSelectionDragCurrent = null,
                    transformState = LayerTransformState(),
                    isFiltersSheetOpen = false,
                    filterParams = FilterPreviewParams(),
                    pendingTextConfig = null,
                    timelapseFrameCount = 0,
                    canUndo = false,
                    canRedo = false,
                    hasUnsavedChanges = false,
                )
            }
            activeSelectionMask = null
            refreshProjects()
        }
    }

    fun openProject(projectId: String) {
        viewModelScope.launch {
            val loaded = projectRepo.loadProject(projectId) ?: return@launch
            val frames = withContext(Dispatchers.IO) { timelapseRecorder.getFrameCount(projectId) }
            activeSelectionMask = null
            _uiState.update {
                it.copy(
                    activeProject = loaded.metadata,
                    pendingLoadedProject = loaded,
                    activeTool = ActiveTool.BRUSH,
                    activePopover = StudioPopover.NONE,
                    isEditingGuides = false,
                    collapsedGroupIds = emptySet(),
                    editingMaskLayerId = null,
                    layerThumbnails = emptyMap(),
                    maskThumbnails = emptyMap(),
                    canvasPreviewBitmap = null,
                    isZenMode = false,
                    quickMenuPosition = null,
                    eyedropperLoupe = EyedropperLoupeState(),
                    colorDropState = ColorDropState(),
                    selectionState = SelectionState(),
                    liveSelectionDragPoints = emptyList(),
                    liveSelectionDragStart = null,
                    liveSelectionDragCurrent = null,
                    transformState = LayerTransformState(),
                    isFiltersSheetOpen = false,
                    filterParams = FilterPreviewParams(),
                    pendingTextConfig = null,
                    timelapseFrameCount = frames,
                    canUndo = false,
                    canRedo = false,
                    hasUnsavedChanges = false,
                )
            }
        }
    }

    fun markPendingProjectLoaded() {
        _uiState.update { it.copy(pendingLoadedProject = null) }
    }

    fun renameProject(projectId: String, newTitle: String) {
        viewModelScope.launch {
            projectRepo.renameProject(projectId, newTitle)
            refreshProjects()
        }
    }

    fun duplicateProject(projectId: String) {
        viewModelScope.launch {
            val suffix = getApplication<Application>().getString(R.string.copy_suffix)
            projectRepo.duplicateProject(projectId, suffix)
            refreshProjects()
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectRepo.deleteProject(projectId)
            withContext(Dispatchers.IO) { timelapseRecorder.clearTimelapse(projectId) }
            refreshProjects()
        }
    }

    fun importPsdFromUri(uri: Uri) {
        if (_uiState.value.isImportingPsd) return
        _uiState.update { it.copy(isImportingPsd = true) }
        viewModelScope.launch {
            val importedId = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val rawTitle = queryDisplayName(uri)
                        ?.removeSuffix(".psd")
                        ?.removeSuffix(".PSD")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: getApplication<Application>().getString(R.string.untitled_artwork)

                    val doc = resolver.openInputStream(uri)?.use { stream ->
                        PsdCodec.readPsd(stream)
                    } ?: return@runCatching null

                    val now = System.currentTimeMillis()
                    val layerModels = ArrayList<LayerModel>()
                    val layerBitmaps = LinkedHashMap<String, Bitmap>()

                    if (doc.layers.isNotEmpty()) {
                        for (psdLayer in doc.layers) {
                            val id = UUID.randomUUID().toString()
                            layerModels.add(
                                LayerModel(
                                    id = id,
                                    name = psdLayer.name.ifBlank { "Layer ${layerModels.size + 1}" },
                                    type = LayerType.RASTER,
                                    opacity = psdLayer.opacity.coerceIn(0f, 1f),
                                    blendMode = psdLayer.blendMode,
                                    isVisible = psdLayer.isVisible,
                                ),
                            )
                            layerBitmaps[id] = psdLayer.bitmap
                        }
                    } else {
                        val id = UUID.randomUUID().toString()
                        layerModels.add(
                            LayerModel(
                                id = id,
                                name = getApplication<Application>().getString(R.string.default_layer_name, 1),
                                type = LayerType.RASTER,
                            ),
                        )
                        doc.compositeBitmap?.let { comp ->
                            layerBitmaps[id] = comp.copy(Bitmap.Config.ARGB_8888, false)
                        }
                    }

                    val metadata = ProjectMetadata(
                        id = UUID.randomUUID().toString(),
                        title = rawTitle,
                        width = doc.width.coerceIn(64, 4096),
                        height = doc.height.coerceIn(64, 4096),
                        dpi = doc.dpi.coerceIn(72, 600),
                        backgroundColorArgb = AndroidColor.WHITE,
                        backgroundVisible = true,
                        createdAtEpochMs = now,
                        updatedAtEpochMs = now,
                        layers = layerModels,
                        activeLayerId = layerModels.last().id,
                    )
                    projectRepo.saveProject(metadata, doc.compositeBitmap, layerBitmaps, emptyMap())
                    Pair(metadata.id, rawTitle)
                }.getOrNull()
            }

            _uiState.update { it.copy(isImportingPsd = false) }
            if (importedId != null) {
                refreshProjects()
                openProject(importedId.first)
                showStatus(getApplication<Application>().getString(R.string.psd_import_success, importedId.second))
            } else {
                showStatus(getApplication<Application>().getString(R.string.psd_import_failed))
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            val resolver = getApplication<Application>().contentResolver
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    fun closeStudioAndSave() {
        if (_uiState.value.isSaving) return
        autoSaveJob?.cancel()
        colorDropHoldJob?.cancel()
        flushPendingBrushSave()

        val project = _uiState.value.activeProject
        val requester = snapshotRequester
        if (project != null && requester != null && _uiState.value.hasUnsavedChanges) {
            _uiState.update { it.copy(isSaving = true) }
            requester(true, project.backgroundVisible) { comp, layerBmps, maskBmps ->
                viewModelScope.launch {
                    projectRepo.saveProject(project, comp, layerBmps, maskBmps)
                    clearActiveStudioSession()
                    refreshProjects()
                }
            }
        } else {
            clearActiveStudioSession()
            refreshProjects()
        }
    }

    private fun clearActiveStudioSession() {
        timelapseCaptureJob?.cancel()
        activeSelectionMask = null
        eyedropperSessionPrevColor = null
        _uiState.update {
            it.copy(
                activeProject = null,
                pendingLoadedProject = null,
                activeTool = ActiveTool.BRUSH,
                activePopover = StudioPopover.NONE,
                isEditingGuides = false,
                collapsedGroupIds = emptySet(),
                editingMaskLayerId = null,
                layerThumbnails = emptyMap(),
                maskThumbnails = emptyMap(),
                canvasPreviewBitmap = null,
                referenceImageBitmap = null,
                isZenMode = false,
                quickMenuPosition = null,
                eyedropperLoupe = EyedropperLoupeState(),
                colorDropState = ColorDropState(),
                selectionState = SelectionState(),
                liveSelectionDragPoints = emptyList(),
                liveSelectionDragStart = null,
                liveSelectionDragCurrent = null,
                transformState = LayerTransformState(),
                isFiltersSheetOpen = false,
                filterParams = FilterPreviewParams(),
                pendingTextConfig = null,
                timelapseFrameCount = 0,
                isSaving = false,
                hasUnsavedChanges = false,
            )
        }
    }

    fun saveNowIfDirty(silent: Boolean = false) {
        autoSaveJob?.cancel()
        flushPendingBrushSave()
        val project = _uiState.value.activeProject ?: return
        val requester = snapshotRequester ?: return
        if (!_uiState.value.hasUnsavedChanges && silent) return

        _uiState.update { it.copy(isSaving = true) }
        requester(true, project.backgroundVisible) { comp, layerBmps, maskBmps ->
            viewModelScope.launch {
                val updated = projectRepo.saveProject(project, comp, layerBmps, maskBmps)
                _uiState.update { state ->
                    state.copy(
                        activeProject = if (state.activeProject?.id == updated.id) updated else state.activeProject,
                        isSaving = false,
                        hasUnsavedChanges = false,
                    )
                }
                if (!silent) {
                    showStatus(getApplication<Application>().getString(R.string.status_saved))
                }
            }
        }
    }

    fun notifyCanvasModified() {
        _uiState.update { it.copy(hasUnsavedChanges = true) }
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(AUTO_SAVE_DELAY_MS)
            saveNowIfDirty(silent = true)
        }

        if (_uiState.value.settings.timelapseEnabled) {
            timelapseCaptureJob?.cancel()
            timelapseCaptureJob = viewModelScope.launch {
                delay(TIMELAPSE_CAPTURE_DEBOUNCE_MS)
                val project = _uiState.value.activeProject ?: return@launch
                val requester = snapshotRequester ?: return@launch
                requester(false, project.backgroundVisible) { comp, _, _ ->
                    if (comp != null) {
                        viewModelScope.launch {
                            val count = withContext(Dispatchers.IO) {
                                try {
                                    timelapseRecorder.appendFrame(project.id, comp)
                                    timelapseRecorder.getFrameCount(project.id)
                                } finally {
                                    if (!comp.isRecycled) comp.recycle()
                                }
                            }
                            if (_uiState.value.activeProject?.id == project.id) {
                                _uiState.update { it.copy(timelapseFrameCount = count) }
                            }
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Export (PNG / JPG / WebP / PSD / Timelapse MP4)
    // -------------------------------------------------------------------------

    fun exportProject(format: ExportFormat, includeBackground: Boolean, quality: Int) {
        val project = _uiState.value.activeProject ?: return
        val requester = snapshotRequester ?: return
        _uiState.update { it.copy(isExporting = true, showExportDialog = false) }

        requester(false, includeBackground && project.backgroundVisible) { comp, _, _ ->
            viewModelScope.launch {
                if (comp == null) {
                    _uiState.update { it.copy(isExporting = false) }
                    showStatus(getApplication<Application>().getString(R.string.export_failed))
                    return@launch
                }
                val result = projectRepo.exportToDeviceGallery(comp, project.title, format, quality)
                if (!comp.isRecycled) comp.recycle()
                _uiState.update { it.copy(isExporting = false) }
                result.onSuccess { path ->
                    showStatus(getApplication<Application>().getString(R.string.export_success, path))
                }.onFailure {
                    showStatus(getApplication<Application>().getString(R.string.export_failed))
                }
            }
        }
    }

    fun exportPsdToUri(uri: Uri) {
        val project = _uiState.value.activeProject ?: return
        val requester = snapshotRequester ?: return
        _uiState.update { it.copy(isExporting = true, showExportDialog = false) }

        requester(true, project.backgroundVisible) { comp, layerBmps, maskBmps ->
            viewModelScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        if (comp == null) return@withContext false
                        val resolver = getApplication<Application>().contentResolver
                        resolver.openOutputStream(uri)?.use { out ->
                            PsdCodec.writePsd(out, project, layerBmps, comp)
                        } ?: return@withContext false
                        true
                    } catch (_: Throwable) {
                        false
                    } finally {
                        if (comp != null && !comp.isRecycled) comp.recycle()
                        layerBmps.values.forEach { if (!it.isRecycled) it.recycle() }
                        maskBmps.values.forEach { if (!it.isRecycled) it.recycle() }
                    }
                }
                _uiState.update { it.copy(isExporting = false) }
                if (ok) {
                    showStatus(getApplication<Application>().getString(R.string.export_success, "${project.title}.psd"))
                } else {
                    showStatus(getApplication<Application>().getString(R.string.export_failed))
                }
            }
        }
    }

    fun exportTimelapseMp4() {
        val project = _uiState.value.activeProject ?: return
        if (_uiState.value.isExportingTimelapse) return
        if (_uiState.value.timelapseFrameCount <= 0) {
            showStatus(getApplication<Application>().getString(R.string.timelapse_no_frames))
            return
        }
        _uiState.update {
            it.copy(
                showExportDialog = false,
                isExportingTimelapse = true,
                timelapseExportProgress = 0f,
            )
        }
        viewModelScope.launch {
            val result = timelapseRecorder.exportMp4ToGallery(
                projectId = project.id,
                title = project.title,
                fps = 24,
                onProgress = { p ->
                    _uiState.update { it.copy(timelapseExportProgress = p.coerceIn(0f, 1f)) }
                },
            )
            _uiState.update { it.copy(isExportingTimelapse = false, timelapseExportProgress = 0f) }
            result.onSuccess { path ->
                showStatus(getApplication<Application>().getString(R.string.timelapse_export_success, path))
            }.onFailure {
                showStatus(getApplication<Application>().getString(R.string.timelapse_export_failed))
            }
        }
    }

    fun clearTimelapse() {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { timelapseRecorder.clearTimelapse(project.id) }
            _uiState.update { it.copy(timelapseFrameCount = 0) }
            showStatus(getApplication<Application>().getString(R.string.status_timelapse_cleared))
        }
    }

    // -------------------------------------------------------------------------
    // Tool, Brush Studio, Persistence & Color State
    // -------------------------------------------------------------------------

    fun selectTool(tool: ActiveTool) {
        _uiState.update { state ->
            val supportsBrushPopover =
                tool == ActiveTool.BRUSH || tool == ActiveTool.ERASER || tool == ActiveTool.SMUDGE
            val nextPopover = if (supportsBrushPopover && state.activeTool == tool) {
                if (state.activePopover == StudioPopover.BRUSHES) StudioPopover.NONE else StudioPopover.BRUSHES
            } else {
                StudioPopover.NONE
            }
            state.copy(
                activeTool = tool,
                activePopover = nextPopover,
                quickMenuPosition = null,
            )
        }
    }

    fun selectBrush(brushId: String) {
        _uiState.update { state ->
            val target = state.brushes.firstOrNull { it.id == brushId } ?: return@update state
            when {
                target.isEraser -> state.copy(activeEraserId = target.id, activeTool = ActiveTool.ERASER)
                target.isSmudge -> state.copy(activeSmudgeId = target.id, activeTool = ActiveTool.SMUDGE)
                else -> state.copy(activeBrushId = target.id, activeTool = ActiveTool.BRUSH)
            }
        }
    }

    fun updateCurrentBrush(transformBrush: (BrushConfig) -> BrushConfig) {
        var updatedSnapshot: List<BrushConfig>? = null
        _uiState.update { state ->
            val targetId = when (state.activeTool) {
                ActiveTool.ERASER -> state.activeEraserId
                ActiveTool.SMUDGE -> state.activeSmudgeId
                else -> state.activeBrushId
            }
            val updatedList = state.brushes.map { b ->
                if (b.id == targetId) transformBrush(b).clamped() else b
            }
            updatedSnapshot = updatedList
            state.copy(brushes = updatedList)
        }
        updatedSnapshot?.let { scheduleBrushSave(it) }
    }

    fun resetCurrentBrush() {
        var didReset = false
        var snapshot: List<BrushConfig>? = null
        _uiState.update { state ->
            val targetId = when (state.activeTool) {
                ActiveTool.ERASER -> state.activeEraserId
                ActiveTool.SMUDGE -> state.activeSmudgeId
                else -> state.activeBrushId
            }
            val defaultBrush = brushRepo.defaultFor(targetId) ?: return@update state
            didReset = true
            val updated = state.brushes.map { if (it.id == targetId) defaultBrush else it }
            snapshot = updated
            state.copy(brushes = updated)
        }
        val updatedBrushes = snapshot
        if (didReset && updatedBrushes != null) {
            saveBrushesNow(updatedBrushes)
            showStatus(getApplication<Application>().getString(R.string.status_brush_reset))
        }
    }

    fun duplicateBrush(brushId: String) {
        val copySuffix = getApplication<Application>().getString(R.string.copy_suffix)
        var snapshot: List<BrushConfig>? = null
        _uiState.update { state ->
            val idx = state.brushes.indexOfFirst { it.id == brushId }
            if (idx < 0) return@update state
            val source = state.brushes[idx]
            val copy = brushRepo.duplicateBrush(source, copySuffix)
            val mutable = state.brushes.toMutableList()
            mutable.add(idx + 1, copy)
            snapshot = mutable
            when {
                copy.isEraser -> state.copy(
                    brushes = mutable,
                    activeEraserId = copy.id,
                    activeTool = ActiveTool.ERASER,
                )
                copy.isSmudge -> state.copy(
                    brushes = mutable,
                    activeSmudgeId = copy.id,
                    activeTool = ActiveTool.SMUDGE,
                )
                else -> state.copy(
                    brushes = mutable,
                    activeBrushId = copy.id,
                    activeTool = ActiveTool.BRUSH,
                )
            }
        }
        val updatedBrushes = snapshot
        if (updatedBrushes != null) {
            saveBrushesNow(updatedBrushes)
            showStatus(getApplication<Application>().getString(R.string.status_brush_duplicated))
        }
    }

    fun deleteBrush(brushId: String) {
        var didDelete = false
        var snapshot: List<BrushConfig>? = null
        _uiState.update { state ->
            val target = state.brushes.firstOrNull { it.id == brushId } ?: return@update state
            if (!target.isCustom) return@update state
            val remaining = state.brushes.filterNot { it.id == brushId }
            didDelete = true
            snapshot = remaining
            val nextBrushId = if (state.activeBrushId == brushId) {
                remaining.firstOrNull { !it.isEraser && !it.isSmudge }?.id ?: DefaultBrushes.studioInk.id
            } else {
                state.activeBrushId
            }
            val nextEraserId = if (state.activeEraserId == brushId) {
                remaining.firstOrNull { it.isEraser }?.id ?: DefaultBrushes.hardEraser.id
            } else {
                state.activeEraserId
            }
            val nextSmudgeId = if (state.activeSmudgeId == brushId) {
                remaining.firstOrNull { it.isSmudge }?.id ?: DefaultBrushes.softBlender.id
            } else {
                state.activeSmudgeId
            }
            state.copy(
                brushes = remaining,
                activeBrushId = nextBrushId,
                activeEraserId = nextEraserId,
                activeSmudgeId = nextSmudgeId,
            )
        }
        val updatedBrushes = snapshot
        if (didDelete && updatedBrushes != null) {
            saveBrushesNow(updatedBrushes)
            showStatus(getApplication<Application>().getString(R.string.status_brush_deleted))
        }
    }

    private fun scheduleBrushSave(brushes: List<BrushConfig>) {
        brushSaveJob?.cancel()
        brushSaveJob = viewModelScope.launch {
            delay(BRUSH_SAVE_DEBOUNCE_MS)
            withContext(Dispatchers.IO) {
                brushRepo.save(brushes)
            }
        }
    }

    private fun saveBrushesNow(brushes: List<BrushConfig>) {
        brushSaveJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            brushRepo.save(brushes)
        }
    }

    private fun flushPendingBrushSave() {
        if (brushSaveJob?.isActive == true) {
            brushSaveJob?.cancel()
            val snapshot = _uiState.value.brushes
            viewModelScope.launch(Dispatchers.IO) {
                brushRepo.save(snapshot)
            }
        }
    }

    fun selectColor(argb: Int, commitToRecents: Boolean = true) {
        val opaque = AndroidColor.rgb(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
        _uiState.update { state ->
            val updatedSettings = if (commitToRecents) {
                val recents = (listOf(opaque) + state.settings.recentColors.filter { it != opaque }).take(12)
                state.settings.copy(recentColors = recents).also { settingsRepo.save(it) }
            } else {
                state.settings
            }
            state.copy(
                previousColorArgb = if (state.selectedColorArgb != opaque) state.selectedColorArgb else state.previousColorArgb,
                selectedColorArgb = opaque,
                settings = updatedSettings,
            )
        }
    }

    fun onEyedropperLoupeChanged(loupeState: EyedropperLoupeState) {
        _uiState.update { state ->
            val wasVisible = state.eyedropperLoupe.visible
            when {
                !wasVisible && loupeState.visible -> {
                    // Snapshot original color so bottom half of split loupe stays anchored during drag
                    eyedropperSessionPrevColor = state.selectedColorArgb
                    state.copy(
                        eyedropperLoupe = loupeState,
                        previousColorArgb = state.selectedColorArgb,
                    )
                }

                wasVisible && !loupeState.visible -> {
                    val finalColor = state.selectedColorArgb
                    val sessionPrev = eyedropperSessionPrevColor ?: state.previousColorArgb
                    eyedropperSessionPrevColor = null
                    val recents = (listOf(finalColor) + state.settings.recentColors.filter { it != finalColor }).take(12)
                    val updatedSettings = state.settings.copy(recentColors = recents).also { settingsRepo.save(it) }
                    val nextTool = if (state.activeTool == ActiveTool.EYEDROPPER) ActiveTool.BRUSH else state.activeTool
                    state.copy(
                        eyedropperLoupe = EyedropperLoupeState(visible = false),
                        previousColorArgb = sessionPrev,
                        settings = updatedSettings,
                        activeTool = nextTool,
                    )
                }

                else -> state.copy(eyedropperLoupe = loupeState)
            }
        }
    }

    fun onEyedropperSampled(argb: Int) {
        val opaque = AndroidColor.rgb(AndroidColor.red(argb), AndroidColor.green(argb), AndroidColor.blue(argb))
        val state = _uiState.value
        if (state.eyedropperLoupe.visible) {
            // Live scrub: update sampled color while preserving session's comparison color
            _uiState.update { current ->
                current.copy(
                    selectedColorArgb = opaque,
                    previousColorArgb = eyedropperSessionPrevColor ?: current.previousColorArgb,
                )
            }
        } else {
            selectColor(opaque, commitToRecents = true)
            if (_uiState.value.activeTool == ActiveTool.EYEDROPPER) {
                _uiState.update { it.copy(activeTool = ActiveTool.BRUSH) }
            }
        }
    }

    // -------------------------------------------------------------------------
    // ColorDrop Drag-to-Fill UX
    // -------------------------------------------------------------------------

    fun startColorDrop(canvasLocalOffset: Offset) {
        colorDropHoldJob?.cancel()
        val initialTol = _uiState.value.settings.fillTolerance.coerceIn(0.01f, 0.85f)
        colorDropHoldAnchor = canvasLocalOffset
        _uiState.update {
            it.copy(
                activePopover = StudioPopover.NONE,
                quickMenuPosition = null,
                colorDropState = ColorDropState(
                    isDragging = true,
                    screenX = canvasLocalOffset.x,
                    screenY = canvasLocalOffset.y,
                    targetScreenX = canvasLocalOffset.x,
                    targetScreenY = canvasLocalOffset.y,
                    isAdjustingTolerance = false,
                    tolerance = initialTol,
                ),
            )
        }
    }

    fun moveColorDrop(
        canvasLocalOffset: Offset,
        toolbarClearancePx: Float,
        onToleranceModeActivated: () -> Unit,
    ) {
        val cur = _uiState.value.colorDropState
        if (!cur.isDragging) return

        if (cur.isAdjustingTolerance) {
            val deltaX = canvasLocalOffset.x - colorDropToleranceAnchorX
            val nextTolerance = (colorDropToleranceAnchorValue + deltaX / 440f).coerceIn(0.01f, 0.85f)
            _uiState.update {
                it.copy(
                    colorDropState = it.colorDropState.copy(
                        screenX = canvasLocalOffset.x,
                        screenY = canvasLocalOffset.y,
                        tolerance = nextTolerance,
                    ),
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                colorDropState = it.colorDropState.copy(
                    screenX = canvasLocalOffset.x,
                    screenY = canvasLocalOffset.y,
                    targetScreenX = canvasLocalOffset.x,
                    targetScreenY = canvasLocalOffset.y,
                ),
            )
        }

        // Only arm hold-to-adjust-threshold once the bubble is dragged onto the canvas below the top bar
        if (canvasLocalOffset.y <= toolbarClearancePx) {
            colorDropHoldJob?.cancel()
            colorDropHoldAnchor = canvasLocalOffset
            return
        }

        val drift = hypot(
            canvasLocalOffset.x - colorDropHoldAnchor.x,
            canvasLocalOffset.y - colorDropHoldAnchor.y,
        )
        if (drift > COLOR_DROP_HOLD_SLOP_PX || colorDropHoldJob == null || colorDropHoldJob?.isActive != true) {
            colorDropHoldAnchor = canvasLocalOffset
            colorDropHoldJob?.cancel()
            colorDropHoldJob = viewModelScope.launch {
                delay(COLOR_DROP_HOLD_MS)
                val latest = _uiState.value.colorDropState
                if (latest.isDragging && !latest.isAdjustingTolerance) {
                    colorDropToleranceAnchorX = latest.screenX
                    colorDropToleranceAnchorValue = latest.tolerance
                    _uiState.update {
                        it.copy(
                            colorDropState = it.colorDropState.copy(isAdjustingTolerance = true),
                        )
                    }
                    onToleranceModeActivated()
                }
            }
        }
    }

    fun finishColorDrop(
        canvasLocalOffset: Offset,
        toolbarClearancePx: Float,
    ): ColorDropCommit? {
        colorDropHoldJob?.cancel()
        val cur = _uiState.value.colorDropState
        _uiState.update { it.copy(colorDropState = ColorDropState()) }
        if (!cur.isDragging) return null

        val dropX = if (cur.isAdjustingTolerance) cur.targetScreenX else canvasLocalOffset.x
        val dropY = if (cur.isAdjustingTolerance) cur.targetScreenY else canvasLocalOffset.y
        if (dropY <= toolbarClearancePx) return null

        val finalTolerance = cur.tolerance.coerceIn(0.01f, 0.85f)
        if (finalTolerance != _uiState.value.settings.fillTolerance) {
            updateSettings { it.copy(fillTolerance = finalTolerance) }
        }
        return ColorDropCommit(
            screenX = dropX,
            screenY = dropY,
            tolerance = finalTolerance,
        )
    }

    fun cancelColorDrop() {
        colorDropHoldJob?.cancel()
        _uiState.update { it.copy(colorDropState = ColorDropState()) }
    }

    // -------------------------------------------------------------------------
    // Drawing Guides & QuickShape
    // -------------------------------------------------------------------------

    fun updateGuideConfig(config: DrawingGuideConfig) {
        val clamped = config.clamped()
        _uiState.update { state ->
            val updatedSettings = if (clamped.quickShapeEnabled != state.settings.quickShapeEnabled) {
                state.settings.copy(quickShapeEnabled = clamped.quickShapeEnabled).also { settingsRepo.save(it) }
            } else {
                state.settings
            }
            state.copy(
                guideConfig = clamped,
                settings = updatedSettings,
                isEditingGuides = if (clamped.mode == GuideMode.NONE) false else state.isEditingGuides,
            )
        }
    }

    fun setQuickShapeEnabled(enabled: Boolean) {
        _uiState.update { state ->
            val updatedSettings = state.settings.copy(quickShapeEnabled = enabled).also { settingsRepo.save(it) }
            state.copy(
                settings = updatedSettings,
                guideConfig = state.guideConfig.copy(quickShapeEnabled = enabled),
            )
        }
    }

    fun toggleEditingGuides() {
        _uiState.update { state ->
            if (state.guideConfig.mode == GuideMode.NONE) {
                state.copy(isEditingGuides = false)
            } else {
                val nextEditing = !state.isEditingGuides
                state.copy(
                    isEditingGuides = nextEditing,
                    activePopover = if (nextEditing) StudioPopover.NONE else state.activePopover,
                )
            }
        }
    }

    fun setEditingGuides(editing: Boolean) {
        _uiState.update { state ->
            state.copy(
                isEditingGuides = editing && state.guideConfig.mode != GuideMode.NONE,
                activePopover = if (editing) StudioPopover.NONE else state.activePopover,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Pro Layer Management
    // -------------------------------------------------------------------------

    fun selectLayer(layerId: String) {
        mutateProject(markDirty = false) { project ->
            if (project.layers.any { it.id == layerId }) {
                project.copy(activeLayerId = layerId)
            } else {
                project
            }
        }
        _uiState.update { state ->
            if (state.editingMaskLayerId != null && state.editingMaskLayerId != layerId) {
                state.copy(editingMaskLayerId = null)
            } else {
                state
            }
        }
    }

    fun addLayer(customName: String? = null): LayerModel? {
        val project = _uiState.value.activeProject ?: return null
        val rasterCount = project.layers.count { it.type != LayerType.GROUP }
        val name = customName?.takeIf { it.isNotBlank() }
            ?: getApplication<Application>().getString(R.string.default_layer_name, rasterCount + 1)

        val activeIdx = project.layers.indexOfFirst { it.id == project.activeLayerId }
        val activeLayer = project.layers.getOrNull(activeIdx)
        val inheritedGroupId = when {
            activeLayer == null -> null
            activeLayer.type == LayerType.GROUP -> activeLayer.id
            else -> activeLayer.parentGroupId
        }

        val newLayer = LayerModel(
            id = UUID.randomUUID().toString(),
            name = name,
            type = LayerType.RASTER,
            parentGroupId = inheritedGroupId,
        )

        mutateProject { p ->
            val mutable = p.layers.toMutableList()
            val curIdx = mutable.indexOfFirst { it.id == p.activeLayerId }
            val insertIdx = when {
                curIdx < 0 -> mutable.size
                // Insert right below the group header in bottom-to-top order (so visually under it)
                mutable[curIdx].type == LayerType.GROUP -> curIdx
                else -> curIdx + 1
            }
            mutable.add(insertIdx, newLayer)
            p.copy(layers = mutable, activeLayerId = newLayer.id)
        }

        _uiState.update { state ->
            state.copy(
                editingMaskLayerId = null,
                collapsedGroupIds = if (inheritedGroupId != null) {
                    state.collapsedGroupIds - inheritedGroupId
                } else {
                    state.collapsedGroupIds
                },
            )
        }
        return newLayer
    }

    fun addGroup(): LayerModel? {
        val project = _uiState.value.activeProject ?: return null
        val groupCount = project.layers.count { it.type == LayerType.GROUP }
        val name = getApplication<Application>().getString(R.string.default_group_name, groupCount + 1)
        val newGroup = LayerModel(
            id = UUID.randomUUID().toString(),
            name = name,
            type = LayerType.GROUP,
        )
        mutateProject { p ->
            val mutable = p.layers.toMutableList()
            val activeIdx = mutable.indexOfFirst { it.id == p.activeLayerId }
            val insertIdx = if (activeIdx >= 0) activeIdx + 1 else mutable.size
            mutable.add(insertIdx, newGroup)
            p.copy(layers = mutable, activeLayerId = newGroup.id)
        }
        _uiState.update { it.copy(editingMaskLayerId = null) }
        return newGroup
    }

    fun toggleGroupCollapsed(groupId: String) {
        _uiState.update { state ->
            val next = if (groupId in state.collapsedGroupIds) {
                state.collapsedGroupIds - groupId
            } else {
                state.collapsedGroupIds + groupId
            }
            state.copy(collapsedGroupIds = next)
        }
    }

    fun assignLayerToGroup(layerId: String, groupId: String?) {
        mutateProject { p ->
            val idx = p.layers.indexOfFirst { it.id == layerId }
            if (idx < 0) return@mutateProject p
            val target = p.layers[idx]
            if (target.type == LayerType.GROUP) return@mutateProject p
            if (groupId != null && p.layers.none { it.id == groupId && it.type == LayerType.GROUP }) {
                return@mutateProject p
            }

            val mutable = p.layers.toMutableList()
            val updatedLayer = mutable.removeAt(idx).copy(parentGroupId = groupId)
            if (groupId != null) {
                val groupIdx = mutable.indexOfFirst { it.id == groupId }
                if (groupIdx >= 0) {
                    // Place right below group header in bottom-to-top list (visually under header)
                    mutable.add(groupIdx, updatedLayer)
                } else {
                    mutable.add(idx.coerceIn(0, mutable.size), updatedLayer)
                }
            } else {
                mutable.add(idx.coerceIn(0, mutable.size), updatedLayer)
            }
            p.copy(layers = mutable)
        }
        if (groupId != null) {
            _uiState.update { it.copy(collapsedGroupIds = it.collapsedGroupIds - groupId) }
        }
    }

    fun duplicateLayer(layerId: String): Pair<String, String>? {
        val project = _uiState.value.activeProject ?: return null
        val idx = project.layers.indexOfFirst { it.id == layerId }
        if (idx < 0) return null
        val src = project.layers[idx]
        if (src.type == LayerType.GROUP) return null

        val suffix = getApplication<Application>().getString(R.string.copy_suffix)
        val copyLayer = src.copy(
            id = UUID.randomUUID().toString(),
            name = "${src.name} ($suffix)",
            isReference = false,
        )
        mutateProject { p ->
            val mutable = p.layers.toMutableList()
            val currentIdx = mutable.indexOfFirst { it.id == layerId }.coerceAtLeast(0)
            mutable.add(currentIdx + 1, copyLayer)
            p.copy(layers = mutable, activeLayerId = copyLayer.id)
        }
        _uiState.update { it.copy(editingMaskLayerId = null) }
        return Pair(src.id, copyLayer.id)
    }

    fun deleteLayer(layerId: String) {
        var deleted = false
        mutateProject { p ->
            val idx = p.layers.indexOfFirst { it.id == layerId }
            if (idx < 0) return@mutateProject p
            val target = p.layers[idx]
            val rasterCount = p.layers.count { it.type != LayerType.GROUP }
            if (target.type == LayerType.GROUP) {
                if (p.layers.size <= 1) return@mutateProject p
            } else {
                if (rasterCount <= 1) return@mutateProject p
            }

            deleted = true
            val remaining = p.layers
                .filterNot { it.id == layerId }
                .map { layer ->
                    if (target.type == LayerType.GROUP && layer.parentGroupId == layerId) {
                        layer.copy(parentGroupId = null)
                    } else {
                        layer
                    }
                }
                .let { list -> sanitizeClippingMasks(list) }

            val nextActive = if (p.activeLayerId == layerId) {
                remaining[(idx - 1).coerceIn(0, remaining.lastIndex)].id
            } else {
                p.activeLayerId
            }
            p.copy(layers = remaining, activeLayerId = nextActive)
        }

        if (deleted) {
            _uiState.update { state ->
                state.copy(
                    layerThumbnails = state.layerThumbnails - layerId,
                    maskThumbnails = state.maskThumbnails - layerId,
                    collapsedGroupIds = state.collapsedGroupIds - layerId,
                    editingMaskLayerId = if (state.editingMaskLayerId == layerId) null else state.editingMaskLayerId,
                )
            }
        }
    }

    fun moveLayer(layerId: String, delta: Int) {
        // delta = +1 moves up in visual stack (higher index in bottom-to-top list)
        mutateProject { p ->
            val idx = p.layers.indexOfFirst { it.id == layerId }
            val target = idx + delta
            if (idx < 0 || target !in p.layers.indices) return@mutateProject p
            val mutable = p.layers.toMutableList()
            val item = mutable.removeAt(idx)
            mutable.add(target, item)
            p.copy(layers = sanitizeClippingMasks(mutable))
        }
    }

    fun updateLayer(layerId: String, updater: (LayerModel) -> LayerModel) {
        mutateProject { p ->
            p.copy(layers = p.layers.map { if (it.id == layerId) updater(it) else it })
        }
    }

    fun setLayerOpacity(layerId: String, opacity: Float) =
        updateLayer(layerId) { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    fun setLayerBlendMode(layerId: String, mode: BlendMode) =
        updateLayer(layerId) { it.copy(blendMode = mode) }

    fun toggleLayerVisibility(layerId: String) =
        updateLayer(layerId) { it.copy(isVisible = !it.isVisible) }

    fun toggleLayerAlphaLock(layerId: String) =
        updateLayer(layerId) { it.copy(alphaLock = !it.alphaLock) }

    fun toggleLayerLock(layerId: String) =
        updateLayer(layerId) { it.copy(isLocked = !it.isLocked) }

    fun toggleLayerClippingMask(layerId: String) {
        mutateProject { p ->
            val idx = p.layers.indexOfFirst { it.id == layerId }
            if (idx <= 0) return@mutateProject p
            val target = p.layers[idx]
            if (target.type == LayerType.GROUP) return@mutateProject p
            val hasRasterBelow = (0 until idx).any { p.layers[it].type != LayerType.GROUP }
            if (!target.clippingMask && !hasRasterBelow) return@mutateProject p
            p.copy(
                layers = p.layers.map {
                    if (it.id == layerId) it.copy(clippingMask = !it.clippingMask) else it
                },
            )
        }
    }

    fun addLayerMask(layerId: String) {
        mutateProject { p ->
            val target = p.layers.firstOrNull { it.id == layerId } ?: return@mutateProject p
            if (target.type == LayerType.GROUP || target.hasLayerMask) return@mutateProject p
            p.copy(
                layers = p.layers.map {
                    if (it.id == layerId) it.copy(hasLayerMask = true) else it
                },
            )
        }
    }

    fun removeLayerMask(layerId: String) {
        mutateProject { p ->
            val target = p.layers.firstOrNull { it.id == layerId } ?: return@mutateProject p
            if (!target.hasLayerMask) return@mutateProject p
            p.copy(
                layers = p.layers.map {
                    if (it.id == layerId) it.copy(hasLayerMask = false) else it
                },
            )
        }
        _uiState.update { state ->
            state.copy(
                maskThumbnails = state.maskThumbnails - layerId,
                editingMaskLayerId = if (state.editingMaskLayerId == layerId) null else state.editingMaskLayerId,
            )
        }
    }

    fun selectEditingMask(layerId: String?) {
        if (layerId == null) {
            val wasEditing = _uiState.value.editingMaskLayerId != null
            _uiState.update { it.copy(editingMaskLayerId = null) }
            if (wasEditing) {
                showStatus(getApplication<Application>().getString(R.string.status_editing_layer))
            }
            return
        }
        val project = _uiState.value.activeProject ?: return
        val target = project.layers.firstOrNull { it.id == layerId } ?: return
        if (target.type == LayerType.GROUP || !target.hasLayerMask) return

        _uiState.update { state ->
            val updatedProject = state.activeProject?.let { p ->
                if (p.activeLayerId != layerId) p.copy(activeLayerId = layerId) else p
            }
            state.copy(
                activeProject = updatedProject,
                editingMaskLayerId = layerId,
            )
        }
        showStatus(getApplication<Application>().getString(R.string.status_editing_mask))
    }

    fun toggleLayerReference(layerId: String) {
        mutateProject { p ->
            val target = p.layers.firstOrNull { it.id == layerId } ?: return@mutateProject p
            if (target.type == LayerType.GROUP) return@mutateProject p
            val enable = !target.isReference
            p.copy(
                layers = p.layers.map { layer ->
                    when {
                        layer.id == layerId -> layer.copy(isReference = enable)
                        enable && layer.isReference -> layer.copy(isReference = false)
                        else -> layer
                    }
                },
            )
        }
    }

    fun renameLayer(layerId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        updateLayer(layerId) { it.copy(name = trimmed) }
    }

    /**
     * Resolves `(topLayerId, bottomLayerId)` for GPU merge-down before mutating layer metadata.
     */
    fun findMergeDownTarget(layerId: String): Pair<String, String>? {
        val project = _uiState.value.activeProject ?: return null
        val topIdx = project.layers.indexOfFirst { it.id == layerId }
        if (topIdx <= 0) return null
        val topLayer = project.layers[topIdx]
        if (topLayer.type == LayerType.GROUP) return null
        val bottomIdx = (topIdx - 1 downTo 0).firstOrNull { project.layers[it].type != LayerType.GROUP }
            ?: return null
        return Pair(topLayer.id, project.layers[bottomIdx].id)
    }

    /**
     * Finalizes metadata after GPU [com.jottix.app.engine.gl.JottixGlRenderer.mergeLayerDown] completes.
     */
    fun mergeLayerDown(topLayerId: String, bottomLayerId: String? = null) {
        val resolvedBottomId = bottomLayerId ?: findMergeDownTarget(topLayerId)?.second ?: return
        mutateProject { p ->
            val remaining = p.layers
                .filterNot { it.id == topLayerId }
                .let { sanitizeClippingMasks(it) }
            if (remaining.isEmpty()) return@mutateProject p
            val nextActive = if (remaining.any { it.id == resolvedBottomId }) {
                resolvedBottomId
            } else {
                remaining.last().id
            }
            p.copy(layers = remaining, activeLayerId = nextActive)
        }
        _uiState.update { state ->
            state.copy(
                layerThumbnails = state.layerThumbnails - topLayerId,
                maskThumbnails = state.maskThumbnails - topLayerId,
                editingMaskLayerId = if (state.editingMaskLayerId == topLayerId) null else state.editingMaskLayerId,
            )
        }
        showStatus(getApplication<Application>().getString(R.string.status_merged_down))
    }

    /**
     * Resolves the target bottom raster layer ID for GPU flatten before collapsing metadata.
     */
    fun findFlattenTargetLayerId(): String? {
        val project = _uiState.value.activeProject ?: return null
        val rasterLayers = project.layers.filter { it.type != LayerType.GROUP }
        if (rasterLayers.size <= 1) return null
        return rasterLayers.first().id
    }

    /**
     * Finalizes metadata after GPU [com.jottix.app.engine.gl.JottixGlRenderer.flattenLayers] completes.
     */
    fun flattenLayers(targetLayerId: String? = null) {
        val resolvedTargetId = targetLayerId ?: findFlattenTargetLayerId() ?: return
        val defaultName = getApplication<Application>().getString(R.string.default_layer_name, 1)
        mutateProject { p ->
            val existing = p.layers.firstOrNull { it.id == resolvedTargetId }
            val single = LayerModel(
                id = resolvedTargetId,
                name = existing?.name ?: defaultName,
                type = LayerType.RASTER,
                parentGroupId = null,
                opacity = 1f,
                blendMode = BlendMode.NORMAL,
                isVisible = true,
                isLocked = false,
                alphaLock = false,
                clippingMask = false,
                hasLayerMask = false,
                isReference = false,
            )
            p.copy(layers = listOf(single), activeLayerId = single.id)
        }
        _uiState.update { state ->
            val keptThumb = state.layerThumbnails[resolvedTargetId]
            state.copy(
                layerThumbnails = if (keptThumb != null) mapOf(resolvedTargetId to keptThumb) else emptyMap(),
                maskThumbnails = emptyMap(),
                collapsedGroupIds = emptySet(),
                editingMaskLayerId = null,
            )
        }
        showStatus(getApplication<Application>().getString(R.string.status_flattened))
    }

    fun importPhotoAsLayer(bitmap: Bitmap): LayerModel? {
        val handler = photoImportHandler
        val newLayer = if (handler != null) {
            addLayer(customName = getApplication<Application>().getString(R.string.import_photo_layer))
        } else {
            null
        }
        if (newLayer == null || handler == null) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return null
        }
        handler.invoke(newLayer.id, bitmap)
        showStatus(getApplication<Application>().getString(R.string.status_photo_imported))
        return newLayer
    }

    fun importPhotoFromUri(uri: Uri) {
        val project = _uiState.value.activeProject ?: return
        val maxEdge = max(project.width, project.height).coerceIn(1024, 4096)
        viewModelScope.launch {
            val bitmap = decodeSoftwareBitmap(uri, maxEdge)
            if (bitmap != null) {
                importPhotoAsLayer(bitmap)
            } else {
                showStatus(getApplication<Application>().getString(R.string.status_photo_import_failed))
            }
        }
    }

    fun loadReferenceImageFromUri(uri: Uri) {
        viewModelScope.launch {
            val bitmap = decodeSoftwareBitmap(uri, MAX_REFERENCE_IMAGE_EDGE)
            if (bitmap != null) {
                if (_uiState.value.activeProject == null) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                } else {
                    _uiState.update { it.copy(referenceImageBitmap = bitmap) }
                }
            } else {
                showStatus(getApplication<Application>().getString(R.string.status_photo_import_failed))
            }
        }
    }

    private suspend fun decodeSoftwareBitmap(uri: Uri, maxEdgePx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                val source = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // Software allocator ensures compatibility with CPU Canvas scaling & GL upload
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width.coerceAtLeast(1)
                    val srcH = info.size.height.coerceAtLeast(1)
                    val longest = max(srcW, srcH)
                    if (longest > maxEdgePx) {
                        val scale = maxEdgePx.toFloat() / longest.toFloat()
                        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(dstW, dstH)
                    }
                }
            }.getOrNull()
        }

    fun updateLayerThumbnail(layerId: String, bitmap: Bitmap) {
        _uiState.update { state ->
            if (state.activeProject?.layers?.none { it.id == layerId } == true) {
                return@update state
            }
            state.copy(layerThumbnails = state.layerThumbnails + (layerId to bitmap))
        }
    }

    fun updateLayerMaskThumbnail(layerId: String, bitmap: Bitmap?) {
        _uiState.update { state ->
            val next = if (bitmap != null) {
                state.maskThumbnails + (layerId to bitmap)
            } else {
                state.maskThumbnails - layerId
            }
            state.copy(maskThumbnails = next)
        }
    }

    fun updateCanvasPreview(bitmap: Bitmap) {
        _uiState.update { state ->
            if (state.activeProject == null) state else state.copy(canvasPreviewBitmap = bitmap)
        }
    }

    fun setReferenceImageBitmap(bitmap: Bitmap?) {
        _uiState.update { it.copy(referenceImageBitmap = bitmap) }
    }

    fun setBackground(colorArgb: Int, visible: Boolean) {
        mutateProject { p ->
            p.copy(backgroundColorArgb = colorArgb, backgroundVisible = visible)
        }
    }

    fun toggleBackgroundVisible() {
        mutateProject { p -> p.copy(backgroundVisible = !p.backgroundVisible) }
    }

    private fun sanitizeClippingMasks(layers: List<LayerModel>): List<LayerModel> {
        var seenRasterBelow = false
        return layers.map { layer ->
            if (layer.type == LayerType.GROUP) {
                layer
            } else {
                val fixed = if (layer.clippingMask && !seenRasterBelow) {
                    layer.copy(clippingMask = false)
                } else {
                    layer
                }
                seenRasterBelow = true
                fixed
            }
        }
    }

    private fun mutateProject(markDirty: Boolean = true, transform: (ProjectMetadata) -> ProjectMetadata) {
        _uiState.update { state ->
            val current = state.activeProject ?: return@update state
            state.copy(
                activeProject = transform(current),
                hasUnsavedChanges = state.hasUnsavedChanges || markDirty,
            )
        }
        if (markDirty) {
            notifyCanvasModified()
        }
    }

    // -------------------------------------------------------------------------
    // Viewport, History, Popovers, Zen Mode, QuickMenu & Settings
    // -------------------------------------------------------------------------

    fun updateTransform(transform: CanvasTransform) {
        _uiState.update { it.copy(transform = transform) }
    }

    fun updateHistoryFlags(canUndo: Boolean, canRedo: Boolean) {
        _uiState.update { it.copy(canUndo = canUndo, canRedo = canRedo) }
    }

    fun togglePopover(popover: StudioPopover) {
        _uiState.update { state ->
            state.copy(
                activePopover = if (state.activePopover == popover) StudioPopover.NONE else popover,
                quickMenuPosition = null,
            )
        }
    }

    fun dismissPopover() {
        _uiState.update { it.copy(activePopover = StudioPopover.NONE) }
    }

    fun toggleZenMode() {
        val nextZen = !_uiState.value.isZenMode
        setZenMode(nextZen)
    }

    fun setZenMode(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                isZenMode = enabled,
                activePopover = if (enabled) StudioPopover.NONE else state.activePopover,
                quickMenuPosition = null,
                isEditingGuides = if (enabled) false else state.isEditingGuides,
            )
        }
        val msg = if (enabled) {
            getApplication<Application>().getString(R.string.status_zen_enter)
        } else {
            getApplication<Application>().getString(R.string.status_zen_exit)
        }
        showStatus(msg)
    }

    fun openQuickMenu(canvasLocalOffset: Offset) {
        _uiState.update { state ->
            state.copy(
                quickMenuPosition = canvasLocalOffset,
                activePopover = StudioPopover.NONE,
            )
        }
    }

    fun dismissQuickMenu() {
        _uiState.update { it.copy(quickMenuPosition = null) }
    }

    fun toggleReferenceWindow() {
        updateSettings { it.copy(showReferenceWindow = !it.showReferenceWindow) }
    }

    fun setReferenceWindowVisible(visible: Boolean) {
        updateSettings { it.copy(showReferenceWindow = visible) }
    }

    fun setShowExportDialog(show: Boolean) {
        _uiState.update { it.copy(showExportDialog = show, activePopover = StudioPopover.NONE) }
    }

    fun setShowSettingsDialog(show: Boolean) {
        _uiState.update { it.copy(showSettingsDialog = show, activePopover = StudioPopover.NONE) }
    }

    fun updateSettings(updater: (StudioSettings) -> StudioSettings) {
        _uiState.update { state ->
            val updated = updater(state.settings)
            settingsRepo.save(updated)
            state.copy(
                settings = updated,
                guideConfig = if (updated.quickShapeEnabled != state.guideConfig.quickShapeEnabled) {
                    state.guideConfig.copy(quickShapeEnabled = updated.quickShapeEnabled)
                } else {
                    state.guideConfig
                },
            )
        }
    }

    fun toggleQuickInputMode() {
        updateSettings { s ->
            val next = if (s.inputMode == InputMode.STYLUS_ONLY_DRAW) {
                InputMode.STYLUS_AND_FINGER_DRAW
            } else {
                InputMode.STYLUS_ONLY_DRAW
            }
            s.copy(inputMode = next)
        }
        val msg = if (_uiState.value.settings.inputMode == InputMode.STYLUS_ONLY_DRAW) {
            getApplication<Application>().getString(R.string.status_stylus_only_mode)
        } else {
            getApplication<Application>().getString(R.string.status_finger_and_stylus_mode)
        }
        showStatus(msg)
    }

    fun toggleThemeMode() {
        updateSettings { s ->
            val next = when (s.themeMode) {
                ThemeMode.DARK -> ThemeMode.LIGHT
                ThemeMode.LIGHT -> ThemeMode.DARK
                ThemeMode.SYSTEM -> ThemeMode.LIGHT
            }
            s.copy(themeMode = next)
        }
    }

    // -------------------------------------------------------------------------
    // Selection Tool (Lasso, Rectangle, Ellipse, Magic Wand)
    // -------------------------------------------------------------------------

    fun setSelectionMode(mode: SelectionMode) {
        _uiState.update { state ->
            state.copy(selectionState = state.selectionState.copy(mode = mode))
        }
    }

    fun setMagicWandTolerance(tolerance: Float) {
        val clamped = tolerance.coerceIn(0.01f, 0.85f)
        _uiState.update { state ->
            state.copy(selectionState = state.selectionState.copy(magicWandTolerance = clamped))
        }
    }

    fun beginSelectionDrag(canvasX: Float, canvasY: Float) {
        val pt = canvasX to canvasY
        val mode = _uiState.value.selectionState.mode
        _uiState.update { state ->
            state.copy(
                activePopover = StudioPopover.NONE,
                quickMenuPosition = null,
                liveSelectionDragStart = pt,
                liveSelectionDragCurrent = pt,
                liveSelectionDragPoints = if (mode == SelectionMode.LASSO) listOf(pt) else emptyList(),
            )
        }
    }

    fun updateSelectionDrag(canvasX: Float, canvasY: Float) {
        val pt = canvasX to canvasY
        val mode = _uiState.value.selectionState.mode
        _uiState.update { state ->
            val nextPoints = if (mode == SelectionMode.LASSO) {
                val last = state.liveSelectionDragPoints.lastOrNull()
                if (last == null || hypot(pt.first - last.first, pt.second - last.second) >= 3f) {
                    state.liveSelectionDragPoints + pt
                } else {
                    state.liveSelectionDragPoints
                }
            } else {
                state.liveSelectionDragPoints
            }
            state.copy(
                liveSelectionDragCurrent = pt,
                liveSelectionDragPoints = nextPoints,
            )
        }
    }

    fun cancelSelectionDrag() {
        _uiState.update {
            it.copy(
                liveSelectionDragStart = null,
                liveSelectionDragCurrent = null,
                liveSelectionDragPoints = emptyList(),
            )
        }
    }

    /**
     * Commits a Rectangle, Ellipse, or Lasso drag into a top-down 1-byte alpha mask.
     * Returns the mask for uploading to GPU via `renderer.setSelectionMask`, or null if empty/too small.
     */
    fun commitSelectionDrag(endCanvasX: Float, endCanvasY: Float): ByteArray? {
        val state = _uiState.value
        val project = state.activeProject
        val start = state.liveSelectionDragStart
        val points = state.liveSelectionDragPoints
        cancelSelectionDrag()

        if (project == null || start == null) return null
        val w = project.width
        val h = project.height
        val mode = state.selectionState.mode

        val mask = when (mode) {
            SelectionMode.RECTANGLE -> {
                val left = minOf(start.first, endCanvasX)
                val top = minOf(start.second, endCanvasY)
                val right = maxOf(start.first, endCanvasX)
                val bottom = maxOf(start.second, endCanvasY)
                if (right - left < 3f || bottom - top < 3f) return null
                SelectionEngine.rasterizeRectangle(w, h, left, top, right, bottom)
            }

            SelectionMode.ELLIPSE -> {
                val left = minOf(start.first, endCanvasX)
                val top = minOf(start.second, endCanvasY)
                val right = maxOf(start.first, endCanvasX)
                val bottom = maxOf(start.second, endCanvasY)
                if (right - left < 3f || bottom - top < 3f) return null
                SelectionEngine.rasterizeEllipse(w, h, left, top, right, bottom)
            }

            SelectionMode.LASSO -> {
                val poly = points + (endCanvasX to endCanvasY)
                if (poly.size < 3) return null
                SelectionEngine.rasterizeLasso(w, h, poly)
            }

            SelectionMode.MAGIC_WAND -> return null
        }

        val built = SelectionEngine.buildSelectionState(
            mask = mask,
            width = w,
            height = h,
            mode = mode,
            isInverted = false,
            magicWandTolerance = state.selectionState.magicWandTolerance,
        )
        if (!built.isActive) return null

        activeSelectionMask = mask
        _uiState.update { it.copy(selectionState = built) }
        showStatus(getApplication<Application>().getString(R.string.status_selection_active))
        return mask
    }

    fun applyMagicWandSelection(
        rgba: ByteArray,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
    ): ByteArray? {
        val tol = _uiState.value.selectionState.magicWandTolerance
        val mask = SelectionEngine.rasterizeMagicWand(
            rgba = rgba,
            width = width,
            height = height,
            startX = startX,
            startY = startY,
            tolerance = tol,
            glBottomUp = true,
        )
        val built = SelectionEngine.buildSelectionState(
            mask = mask,
            width = width,
            height = height,
            mode = SelectionMode.MAGIC_WAND,
            isInverted = false,
            magicWandTolerance = tol,
        )
        if (!built.isActive) return null

        activeSelectionMask = mask
        _uiState.update { it.copy(selectionState = built) }
        showStatus(getApplication<Application>().getString(R.string.status_selection_active))
        return mask
    }

    fun invertSelection(): ByteArray? {
        val project = _uiState.value.activeProject ?: return null
        val currentMask = activeSelectionMask ?: return null
        val inverted = SelectionEngine.invertMask(currentMask)
        val currentSel = _uiState.value.selectionState
        val built = SelectionEngine.buildSelectionState(
            mask = inverted,
            width = project.width,
            height = project.height,
            mode = currentSel.mode,
            isInverted = !currentSel.isInverted,
            magicWandTolerance = currentSel.magicWandTolerance,
        )
        if (!built.isActive) return null
        activeSelectionMask = inverted
        _uiState.update { it.copy(selectionState = built) }
        showStatus(getApplication<Application>().getString(R.string.status_selection_inverted))
        return inverted
    }

    fun clearSelection(showToast: Boolean = true) {
        val wasActive = _uiState.value.selectionState.isActive
        activeSelectionMask = null
        _uiState.update { state ->
            state.copy(
                selectionState = SelectionState(
                    mode = state.selectionState.mode,
                    magicWandTolerance = state.selectionState.magicWandTolerance,
                ),
                liveSelectionDragStart = null,
                liveSelectionDragCurrent = null,
                liveSelectionDragPoints = emptyList(),
            )
        }
        if (showToast && wasActive) {
            showStatus(getApplication<Application>().getString(R.string.status_selection_cleared))
        }
    }

    // -------------------------------------------------------------------------
    // Free Transform Tool
    // -------------------------------------------------------------------------

    fun startTransformSession(): LayerTransformState? {
        val state = _uiState.value
        val project = state.activeProject ?: return null
        val sel = state.selectionState
        val initial = if (sel.isActive && sel.boundsRight > sel.boundsLeft && sel.boundsBottom > sel.boundsTop) {
            LayerTransformState.forBounds(
                left = sel.boundsLeft.toFloat(),
                top = sel.boundsTop.toFloat(),
                right = sel.boundsRight.toFloat(),
                bottom = sel.boundsBottom.toFloat(),
            )
        } else {
            LayerTransformState.forBounds(
                left = 0f,
                top = 0f,
                right = project.width.toFloat(),
                bottom = project.height.toFloat(),
            )
        }
        _uiState.update {
            it.copy(
                activeTool = ActiveTool.TRANSFORM,
                activePopover = StudioPopover.NONE,
                quickMenuPosition = null,
                isFiltersSheetOpen = false,
                transformState = initial,
            )
        }
        return initial
    }

    fun updateTransformState(transformState: LayerTransformState) {
        _uiState.update { it.copy(transformState = transformState) }
    }

    fun finishTransformSession(applied: Boolean) {
        _uiState.update {
            it.copy(
                transformState = LayerTransformState(),
                activeTool = ActiveTool.BRUSH,
            )
        }
        if (applied) {
            showStatus(getApplication<Application>().getString(R.string.status_transform_applied))
        }
    }

    // -------------------------------------------------------------------------
    // Adjustments, Filters & Liquify
    // -------------------------------------------------------------------------

    fun openFiltersSheet(tab: FilterTab = FilterTab.HSB) {
        _uiState.update { state ->
            state.copy(
                isFiltersSheetOpen = true,
                filterTab = tab,
                filterParams = FilterPreviewParams(),
                activePopover = StudioPopover.NONE,
                quickMenuPosition = null,
                activeTool = if (tab == FilterTab.LIQUIFY) ActiveTool.LIQUIFY else state.activeTool,
            )
        }
    }

    fun selectFilterTab(tab: FilterTab) {
        _uiState.update { state ->
            val nextTool = when {
                tab == FilterTab.LIQUIFY -> ActiveTool.LIQUIFY
                state.activeTool == ActiveTool.LIQUIFY -> ActiveTool.BRUSH
                else -> state.activeTool
            }
            state.copy(filterTab = tab, activeTool = nextTool)
        }
    }

    fun updateFilterParams(params: FilterPreviewParams) {
        _uiState.update { it.copy(filterParams = params) }
    }

    fun updateLiquifyParams(params: LiquifyParams) {
        _uiState.update { it.copy(liquifyParams = params) }
    }

    fun resetFilters() {
        _uiState.update {
            it.copy(
                filterParams = FilterPreviewParams(),
                liquifyParams = LiquifyParams(),
            )
        }
    }

    fun closeFiltersSheet(applied: Boolean, wasLiquify: Boolean) {
        _uiState.update { state ->
            state.copy(
                isFiltersSheetOpen = false,
                filterParams = FilterPreviewParams(),
                activeTool = if (state.activeTool == ActiveTool.LIQUIFY) ActiveTool.BRUSH else state.activeTool,
            )
        }
        if (applied) {
            val res = if (wasLiquify) R.string.status_liquify_applied else R.string.status_filter_applied
            showStatus(getApplication<Application>().getString(res))
        }
    }

    // -------------------------------------------------------------------------
    // Text Tool
    // -------------------------------------------------------------------------

    fun openTextDialogAt(canvasX: Float, canvasY: Float) {
        val state = _uiState.value
        _uiState.update {
            it.copy(
                activePopover = StudioPopover.NONE,
                quickMenuPosition = null,
                pendingTextConfig = TextLayerConfig(
                    text = "",
                    colorArgb = state.selectedColorArgb,
                    canvasX = canvasX,
                    canvasY = canvasY,
                ),
            )
        }
    }

    fun dismissTextDialog() {
        _uiState.update { it.copy(pendingTextConfig = null) }
    }

    fun commitTextLayer(config: TextLayerConfig): Pair<LayerModel, Bitmap>? {
        val project = _uiState.value.activeProject ?: return null
        val trimmed = config.text.trim()
        if (trimmed.isEmpty()) {
            dismissTextDialog()
            return null
        }

        val bitmap = TextLayerRenderer.renderToBitmap(
            config = config.copy(text = trimmed),
            canvasWidth = project.width,
            canvasHeight = project.height,
        )
        val layerName = trimmed.lineSequence().firstOrNull()?.take(24) ?: "Text"
        val textLayer = LayerModel(
            id = UUID.randomUUID().toString(),
            name = layerName,
            type = LayerType.TEXT,
            textContent = trimmed,
        )
        mutateProject { p ->
            val mutable = p.layers.toMutableList()
            val activeIdx = mutable.indexOfFirst { it.id == p.activeLayerId }
            val insertIdx = if (activeIdx >= 0) activeIdx + 1 else mutable.size
            mutable.add(insertIdx, textLayer)
            p.copy(layers = mutable, activeLayerId = textLayer.id)
        }
        _uiState.update {
            it.copy(
                pendingTextConfig = null,
                editingMaskLayerId = null,
                activeTool = ActiveTool.BRUSH,
            )
        }
        showStatus(getApplication<Application>().getString(R.string.status_text_added))
        return Pair(textLayer, bitmap)
    }

    fun showStatus(message: String) {
        statusClearJob?.cancel()
        _uiState.update { it.copy(statusMessage = message) }
        statusClearJob = viewModelScope.launch {
            delay(2200L)
            _uiState.update { it.copy(statusMessage = null) }
        }
    }

    companion object {
        private const val AUTO_SAVE_DELAY_MS = 3500L
        private const val TIMELAPSE_CAPTURE_DEBOUNCE_MS = 450L
        private const val BRUSH_SAVE_DEBOUNCE_MS = 500L
        private const val COLOR_DROP_HOLD_MS = 520L
        private const val COLOR_DROP_HOLD_SLOP_PX = 24f
        private const val MAX_REFERENCE_IMAGE_EDGE = 1280
    }
}
