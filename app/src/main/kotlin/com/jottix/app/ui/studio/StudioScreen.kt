package com.jottix.app.ui.studio

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jottix.app.R
import com.jottix.app.domain.guides.GuideMode
import com.jottix.app.domain.guides.QuickShapeRecognizer
import com.jottix.app.domain.guides.QuickShapeType
import com.jottix.app.domain.model.ActiveTool
import com.jottix.app.domain.model.LayerType
import com.jottix.app.domain.model.ProjectMetadata
import com.jottix.app.domain.selection.SelectionMode
import com.jottix.app.engine.gl.JottixGlRenderer
import com.jottix.app.engine.input.CanvasTouchController
import com.jottix.app.engine.input.HoverCursorState
import com.jottix.app.ui.theme.isDarkStudioTheme
import kotlin.math.roundToInt

@Composable
fun StudioScreen(
    uiState: JottixUiState,
    viewModel: StudioViewModel,
) {
    val project = uiState.activeProject ?: return
    val isDark = isDarkStudioTheme(uiState.settings.themeMode)
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val canDockPanels = screenWidthDp >= 840
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val latestState by rememberUpdatedState(uiState)

    var hoverCursor by remember { mutableStateOf(HoverCursorState()) }
    var glSurfaceReady by remember { mutableStateOf(false) }
    var glSurfaceViewRef by remember { mutableStateOf<JottixGlSurfaceView?>(null) }
    var canvasBoxRootOffset by remember { mutableStateOf(Offset.Zero) }
    var canvasBoxWidthPx by remember { mutableFloatStateOf(0f) }
    var canvasBoxHeightPx by remember { mutableFloatStateOf(0f) }

    val toolbarClearancePx = with(density) { 80.dp.toPx() }

    // Photo pickers (Photo Picker API — zero storage permissions required on API 31+)
    val photoLayerPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.importPhotoFromUri(uri)
        }
    }

    val referenceImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.loadReferenceImageFromUri(uri)
        }
    }

    val psdExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/vnd.adobe.photoshop"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportPsdToUri(uri)
        }
    }

    val launchImportPhoto: () -> Unit = {
        photoLayerPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val launchPickReferenceImage: () -> Unit = {
        referenceImagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    DisposableEffect(lifecycleOwner, glSurfaceViewRef) {
        val view = glSurfaceViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val undoLabel = stringResource(R.string.status_undo)
    val redoLabel = stringResource(R.string.status_redo)
    val filledLabel = stringResource(R.string.status_filled)
    val fillLockedLabel = stringResource(R.string.status_fill_locked)
    val flippedHLabel = stringResource(R.string.status_flipped_h)
    val flippedVLabel = stringResource(R.string.status_flipped_v)
    val layerClearedLabel = stringResource(R.string.status_layer_cleared)
    val fitScreenLabel = stringResource(R.string.status_fit_screen)
    val selectionFilledLabel = stringResource(R.string.status_selection_filled)
    val textTapHintLabel = stringResource(R.string.status_text_tap_hint)

    val selectionOverlayLabels = SelectionOverlayLabels(
        lasso = stringResource(R.string.select_lasso),
        rectangle = stringResource(R.string.select_rect),
        ellipse = stringResource(R.string.select_ellipse),
        magicWand = stringResource(R.string.select_wand),
        invert = stringResource(R.string.select_invert),
        fill = stringResource(R.string.select_fill),
        transform = stringResource(R.string.tool_transform),
        clear = stringResource(R.string.select_clear),
    )

    val transformOverlayLabels = TransformOverlayLabels(
        uniform = stringResource(R.string.transform_uniform),
        free = stringResource(R.string.transform_free),
        distort = stringResource(R.string.transform_distort),
        flipH = stringResource(R.string.flip_horizontal),
        flipV = stringResource(R.string.flip_vertical),
        rotate90 = stringResource(R.string.transform_rotate_90),
        reset = stringResource(R.string.transform_reset),
        cancel = stringResource(R.string.cancel),
        apply = stringResource(R.string.apply),
    )

    val textToolDialogLabels = TextToolDialogLabels(
        title = stringResource(R.string.text_tool_title),
        placeholder = stringResource(R.string.text_placeholder),
        cancel = stringResource(R.string.cancel),
        commit = stringResource(R.string.apply),
    )

    val filtersSheetLabels = FiltersSheetLabels(
        title = stringResource(R.string.filters_title),
        tabHsb = stringResource(R.string.filter_tab_hsb),
        tabBlurSharpen = stringResource(R.string.filter_tab_blur),
        tabCurves = stringResource(R.string.filter_tab_curves),
        tabLiquify = stringResource(R.string.filter_tab_liquify),
        reset = stringResource(R.string.transform_reset),
        cancel = stringResource(R.string.cancel),
        apply = stringResource(R.string.apply),
    )

    // Localized label bundles for Pro UI panels & overlays
    val layersPanelLabels = LayersPanelLabels(
        addGroup = stringResource(R.string.add_group),
        importPhoto = stringResource(R.string.import_photo_layer),
        clippingMask = stringResource(R.string.clipping_mask),
        clipShort = stringResource(R.string.clip_short),
        addMask = stringResource(R.string.add_mask),
        removeMask = stringResource(R.string.remove_mask),
        maskShort = stringResource(R.string.mask_short),
        editingMaskHint = stringResource(R.string.editing_mask),
        exitMaskEdit = stringResource(R.string.done),
        referenceLayer = stringResource(R.string.reference_layer),
        refBadge = "REF",
        mergeDown = stringResource(R.string.merge_down),
        flattenAll = stringResource(R.string.flatten_layers),
        renameLayer = stringResource(R.string.rename_layer),
        layerNameLabel = stringResource(R.string.layer_name_label),
        moveToGroup = stringResource(R.string.move_to_group),
        removeFromGroup = stringResource(R.string.remove_from_group),
        groupSubtitle = stringResource(R.string.group_subtitle),
    )

    val guideSettingsLabels = GuideSettingsLabels(
        modeNone = stringResource(R.string.guide_mode_none),
        modeGrid2D = stringResource(R.string.guide_mode_grid),
        modeSymVertical = stringResource(R.string.guide_mode_sym_vertical),
        modeSymHorizontal = stringResource(R.string.guide_mode_sym_horizontal),
        modeSymQuadrant = stringResource(R.string.guide_mode_sym_quadrant),
        modeSymRadial = stringResource(R.string.guide_mode_sym_radial),
        modePerspective1Pt = stringResource(R.string.guide_mode_persp_1pt),
        modePerspective2Pt = stringResource(R.string.guide_mode_persp_2pt),
        gridSpacing = stringResource(R.string.guide_grid_spacing),
        radialSegments = stringResource(R.string.guide_radial_segments),
        rotationalOnly = stringResource(R.string.guide_rotational_only),
        rotationalOnlyHint = stringResource(R.string.guide_rotational_only_hint),
        editHandles = stringResource(R.string.guide_edit_handles),
        doneEditingHandles = stringResource(R.string.guide_done_editing),
        resetPositions = stringResource(R.string.guide_reset),
        assistedDrawing = stringResource(R.string.guide_assisted_drawing),
        assistedDrawingHint = stringResource(R.string.guide_assisted_drawing_hint),
    )

    val guideOverlayLabels = DrawingGuidesOverlayLabels(
        editingBanner = stringResource(R.string.guide_editing_banner),
        reset = stringResource(R.string.guide_reset),
    )

    val quickMenuLabels = QuickMenuLabels(
        flipHorizontal = stringResource(R.string.flip_horizontal),
        newLayer = stringResource(R.string.add_layer),
        clearLayer = stringResource(R.string.clear_layer),
        mergeDown = stringResource(R.string.merge_down),
        fitScreen = stringResource(R.string.fit_canvas),
        zenMode = stringResource(R.string.zen_mode),
        exitZenMode = stringResource(R.string.exit_zen_mode),
    )

    val referenceWindowLabels = ReferenceWindowLabels(
        canvasTab = stringResource(R.string.reference_tab_canvas),
        imageTab = stringResource(R.string.reference_tab_image),
        pickImage = stringResource(R.string.pick_reference_image),
        flipHorizontal = stringResource(R.string.flip_horizontal),
        close = stringResource(R.string.close),
        noPreviewYet = stringResource(R.string.reference_no_preview),
    )

    val renderer = remember(project.id) {
        JottixGlRenderer(
            onTransformChanged = { t -> viewModel.updateTransform(t) },
            onHistoryChanged = { canUndo, canRedo -> viewModel.updateHistoryFlags(canUndo, canRedo) },
            onColorSampled = { argb -> mainHandler.post { viewModel.onEyedropperSampled(argb) } },
            onCanvasModified = { mainHandler.post { viewModel.notifyCanvasModified() } },
            onSurfaceReady = { mainHandler.post { glSurfaceReady = true } },
            onLayerThumbnailUpdated = { layerId, bmp -> viewModel.updateLayerThumbnail(layerId, bmp) },
            onCompositePreviewUpdated = { bmp -> viewModel.updateCanvasPreview(bmp) },
            onLayerMaskThumbnailUpdated = { layerId, bmp -> viewModel.updateLayerMaskThumbnail(layerId, bmp) },
        )
    }

    val performFloodFillAtCanvas: (Float, Float, Float) -> Unit = remember(renderer) {
        { cx, cy, tolerance ->
            val st = latestState
            val active = st.activeLayer
            if (active == null || active.isLocked || active.type == LayerType.GROUP) {
                viewModel.showStatus(fillLockedLabel)
            } else {
                renderer.applyFloodFill(
                    canvasX = cx,
                    canvasY = cy,
                    colorArgb = st.selectedColorArgb,
                    tolerance = tolerance,
                    referenceLayerId = st.referenceLayerId,
                )
                viewModel.showStatus(filledLabel)
            }
        }
    }

    val touchController = remember(renderer) {
        var activeStrokeIsSmudge = false
        CanvasTouchController(
            getTransform = { renderer.transform },
            getSettings = { latestState.settings },
            getActiveTool = { latestState.activeTool },
            onStrokeBegin = { point, hardwareEraser ->
                val st = latestState
                if (st.activePopover != StudioPopover.NONE) {
                    viewModel.dismissPopover()
                }
                if (st.quickMenuPosition != null) {
                    viewModel.dismissQuickMenu()
                }
                if (!hardwareEraser && st.activeTool == ActiveTool.SMUDGE) {
                    activeStrokeIsSmudge = true
                    renderer.beginSmudge(point, st.activeSmudge)
                } else {
                    activeStrokeIsSmudge = false
                    val brush = if (hardwareEraser || st.activeTool == ActiveTool.ERASER) {
                        st.activeEraser
                    } else {
                        st.activeBrush
                    }
                    renderer.beginStroke(point, brush, st.selectedColorArgb)
                }
            },
            onStrokeMove = { points ->
                if (activeStrokeIsSmudge) {
                    renderer.continueSmudge(points)
                } else {
                    renderer.continueStroke(points)
                }
            },
            onStrokeEnd = { point ->
                if (activeStrokeIsSmudge) {
                    renderer.endSmudge(point)
                    activeStrokeIsSmudge = false
                } else {
                    renderer.endStroke(point)
                }
            },
            onStrokeCancel = {
                if (activeStrokeIsSmudge) {
                    renderer.cancelSmudge()
                    activeStrokeIsSmudge = false
                } else {
                    renderer.cancelStroke()
                }
            },
            onViewportGesture = { panDx, panDy, zoom, rot, px, py ->
                renderer.applyViewportGesture(panDx, panDy, zoom, rot, px, py)
            },
            onUndoGesture = {
                if (latestState.canUndo) {
                    renderer.undo()
                    viewModel.showStatus(undoLabel)
                }
            },
            onRedoGesture = {
                if (latestState.canRedo) {
                    renderer.redo()
                    viewModel.showStatus(redoLabel)
                }
            },
            onEyedropperPick = { cx, cy, _, _ ->
                renderer.pickColorAtCanvas(cx, cy)
            },
            onHoverChanged = { hover -> hoverCursor = hover },
            onEyedropperLoupeChanged = { loupe -> viewModel.onEyedropperLoupeChanged(loupe) },
            onEyedropperActivatedHaptic = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onZenModeGesture = {
                viewModel.toggleZenMode()
            },
            onQuickMenuGesture = { sx, sy ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.openQuickMenu(Offset(sx, sy))
            },
            onQuickShapeHold = { rawPoints ->
                val recognized = QuickShapeRecognizer.recognize(rawPoints)
                if (recognized != null) {
                    renderer.applyQuickShape(recognized.snappedPoints)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val shapeRes = when (recognized.shapeType) {
                        QuickShapeType.LINE -> R.string.shape_line
                        QuickShapeType.CIRCLE -> R.string.shape_circle
                        QuickShapeType.ELLIPSE -> R.string.shape_ellipse
                        QuickShapeType.RECTANGLE -> R.string.shape_rectangle
                        QuickShapeType.TRIANGLE -> R.string.shape_triangle
                    }
                    viewModel.showStatus(
                        context.getString(R.string.status_quick_shape, context.getString(shapeRes)),
                    )
                }
            },
            onFillTap = { cx, cy ->
                performFloodFillAtCanvas(cx, cy, latestState.settings.fillTolerance)
            },
            onSelectionBegin = { cx, cy ->
                val st = latestState
                if (st.selectionState.mode == SelectionMode.MAGIC_WAND) {
                    renderer.readActiveLayerRgba { rgba, w, h ->
                        mainHandler.post {
                            val mask = viewModel.applyMagicWandSelection(rgba, w, h, cx.toInt(), cy.toInt())
                            if (mask != null) {
                                renderer.setSelectionMask(mask, w, h)
                            }
                        }
                    }
                } else {
                    viewModel.beginSelectionDrag(cx, cy)
                }
            },
            onSelectionMove = { cx, cy ->
                if (latestState.selectionState.mode != SelectionMode.MAGIC_WAND) {
                    viewModel.updateSelectionDrag(cx, cy)
                }
            },
            onSelectionEnd = { cx, cy ->
                val st = latestState
                if (st.selectionState.mode != SelectionMode.MAGIC_WAND) {
                    val p = st.activeProject
                    val mask = viewModel.commitSelectionDrag(cx, cy)
                    if (mask != null && p != null) {
                        renderer.setSelectionMask(mask, p.width, p.height)
                    }
                }
            },
            onSelectionCancel = {
                viewModel.cancelSelectionDrag()
            },
            onLiquifyBegin = { cx, cy ->
                val lp = latestState.liquifyParams
                if (lp.mode != LiquifyMode.PUSH) {
                    renderer.applyLiquifyDab(cx, cy, 0f, 0f, lp.sizePx * 0.5f, lp.strength, lp.mode)
                }
            },
            onLiquifyMove = { cx, cy, dx, dy ->
                val lp = latestState.liquifyParams
                renderer.applyLiquifyDab(cx, cy, dx, dy, lp.sizePx * 0.5f, lp.strength, lp.mode)
            },
            onTextTap = { cx, cy ->
                viewModel.openTextDialogAt(cx, cy)
            },
        )
    }

    // Bind snapshot requester (including layer masks) & photo importer; release GPU + timers on dispose
    DisposableEffect(renderer, touchController) {
        viewModel.snapshotRequester = { includeLayers, includeBackground, onDone ->
            renderer.captureProjectSnapshot(
                includeLayers = includeLayers,
                includeBackground = includeBackground,
                onCaptured = onDone,
            )
        }
        viewModel.photoImportHandler = { layerId, bitmap ->
            renderer.importBitmapToLayer(
                layerId = layerId,
                bitmap = bitmap,
                recycleSource = true,
            )
        }
        onDispose {
            touchController.cancelPendingTimers()
            viewModel.snapshotRequester = null
            viewModel.photoImportHandler = null
            renderer.release()
        }
    }

    // Sync workspace backdrop color with Dark/Light theme
    LaunchedEffect(isDark, glSurfaceReady) {
        if (glSurfaceReady) {
            renderer.setWorkspaceBackdrop(isDark)
        }
    }

    // Load pending project pixel & mask bitmaps into GPU FBOs once surface is ready
    LaunchedEffect(uiState.pendingLoadedProject, glSurfaceReady) {
        val loaded = uiState.pendingLoadedProject
        if (loaded != null && glSurfaceReady) {
            val meta = loaded.metadata
            renderer.loadDocument(
                width = meta.width,
                height = meta.height,
                backgroundColor = meta.backgroundColorArgb,
                backgroundVisible = meta.backgroundVisible,
                layerModels = meta.layers,
                activeId = meta.activeLayerId,
                layerBitmaps = loaded.layerBitmaps,
                maskBitmaps = loaded.maskBitmaps,
            )
            renderer.setDrawingGuide(latestState.guideConfig)
            viewModel.markPendingProjectLoaded()
        }
    }

    // Sync layer list / opacity / blend mode / visibility / masks / background changes to GPU
    LaunchedEffect(
        project.layers,
        project.activeLayerId,
        project.backgroundColorArgb,
        project.backgroundVisible,
        glSurfaceReady,
    ) {
        if (glSurfaceReady && uiState.pendingLoadedProject == null) {
            renderer.syncLayersState(
                layerModels = project.layers,
                activeId = project.activeLayerId,
                backgroundColor = project.backgroundColorArgb,
                backgroundVisible = project.backgroundVisible,
            )
        }
    }

    // Sync Drawing Guides & Symmetry config to GPU
    LaunchedEffect(uiState.guideConfig, glSurfaceReady) {
        if (glSurfaceReady) {
            renderer.setDrawingGuide(uiState.guideConfig)
        }
    }

    // Sync active Layer Mask editing target to GPU
    LaunchedEffect(uiState.editingMaskLayerId, glSurfaceReady) {
        if (glSurfaceReady) {
            renderer.setEditingMaskForLayer(uiState.editingMaskLayerId)
        }
    }

    val cancelActiveFiltersOrLiquify: () -> Unit = {
        if (uiState.isFiltersSheetOpen) {
            val wasLiquify = uiState.filterTab == FilterTab.LIQUIFY
            if (wasLiquify) renderer.cancelLiquifySession() else renderer.cancelFilterPreview()
            viewModel.closeFiltersSheet(applied = false, wasLiquify = wasLiquify)
        }
    }

    val startTransform: () -> Unit = {
        cancelActiveFiltersOrLiquify()
        val initial = viewModel.startTransformSession()
        if (initial != null) {
            renderer.beginTransformSession()
            renderer.updateTransformPreview(initial)
        }
    }

    BackHandler {
        when {
            uiState.pendingTextConfig != null -> viewModel.dismissTextDialog()
            uiState.transformState.isActive -> {
                renderer.cancelTransformSession()
                viewModel.finishTransformSession(applied = false)
            }
            uiState.isFiltersSheetOpen -> cancelActiveFiltersOrLiquify()
            uiState.quickMenuPosition != null -> viewModel.dismissQuickMenu()
            uiState.isEditingGuides -> viewModel.setEditingGuides(false)
            uiState.activePopover != StudioPopover.NONE -> viewModel.dismissPopover()
            uiState.isZenMode -> viewModel.setZenMode(false)
            else -> viewModel.closeStudioAndSave()
        }
    }

    val layersDocked = canDockPanels && uiState.settings.pinnedLayersPanel && !uiState.isZenMode
    val colorDocked = canDockPanels && uiState.settings.pinnedColorPanel && !uiState.isZenMode
    val leftHanded = uiState.settings.leftHandedMode

    val handleMergeDown: (String) -> Unit = { layerId ->
        viewModel.findMergeDownTarget(layerId)?.let { (topId, bottomId) ->
            renderer.mergeLayerDown(topId, bottomId) {
                mainHandler.post { viewModel.mergeLayerDown(topId, bottomId) }
            }
        }
    }

    val handleFlattenAll: () -> Unit = {
        viewModel.findFlattenTargetLayerId()?.let { targetId ->
            renderer.flattenLayers(targetId) {
                mainHandler.post { viewModel.flattenLayers(targetId) }
            }
        }
    }

    val handleFlipHorizontal: () -> Unit = {
        renderer.toggleFlipHorizontal()
        viewModel.showStatus(flippedHLabel)
    }

    val handleFlipVertical: () -> Unit = {
        renderer.toggleFlipVertical()
        viewModel.showStatus(flippedVLabel)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
    Row(
        modifier = Modifier.fillMaxSize(),
    ) {
        // Optional docked panels on the left when left-handed
        if (leftHanded && (layersDocked || colorDocked)) {
            DockedSideColumn(
                uiState = uiState,
                project = project,
                layersDocked = layersDocked,
                colorDocked = colorDocked,
                layersPanelLabels = layersPanelLabels,
                renderer = renderer,
                viewModel = viewModel,
                onMergeDown = handleMergeDown,
                onFlattenAll = handleFlattenAll,
                onImportPhotoAsLayer = launchImportPhoto,
            )
        }

        // Main Studio Canvas Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .onGloballyPositioned { coords ->
                    canvasBoxRootOffset = coords.positionInRoot()
                    canvasBoxWidthPx = coords.size.width.toFloat()
                    canvasBoxHeightPx = coords.size.height.toFloat()
                },
        ) {
            // 1. OpenGL ES 3.0 Canvas Surface
            AndroidView(
                factory = { ctx ->
                    JottixGlSurfaceView(ctx, renderer, touchController).also { view ->
                        glSurfaceViewRef = view
                        renderer.attachSurfaceView(view)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // 2. Drawing Guides & Symmetry Visual Overlay (+ draggable handles in Guide Edit mode)
            DrawingGuidesOverlay(
                config = uiState.guideConfig,
                transform = uiState.transform,
                isEditingGuides = uiState.isEditingGuides,
                onConfigChange = { viewModel.updateGuideConfig(it) },
                onExitEditMode = { viewModel.setEditingGuides(false) },
                labels = guideOverlayLabels,
                modifier = Modifier.fillMaxSize(),
            )

            // 2b. Marching-ants Selection Overlay & Selection Bottom Bar
            if ((uiState.selectionState.isActive || uiState.activeTool == ActiveTool.SELECT) && !uiState.isZenMode) {
                SelectionOverlay(
                    selectionState = uiState.selectionState,
                    transform = uiState.transform,
                    showBottomBar = uiState.activeTool == ActiveTool.SELECT &&
                        !uiState.transformState.isActive &&
                        !uiState.isFiltersSheetOpen,
                    liveDragPoints = uiState.liveSelectionDragPoints,
                    liveDragStart = uiState.liveSelectionDragStart,
                    liveDragCurrent = uiState.liveSelectionDragCurrent,
                    onSelectMode = { viewModel.setSelectionMode(it) },
                    onToleranceChange = { viewModel.setMagicWandTolerance(it) },
                    onInvert = {
                        val mask = viewModel.invertSelection()
                        if (mask != null) {
                            renderer.setSelectionMask(mask, project.width, project.height)
                        }
                    },
                    onFill = {
                        renderer.fillSelection(uiState.selectedColorArgb)
                        viewModel.showStatus(selectionFilledLabel)
                    },
                    onTransform = startTransform,
                    onClear = {
                        viewModel.clearSelection()
                        renderer.clearSelectionMask()
                    },
                    labels = selectionOverlayLabels,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 2c. Interactive Free Transform Bounding Box & Controls
            if (uiState.transformState.isActive && !uiState.isZenMode) {
                TransformOverlay(
                    state = uiState.transformState,
                    transform = uiState.transform,
                    onStateChange = { next ->
                        viewModel.updateTransformState(next)
                        renderer.updateTransformPreview(next)
                    },
                    onCancel = {
                        renderer.cancelTransformSession()
                        viewModel.finishTransformSession(applied = false)
                    },
                    onApply = {
                        renderer.commitTransformSession()
                        viewModel.finishTransformSession(applied = true)
                    },
                    labels = transformOverlayLabels,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 3. Stylus hover brush cursor ring
            if (hoverCursor.visible && uiState.settings.showStylusHoverCursor && !uiState.eyedropperLoupe.visible) {
                val activeBrush = if (hoverCursor.isEraserTip) uiState.activeEraser else uiState.currentToolBrush
                val radiusPx = (activeBrush.sizePx * 0.5f * uiState.transform.scale).coerceIn(3f, 240f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(hoverCursor.screenX, hoverCursor.screenY)
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.55f),
                        radius = radiusPx + 1f,
                        center = center,
                        style = Stroke(width = 1.5f),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.9f),
                        radius = radiusPx,
                        center = center,
                        style = Stroke(width = 1.5f),
                    )
                }
            }

            // 4. Dismiss backdrop when popover is open
            if (uiState.activePopover != StudioPopover.NONE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { viewModel.dismissPopover() },
                        ),
                )
            }

            // 5. Floating Draggable & Resizable Reference Window
            if (uiState.settings.showReferenceWindow && !uiState.isZenMode) {
                ReferenceWindowOverlay(
                    canvasPreviewBitmap = uiState.canvasPreviewBitmap,
                    referenceImageBitmap = uiState.referenceImageBitmap,
                    onPickReferenceImage = launchPickReferenceImage,
                    onClose = { viewModel.setReferenceWindowVisible(false) },
                    labels = referenceWindowLabels,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 6. Top Floating Toolbar (smoothly hides in Zen Mode)
            androidx.compose.animation.AnimatedVisibility(
                visible = !uiState.isZenMode,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                TopToolbar(
                    projectTitle = project.title,
                    zoomPercent = uiState.transform.zoomPercent,
                    activeTool = uiState.activeTool,
                    activePopover = uiState.activePopover,
                    inputMode = uiState.settings.inputMode,
                    layerCount = project.layers.size,
                    selectedColorArgb = uiState.selectedColorArgb,
                    hasUnsavedChanges = uiState.hasUnsavedChanges,
                    isLayersPinned = layersDocked,
                    isColorPinned = colorDocked,
                    isGuidesActive = uiState.guideConfig.mode != GuideMode.NONE,
                    isReferenceWindowVisible = uiState.settings.showReferenceWindow,
                    isFlippedHorizontal = uiState.transform.flipHorizontal,
                    isColorDropping = uiState.colorDropState.isDragging,
                    hasActiveSelection = uiState.selectionState.isActive,
                    isFiltersOpen = uiState.isFiltersSheetOpen,
                    onBackToGallery = { viewModel.closeStudioAndSave() },
                    onSaveNow = { viewModel.saveNowIfDirty(silent = false) },
                    onOpenExport = { viewModel.setShowExportDialog(true) },
                    onOpenSettings = { viewModel.setShowSettingsDialog(true) },
                    onToggleInputMode = { viewModel.toggleQuickInputMode() },
                    onResetViewport = {
                        renderer.resetViewportFit()
                        viewModel.showStatus(fitScreenLabel)
                    },
                    onFlipHorizontal = handleFlipHorizontal,
                    onToggleGuides = { viewModel.togglePopover(StudioPopover.GUIDES) },
                    onToggleReferenceWindow = { viewModel.toggleReferenceWindow() },
                    onToggleFilters = {
                        if (uiState.isFiltersSheetOpen) {
                            cancelActiveFiltersOrLiquify()
                        } else {
                            if (uiState.transformState.isActive) {
                                renderer.cancelTransformSession()
                                viewModel.finishTransformSession(applied = false)
                            }
                            viewModel.openFiltersSheet(FilterTab.HSB)
                            renderer.beginFilterPreview()
                        }
                    },
                    onSelectTool = { tool ->
                        if (uiState.transformState.isActive && tool != ActiveTool.TRANSFORM) {
                            renderer.cancelTransformSession()
                            viewModel.finishTransformSession(applied = false)
                        }
                        if (uiState.isFiltersSheetOpen && tool != ActiveTool.LIQUIFY) {
                            cancelActiveFiltersOrLiquify()
                        }
                        when (tool) {
                            ActiveTool.TRANSFORM -> {
                                if (uiState.transformState.isActive) {
                                    renderer.cancelTransformSession()
                                    viewModel.finishTransformSession(applied = false)
                                } else {
                                    startTransform()
                                }
                            }
                            ActiveTool.TEXT -> {
                                viewModel.selectTool(ActiveTool.TEXT)
                                viewModel.showStatus(textTapHintLabel)
                            }
                            else -> viewModel.selectTool(tool)
                        }
                    },
                    onToggleLayers = {
                        if (layersDocked) {
                            viewModel.updateSettings { it.copy(pinnedLayersPanel = false) }
                        } else {
                            viewModel.togglePopover(StudioPopover.LAYERS)
                        }
                    },
                    onToggleColor = {
                        if (colorDocked) {
                            viewModel.updateSettings { it.copy(pinnedColorPanel = false) }
                        } else {
                            viewModel.togglePopover(StudioPopover.COLOR)
                        }
                    },
                    onColorDropStart = { rootOffset ->
                        val local = rootOffset - canvasBoxRootOffset
                        viewModel.startColorDrop(local)
                    },
                    onColorDropMove = { rootOffset ->
                        val local = rootOffset - canvasBoxRootOffset
                        viewModel.moveColorDrop(
                            canvasLocalOffset = local,
                            toolbarClearancePx = toolbarClearancePx,
                            onToleranceModeActivated = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                        )
                    },
                    onColorDropRelease = { rootOffset ->
                        val local = rootOffset - canvasBoxRootOffset
                        val commit = viewModel.finishColorDrop(local, toolbarClearancePx)
                        if (commit != null) {
                            val (cx, cy) = renderer.transform.screenToCanvas(commit.screenX, commit.screenY)
                            performFloodFillAtCanvas(cx, cy, commit.tolerance)
                        }
                    },
                    onColorDropCancel = { viewModel.cancelColorDrop() },
                )
            }

            // 7. Floating Procreate-style vertical Size & Opacity sliders + QuickMenu button
            androidx.compose.animation.AnimatedVisibility(
                visible = !uiState.isZenMode,
                enter = fadeIn() + slideInHorizontally { if (leftHanded) it else -it },
                exit = fadeOut() + slideOutHorizontally { if (leftHanded) it else -it },
                modifier = Modifier
                    .align(if (leftHanded) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 12.dp),
            ) {
                val toolBrush = uiState.currentToolBrush
                SideSliders(
                    sizePx = toolBrush.sizePx,
                    minSizePx = toolBrush.minSizePx,
                    maxSizePx = toolBrush.maxSizePx,
                    opacity = toolBrush.opacity,
                    canUndo = uiState.canUndo,
                    canRedo = uiState.canRedo,
                    isEyedropperActive = uiState.activeTool == ActiveTool.EYEDROPPER,
                    isQuickMenuOpen = uiState.quickMenuPosition != null,
                    leftHanded = leftHanded,
                    onSizeChanged = { newSize -> viewModel.updateCurrentBrush { it.copy(sizePx = newSize) } },
                    onOpacityChanged = { newOpacity -> viewModel.updateCurrentBrush { it.copy(opacity = newOpacity) } },
                    onEyedropperClick = { viewModel.selectTool(ActiveTool.EYEDROPPER) },
                    onQuickMenuClick = { anchorRoot ->
                        if (uiState.quickMenuPosition != null) {
                            viewModel.dismissQuickMenu()
                        } else {
                            val localAnchor = if (anchorRoot != Offset.Zero) {
                                val raw = anchorRoot - canvasBoxRootOffset
                                // Nudge slightly inward toward canvas center so radial menu sits cleanly beside sidebar
                                val nudgeX = with(density) { if (leftHanded) -140.dp.toPx() else 140.dp.toPx() }
                                Offset(raw.x + nudgeX, raw.y)
                            } else {
                                Offset(canvasBoxWidthPx * 0.5f, canvasBoxHeightPx * 0.5f)
                            }
                            viewModel.openQuickMenu(localAnchor)
                        }
                    },
                    onUndo = {
                        renderer.undo()
                        viewModel.showStatus(undoLabel)
                    },
                    onRedo = {
                        renderer.redo()
                        viewModel.showStatus(redoLabel)
                    },
                )
            }

            // 8. Zen Mode subtle exit pill in top-end corner
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isZenMode,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 12.dp, end = 14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { viewModel.setZenMode(false) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = stringResource(R.string.exit_zen_mode),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.exit_zen_mode),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 9. Studio Popovers anchored below top-right cluster
            if (!uiState.isZenMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 72.dp, end = 14.dp),
                ) {
                    when (uiState.activePopover) {
                        StudioPopover.BRUSHES -> {
                            val popoverMode = when (uiState.activeTool) {
                                ActiveTool.ERASER -> BrushPopoverMode.ERASER
                                ActiveTool.SMUDGE -> BrushPopoverMode.SMUDGE
                                else -> BrushPopoverMode.BRUSH
                            }
                            BrushPopover(
                                brushes = uiState.brushes,
                                activeBrush = uiState.currentToolBrush,
                                mode = popoverMode,
                                onSelectBrush = { viewModel.selectBrush(it) },
                                onUpdateBrush = { viewModel.updateCurrentBrush(it) },
                                onResetBrush = { viewModel.resetCurrentBrush() },
                                onDuplicateBrush = { viewModel.duplicateBrush(it) },
                                onDeleteBrush = { viewModel.deleteBrush(it) },
                                previewColorArgb = uiState.selectedColorArgb,
                            )
                        }

                        StudioPopover.LAYERS -> {
                            if (!layersDocked) {
                                StudioLayersPanel(
                                    uiState = uiState,
                                    project = project,
                                    isPinned = false,
                                    canPin = canDockPanels,
                                    labels = layersPanelLabels,
                                    renderer = renderer,
                                    viewModel = viewModel,
                                    onMergeDown = handleMergeDown,
                                    onFlattenAll = handleFlattenAll,
                                    onImportPhotoAsLayer = launchImportPhoto,
                                    onTogglePin = {
                                        viewModel.updateSettings { it.copy(pinnedLayersPanel = true) }
                                        viewModel.dismissPopover()
                                    },
                                    onClose = { viewModel.dismissPopover() },
                                )
                            }
                        }

                        StudioPopover.COLOR -> {
                            if (!colorDocked) {
                                ColorPanel(
                                    selectedColorArgb = uiState.selectedColorArgb,
                                    previousColorArgb = uiState.previousColorArgb,
                                    recentColors = uiState.settings.recentColors,
                                    isPinned = false,
                                    canPin = canDockPanels,
                                    onSelectColor = { argb, commit -> viewModel.selectColor(argb, commit) },
                                    onTogglePin = {
                                        viewModel.updateSettings { it.copy(pinnedColorPanel = true) }
                                        viewModel.dismissPopover()
                                    },
                                    onClose = { viewModel.dismissPopover() },
                                )
                            }
                        }

                        StudioPopover.GUIDES -> {
                            GuideSettingsPopover(
                                config = uiState.guideConfig,
                                isEditingGuides = uiState.isEditingGuides,
                                onConfigChange = { viewModel.updateGuideConfig(it) },
                                onToggleEditGuides = { viewModel.toggleEditingGuides() },
                                onQuickShapeChanged = { viewModel.setQuickShapeEnabled(it) },
                                onClose = { viewModel.dismissPopover() },
                                labels = guideSettingsLabels,
                            )
                        }

                        StudioPopover.NONE -> Unit
                    }
                }
            }

            // 10. Procreate-style 6-slot Radial QuickMenu Overlay
            uiState.quickMenuPosition?.let { anchor ->
                QuickMenuOverlay(
                    anchorPosition = anchor,
                    isFlippedHorizontal = uiState.transform.flipHorizontal,
                    isZenMode = uiState.isZenMode,
                    canMergeDown = uiState.canMergeActiveLayerDown,
                    labels = quickMenuLabels,
                    onFlipHorizontal = handleFlipHorizontal,
                    onNewLayer = { viewModel.addLayer() },
                    onClearLayer = {
                        renderer.clearLayer(project.activeLayerId)
                        viewModel.showStatus(layerClearedLabel)
                    },
                    onMergeDown = { handleMergeDown(project.activeLayerId) },
                    onFitScreen = {
                        renderer.resetViewportFit()
                        viewModel.showStatus(fitScreenLabel)
                    },
                    onToggleZenMode = { viewModel.toggleZenMode() },
                    onDismiss = { viewModel.dismissQuickMenu() },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 11. Finger Long-Press / Eyedropper Split Color Loupe Overlay
            EyedropperLoupeOverlay(
                loupeState = uiState.eyedropperLoupe,
                sampledColorArgb = uiState.selectedColorArgb,
                previousColorArgb = uiState.previousColorArgb,
                modifier = Modifier.fillMaxSize(),
            )

            // 12. ColorDrop Floating Color Bubble & Live Tolerance HUD Pill
            if (uiState.colorDropState.isDragging) {
                ColorDropOverlay(
                    state = uiState.colorDropState,
                    colorArgb = uiState.selectedColorArgb,
                    toolbarClearancePx = toolbarClearancePx,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 12b. Floating Adjustments, Filters & Liquify Sheet (bottom-anchored so canvas stays unobstructed)
            if (uiState.isFiltersSheetOpen && !uiState.isZenMode) {
                FiltersSheet(
                    selectedTab = uiState.filterTab,
                    filterParams = uiState.filterParams,
                    liquifyParams = uiState.liquifyParams,
                    onSelectTab = { newTab ->
                        val prevTab = uiState.filterTab
                        if (prevTab != newTab) {
                            if (prevTab == FilterTab.LIQUIFY) {
                                renderer.cancelLiquifySession()
                                renderer.beginFilterPreview()
                                renderer.updateFilterPreview(uiState.filterParams)
                            } else if (newTab == FilterTab.LIQUIFY) {
                                renderer.cancelFilterPreview()
                                renderer.beginLiquifySession()
                            }
                            viewModel.selectFilterTab(newTab)
                        }
                    },
                    onFilterParamsChange = { nextParams ->
                        viewModel.updateFilterParams(nextParams)
                        renderer.updateFilterPreview(nextParams)
                    },
                    onLiquifyParamsChange = { viewModel.updateLiquifyParams(it) },
                    onReset = {
                        viewModel.resetFilters()
                        if (uiState.filterTab == FilterTab.LIQUIFY) {
                            renderer.cancelLiquifySession()
                            renderer.beginLiquifySession()
                        } else {
                            renderer.updateFilterPreview(FilterPreviewParams())
                        }
                    },
                    onCancel = cancelActiveFiltersOrLiquify,
                    onApply = {
                        val wasLiquify = uiState.filterTab == FilterTab.LIQUIFY
                        if (wasLiquify) renderer.commitLiquifySession() else renderer.commitFilterPreview()
                        viewModel.closeFiltersSheet(applied = true, wasLiquify = wasLiquify)
                    },
                    labels = filtersSheetLabels,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp, start = 16.dp, end = 16.dp),
                )
            }

            // 13. Subtle HUD Status Pill (Undo / Redo / Saved / Exported / Timelapse / Mode / QuickShape)
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.statusMessage != null || uiState.isExporting || uiState.isExportingTimelapse,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (uiState.isFiltersSheetOpen) 260.dp else 18.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    tonalElevation = 8.dp,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when {
                            uiState.isExportingTimelapse -> {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(
                                        R.string.timelapse_exporting,
                                        (uiState.timelapseExportProgress * 100f).roundToInt(),
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            uiState.isExporting -> {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(stringResource(R.string.exporting), style = MaterialTheme.typography.labelMedium)
                            }
                            else -> {
                                Text(uiState.statusMessage.orEmpty(), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        // Optional docked panels on the right (standard right-handed layout)
        if (!leftHanded && (layersDocked || colorDocked)) {
            DockedSideColumn(
                uiState = uiState,
                project = project,
                layersDocked = layersDocked,
                colorDocked = colorDocked,
                layersPanelLabels = layersPanelLabels,
                renderer = renderer,
                viewModel = viewModel,
                onMergeDown = handleMergeDown,
                onFlattenAll = handleFlattenAll,
                onImportPhotoAsLayer = launchImportPhoto,
            )
        }
    }
    }

    if (uiState.showExportDialog) {
        ExportDialog(
            project = project,
            timelapseFrameCount = uiState.timelapseFrameCount,
            isExportingTimelapse = uiState.isExportingTimelapse,
            onDismiss = { viewModel.setShowExportDialog(false) },
            onExport = { format, includeBg, quality ->
                viewModel.exportProject(format, includeBg, quality)
            },
            onExportPsd = {
                viewModel.setShowExportDialog(false)
                val safeName = project.title.ifBlank { "Jottix" }
                psdExportLauncher.launch("$safeName.psd")
            },
            onExportTimelapse = {
                viewModel.exportTimelapseMp4()
            },
        )
    }

    if (uiState.showSettingsDialog) {
        StudioSettingsDialog(
            settings = uiState.settings,
            project = project,
            isFlippedHorizontal = uiState.transform.flipHorizontal,
            isFlippedVertical = uiState.transform.flipVertical,
            timelapseFrameCount = uiState.timelapseFrameCount,
            onUpdateSettings = { viewModel.updateSettings(it) },
            onFlipHorizontal = handleFlipHorizontal,
            onFlipVertical = handleFlipVertical,
            onExportTimelapse = { viewModel.exportTimelapseMp4() },
            onClearTimelapse = { viewModel.clearTimelapse() },
            onResetViewport = { renderer.resetViewportFit() },
            onDismiss = { viewModel.setShowSettingsDialog(false) },
        )
    }

    uiState.pendingTextConfig?.let { initialTextConfig ->
        TextToolDialog(
            initialConfig = initialTextConfig,
            onDismiss = { viewModel.dismissTextDialog() },
            onCommit = { committedConfig ->
                viewModel.commitTextLayer(committedConfig)?.let { (textLayer, bmp) ->
                    renderer.renderTextBitmapToLayer(textLayer.id, bmp, recycleSource = true)
                }
            },
            labels = textToolDialogLabels,
        )
    }
}

@Composable
private fun ColorDropOverlay(
    state: ColorDropState,
    colorArgb: Int,
    toolbarClearancePx: Float,
    modifier: Modifier = Modifier,
) {
    val dropColor = Color(colorArgb)
    val overCanvas = state.targetScreenY > toolbarClearancePx
    val tolPercent = (state.tolerance * 100f).roundToInt()

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val target = Offset(state.targetScreenX, state.targetScreenY)
            val bubbleRadius = 22.dp.toPx()

            // Floating color droplet centered slightly above target when dragging, or pinned while scrubbing threshold
            val bubbleCenter = Offset(
                x = if (state.isAdjustingTolerance) target.x else state.screenX,
                y = (if (state.isAdjustingTolerance) target.y else state.screenY) - 34.dp.toPx(),
            )

            // Target crosshair on the exact fill pixel
            if (overCanvas) {
                val crossLen = 9.dp.toPx()
                val ringRadius = if (state.isAdjustingTolerance) 14.dp.toPx() else 8.dp.toPx()
                drawCircle(
                    color = Color.Black.copy(alpha = 0.65f),
                    radius = ringRadius + 1.5f,
                    center = target,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = if (state.isAdjustingTolerance) {
                            PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                        } else {
                            null
                        },
                    ),
                )
                drawCircle(
                    color = Color.White,
                    radius = ringRadius,
                    center = target,
                    style = Stroke(width = 1.8.dp.toPx()),
                )
                drawLine(
                    color = Color.White,
                    start = Offset(target.x - crossLen, target.y),
                    end = Offset(target.x + crossLen, target.y),
                    strokeWidth = 1.6.dp.toPx(),
                )
                drawLine(
                    color = Color.White,
                    start = Offset(target.x, target.y - crossLen),
                    end = Offset(target.x, target.y + crossLen),
                    strokeWidth = 1.6.dp.toPx(),
                )
            }

            // Outer shadow + white ring + filled color bubble
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = bubbleRadius + 3.dp.toPx(),
                center = bubbleCenter,
            )
            drawCircle(
                color = Color.White,
                radius = bubbleRadius + 1.5.dp.toPx(),
                center = bubbleCenter,
            )
            drawCircle(
                color = dropColor,
                radius = bubbleRadius - 1.5.dp.toPx(),
                center = bubbleCenter,
            )
        }

        // Top-center live ColorDrop Threshold HUD pill
        if (overCanvas) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                tonalElevation = 8.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 74.dp),
            ) {
                Column(
                    modifier = Modifier
                        .width(220.dp)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.color_drop_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.color_drop_tolerance, tolPercent),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (state.isAdjustingTolerance) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    // Visual tolerance progress bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        val fraction = ((state.tolerance - 0.01f) / 0.84f).coerceIn(0.02f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (state.isAdjustingTolerance) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    },
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioLayersPanel(
    uiState: JottixUiState,
    project: ProjectMetadata,
    isPinned: Boolean,
    canPin: Boolean,
    labels: LayersPanelLabels,
    renderer: JottixGlRenderer,
    viewModel: StudioViewModel,
    onMergeDown: (String) -> Unit,
    onFlattenAll: () -> Unit,
    onImportPhotoAsLayer: () -> Unit,
    onTogglePin: () -> Unit,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    LayersPanel(
        layers = project.layers,
        activeLayerId = project.activeLayerId,
        backgroundColorArgb = project.backgroundColorArgb,
        backgroundVisible = project.backgroundVisible,
        isPinned = isPinned,
        canPin = canPin,
        onAddLayer = { viewModel.addLayer() },
        onSelectLayer = { viewModel.selectLayer(it) },
        onToggleVisibility = { viewModel.toggleLayerVisibility(it) },
        onOpacityChange = { id, op -> viewModel.setLayerOpacity(id, op) },
        onBlendModeChange = { id, mode -> viewModel.setLayerBlendMode(id, mode) },
        onToggleAlphaLock = { viewModel.toggleLayerAlphaLock(it) },
        onToggleLock = { viewModel.toggleLayerLock(it) },
        onMoveLayerUp = { viewModel.moveLayer(it, +1) },
        onMoveLayerDown = { viewModel.moveLayer(it, -1) },
        onDuplicateLayer = { srcId ->
            viewModel.duplicateLayer(srcId)?.let { (src, dst) ->
                renderer.duplicateLayerPixels(src, dst)
            }
        },
        onClearLayer = { renderer.clearLayer(it) },
        onDeleteLayer = { viewModel.deleteLayer(it) },
        onToggleBackgroundVisible = { viewModel.toggleBackgroundVisible() },
        onSelectBackgroundColor = { viewModel.setBackground(it, true) },
        onTogglePin = onTogglePin,
        onClose = onClose,
        layerThumbnails = uiState.layerThumbnails,
        maskThumbnails = uiState.maskThumbnails,
        collapsedGroupIds = uiState.collapsedGroupIds,
        editingMaskLayerId = uiState.editingMaskLayerId,
        onAddGroup = { viewModel.addGroup() },
        onToggleGroupCollapsed = { viewModel.toggleGroupCollapsed(it) },
        onAssignToGroup = { layerId, groupId -> viewModel.assignLayerToGroup(layerId, groupId) },
        onToggleClippingMask = { viewModel.toggleLayerClippingMask(it) },
        onAddLayerMask = { layerId ->
            viewModel.addLayerMask(layerId)
            renderer.addLayerMask(layerId)
        },
        onRemoveLayerMask = { layerId ->
            viewModel.removeLayerMask(layerId)
            renderer.removeLayerMask(layerId)
        },
        onSelectEditingMask = { layerId -> viewModel.selectEditingMask(layerId) },
        onToggleReference = { viewModel.toggleLayerReference(it) },
        onMergeDown = onMergeDown,
        onFlattenAll = onFlattenAll,
        onRenameLayer = { layerId, newName -> viewModel.renameLayer(layerId, newName) },
        onImportPhotoAsLayer = onImportPhotoAsLayer,
        labels = labels,
        modifier = modifier,
    )
}

@Composable
private fun DockedSideColumn(
    uiState: JottixUiState,
    project: ProjectMetadata,
    layersDocked: Boolean,
    colorDocked: Boolean,
    layersPanelLabels: LayersPanelLabels,
    renderer: JottixGlRenderer,
    viewModel: StudioViewModel,
    onMergeDown: (String) -> Unit,
    onFlattenAll: () -> Unit,
    onImportPhotoAsLayer: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        if (colorDocked) {
            ColorPanel(
                selectedColorArgb = uiState.selectedColorArgb,
                previousColorArgb = uiState.previousColorArgb,
                recentColors = uiState.settings.recentColors,
                isPinned = true,
                canPin = true,
                onSelectColor = { argb, commit -> viewModel.selectColor(argb, commit) },
                onTogglePin = { viewModel.updateSettings { it.copy(pinnedColorPanel = false) } },
                modifier = if (layersDocked) Modifier.weight(1f) else Modifier.fillMaxHeight(),
            )
        }
        if (layersDocked) {
            StudioLayersPanel(
                uiState = uiState,
                project = project,
                isPinned = true,
                canPin = true,
                labels = layersPanelLabels,
                renderer = renderer,
                viewModel = viewModel,
                onMergeDown = onMergeDown,
                onFlattenAll = onFlattenAll,
                onImportPhotoAsLayer = onImportPhotoAsLayer,
                onTogglePin = { viewModel.updateSettings { it.copy(pinnedLayersPanel = false) } },
                modifier = if (colorDocked) Modifier.weight(1f) else Modifier.fillMaxHeight(),
            )
        }
    }
}

@SuppressLint("ViewConstructor")
private class JottixGlSurfaceView(
    context: Context,
    renderer: JottixGlRenderer,
    private val touchController: CanvasTouchController,
) : GLSurfaceView(context) {

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return touchController.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        return touchController.onHoverEvent(event) || super.onHoverEvent(event)
    }
}
