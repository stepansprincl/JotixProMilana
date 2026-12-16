package com.jottix.app.engine.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import com.jottix.app.domain.guides.DrawingGuideConfig
import com.jottix.app.domain.guides.SymmetryTransform
import com.jottix.app.domain.model.BrushConfig
import com.jottix.app.domain.model.LayerModel
import com.jottix.app.domain.model.LayerType
import com.jottix.app.domain.model.PressureCurve
import com.jottix.app.domain.stroke.BrushStamp
import com.jottix.app.domain.stroke.StrokePoint
import com.jottix.app.domain.stroke.StrokeSmoother
import com.jottix.app.domain.transform.LayerTransformState
import com.jottix.app.engine.fill.FloodFillEngine
import com.jottix.app.ui.studio.FilterPreviewParams
import com.jottix.app.ui.studio.LiquifyMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Core OpenGL ES 3.0 rendering engine for Jottix.
 *
 * Manages:
 * - Per-layer FBO textures (RGBA8 premultiplied) + non-destructive Layer Masks
 * - Clipping Masks & Layer Groups (visibility + opacity inheritance)
 * - Active stroke FBO for uniform stroke-level opacity, live mask painting, QuickShape & palm rejection
 * - GPU Smudge tool with sequential sub-rect ping-pong & dirty-rect Undo
 * - Live Symmetry mirroring & Assisted Drawing guide snapping
 * - Scanline Flood Fill / ColorDrop with Reference Layer support
 * - Ping-pong compositing FBOs supporting all 16 pro blend modes
 * - Region-patch Undo/Redo directly on GPU textures (for both layers and layer masks)
 * - GPU-downsampled live layer thumbnails (96px) & composite canvas preview (256px)
 */
class JottixGlRenderer(
    private val onTransformChanged: (CanvasTransform) -> Unit,
    private val onHistoryChanged: (canUndo: Boolean, canRedo: Boolean) -> Unit,
    private val onColorSampled: (Int) -> Unit,
    private val onCanvasModified: () -> Unit,
    private val onSurfaceReady: () -> Unit = {},
    private val onLayerThumbnailUpdated: ((layerId: String, bitmap: Bitmap) -> Unit)? = null,
    private val onCompositePreviewUpdated: ((bitmap: Bitmap) -> Unit)? = null,
    private val onLayerMaskThumbnailUpdated: ((layerId: String, bitmap: Bitmap?) -> Unit)? = null,
) : GLSurfaceView.Renderer {

    private val glCommands = ConcurrentLinkedQueue<() -> Unit>()

    @Volatile
    var transform: CanvasTransform = CanvasTransform()
        private set

    @Volatile
    var isGlReady: Boolean = false
        private set

    @Volatile
    var editingMaskForLayerId: String? = null
        private set

    private var canvasWidth = 1920
    private var canvasHeight = 1080
    private var backgroundColorArgb: Int = Color.WHITE
    private var backgroundVisible: Boolean = true
    private var workspaceBackdropColor = floatArrayOf(0.086f, 0.090f, 0.102f)

    // Layer order: index 0 = bottom layer, last = top layer
    private var layers: List<LayerModel> = emptyList()
    private var activeLayerId: String = ""
    private val layerTextures = LinkedHashMap<String, GlLayerTexture>()
    private val layerMaskTextures = LinkedHashMap<String, GlLayerTexture>()

    // Drawing guides & live symmetry config (GL thread)
    private var guideConfig: DrawingGuideConfig = DrawingGuideConfig()

    // Scratch, compositing & GPU thumbnail downsample buffers
    private var strokeTexture: GlLayerTexture? = null
    private var bakeTempTexture: GlLayerTexture? = null
    private var compositeA: GlLayerTexture? = null
    private var compositeB: GlLayerTexture? = null
    private var lastComposite: GlLayerTexture? = null
    private var layerThumbTempTex: GlLayerTexture? = null
    private var compositePreviewTempTex: GlLayerTexture? = null

    // On-demand session scratch buffers (Filter / Liquify / Free Transform)
    private var sessionBackupTex: GlLayerTexture? = null
    private var transformBgTex: GlLayerTexture? = null
    private var transformCutoutTex: GlLayerTexture? = null

    // Selection mask & 256x1 Tone Curve LUT R8 textures (GL thread)
    private var selectionMaskTexId = 0
    private var hasSelectionMask = false
    private var selectionMaskWidth = 0
    private var selectionMaskHeight = 0
    private var curveLutTexId = 0
    private var fallbackWhiteMaskTexId = 0

    // Active Filter / Liquify / Transform session state (GL thread)
    private var isFilterSessionActive = false
    private var filterTargetLayerId: String = ""
    private var isLiquifySessionActive = false
    private var liquifyTargetLayerId: String = ""
    private var isTransformSessionActive = false
    private var transformTargetLayerId: String = ""
    private var transformUsedSelection = false

    // Throttled preview emission flags (GL thread)
    private var compositePreviewDirty = false
    private var compositePreviewForce = false
    private var lastCompositePreviewTimeMs = 0L

    // Shaders
    private var brushShader: ShaderProgram? = null
    private var smudgeShader: ShaderProgram? = null
    private var strokeBakeShader: ShaderProgram? = null
    private var layerCompositeShader: ShaderProgram? = null
    private var canvasDisplayShader: ShaderProgram? = null
    private var filterHsbCurvesShader: ShaderProgram? = null
    private var filterBlurShader: ShaderProgram? = null
    private var filterSharpenShader: ShaderProgram? = null
    private var liquifyShader: ShaderProgram? = null
    private var transformQuadShader: ShaderProgram? = null
    private var maskExtractShader: ShaderProgram? = null

    // Static & dynamic GPU vertex buffers (VBOs for 100% driver compatibility with instancing)
    private var fullscreenQuadVbo = 0
    private var unitStampQuadVbo = 0
    private var canvasQuadVbo = 0
    private var stampGeomVbo = 0
    private var stampAttrVbo = 0
    private var smudgeDeltaVbo = 0
    private var transformGridVbo = 0
    private var hasCanvasQuad = false

    // Active brush/eraser stroke state (GL thread only)
    private var strokeSmoother: StrokeSmoother? = null
    private var activeStrokeBrush: BrushConfig? = null
    private var activeStrokeColorRgb = floatArrayOf(0f, 0f, 0f)
    private var isStrokeInProgress = false
    private var isStrokeTargetingMask = false
    private var isQuickShapeLocked = false
    private var strokeAnchorPoint: StrokePoint? = null
    private var strokeDirtyMinX = Float.POSITIVE_INFINITY
    private var strokeDirtyMinY = Float.POSITIVE_INFINITY
    private var strokeDirtyMaxX = Float.NEGATIVE_INFINITY
    private var strokeDirtyMaxY = Float.NEGATIVE_INFINITY

    // Active smudge stroke state (GL thread only)
    private var smudgeSmoother: StrokeSmoother? = null
    private var activeSmudgeBrush: BrushConfig? = null
    private var isSmudgeInProgress = false
    private var isSmudgeTargetingMask = false
    private var smudgeTargetLayerId: String = ""
    private var smudgeAnchorPoint: StrokePoint? = null
    private val smudgeLastPositions = ArrayList<Pair<Float, Float>>()

    // Undo / redo (GL thread only)
    private val history = UndoHistoryManager()

    private var surfaceViewRef: GLSurfaceView? = null

    fun attachSurfaceView(view: GLSurfaceView) {
        surfaceViewRef = view
    }

    fun requestRender() {
        surfaceViewRef?.requestRender()
    }

    fun enqueueGl(action: () -> Unit) {
        glCommands.add(action)
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        brushShader = ShaderProgram(Shaders.BRUSH_STAMP_VERT, Shaders.BRUSH_STAMP_FRAG, "BrushStamp")
        smudgeShader = ShaderProgram(Shaders.SMUDGE_STAMP_VERT, Shaders.SMUDGE_STAMP_FRAG, "SmudgeStamp")
        strokeBakeShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.STROKE_BAKE_FRAG, "StrokeBake")
        layerCompositeShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.LAYER_COMPOSITE_FRAG, "LayerComposite")
        canvasDisplayShader = ShaderProgram(Shaders.CANVAS_DISPLAY_VERT, Shaders.CANVAS_DISPLAY_FRAG, "CanvasDisplay")
        filterHsbCurvesShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.FILTER_HSB_CURVES_FRAG, "FilterHsbCurves")
        filterBlurShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.FILTER_BLUR_FRAG, "FilterBlur")
        filterSharpenShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.FILTER_SHARPEN_FRAG, "FilterSharpen")
        liquifyShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.LIQUIFY_DISPLACE_FRAG, "LiquifyDisplace")
        transformQuadShader = ShaderProgram(Shaders.TRANSFORM_QUAD_VERT, Shaders.TRANSFORM_QUAD_FRAG, "TransformQuad")
        maskExtractShader = ShaderProgram(Shaders.FULLSCREEN_VERT, Shaders.MASK_EXTRACT_FRAG, "MaskExtract")

        val vbos = IntArray(7)
        GLES30.glGenBuffers(7, vbos, 0)
        fullscreenQuadVbo = vbos[0]
        unitStampQuadVbo = vbos[1]
        canvasQuadVbo = vbos[2]
        stampGeomVbo = vbos[3]
        stampAttrVbo = vbos[4]
        smudgeDeltaVbo = vbos[5]
        transformGridVbo = vbos[6]

        uploadStaticVbo(
            fullscreenQuadVbo,
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f,
            ),
        )
        uploadStaticVbo(
            unitStampQuadVbo,
            floatArrayOf(
                -1f, -1f,
                1f, -1f,
                -1f, 1f,
                1f, 1f,
            ),
        )
        uploadStaticVbo(transformGridVbo, buildTransformGridData(TRANSFORM_GRID_SUBDIVISIONS))

        // 1x1 white R8 fallback texture for unbound selection/LUT samplers
        fallbackWhiteMaskTexId = createR8Texture(1, 1, byteArrayOf(0xFF.toByte()), linear = false)
        curveLutTexId = createR8Texture(
            256,
            1,
            ByteArray(256) { it.toByte() },
            linear = true,
        )

        isGlReady = true
        onSurfaceReady()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        val firstFit = transform.viewportWidth != width || transform.viewportHeight != height
        transform = transform.copy(
            viewportWidth = width,
            viewportHeight = height,
        ).let { if (firstFit) it.fitToViewport() else it }
        onTransformChanged(transform)
    }

    override fun onDrawFrame(gl: GL10?) {
        // Drain queued UI / touch commands
        var drained = 0
        while (drained < 256) {
            val cmd = glCommands.poll() ?: break
            try {
                cmd()
            } catch (e: Exception) {
                Log.e(TAG, "GL command failed", e)
            }
            drained++
        }

        // Re-composite visible layers if initialized
        val comp = compositeLayersOnGpu()
        lastComposite = comp

        // Emit throttled miniature composite preview for ReferenceWindow
        val previewCb = onCompositePreviewUpdated
        if (comp != null && previewCb != null && compositePreviewDirty) {
            val now = SystemClock.elapsedRealtime()
            if (compositePreviewForce || now - lastCompositePreviewTimeMs >= COMPOSITE_PREVIEW_THROTTLE_MS) {
                compositePreviewDirty = false
                compositePreviewForce = false
                lastCompositePreviewTimeMs = now
                compositePreviewTempTex?.let { tmp ->
                    previewCb(downsampleTextureToBitmap(comp, tmp))
                }
            }
        }

        // Snapshot volatile transform once so viewport, MVP, filtering & checker stay 100% consistent
        val tf = transform

        // Bind default screen framebuffer
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, tf.viewportWidth, tf.viewportHeight)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(
            workspaceBackdropColor[0],
            workspaceBackdropColor[1],
            workspaceBackdropColor[2],
            1f,
        )
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (comp != null && hasCanvasQuad) {
            drawCompositeToScreen(comp, tf)
        }
    }

    // -------------------------------------------------------------------------
    // Public API (thread-safe, schedules on GL thread)
    // -------------------------------------------------------------------------

    fun setWorkspaceBackdrop(isDarkTheme: Boolean) {
        enqueueGl {
            workspaceBackdropColor = if (isDarkTheme) {
                floatArrayOf(0.086f, 0.090f, 0.102f) // #16171A neutral dark studio
            } else {
                floatArrayOf(0.84f, 0.85f, 0.87f) // #D6D9DE light studio surround
            }
        }
    }

    fun setDrawingGuide(config: DrawingGuideConfig) {
        val clamped = config.clamped()
        enqueueGl {
            guideConfig = clamped
        }
    }

    fun loadDocument(
        width: Int,
        height: Int,
        backgroundColor: Int,
        backgroundVisible: Boolean,
        layerModels: List<LayerModel>,
        activeId: String,
        layerBitmaps: Map<String, Bitmap>,
        maskBitmaps: Map<String, Bitmap> = emptyMap(),
        onLoaded: (() -> Unit)? = null,
    ) {
        enqueueGl {
            cancelActiveInteractionsInternal()
            releaseAllBuffers()
            canvasWidth = width
            canvasHeight = height
            backgroundColorArgb = backgroundColor
            this.backgroundVisible = backgroundVisible
            layers = layerModels
            activeLayerId = activeId
            editingMaskForLayerId = null
            hasSelectionMask = false
            history.clear()
            onHistoryChanged(false, false)

            strokeTexture = GlLayerTexture(width, height)
            bakeTempTexture = GlLayerTexture(width, height)
            compositeA = GlLayerTexture(width, height)
            compositeB = GlLayerTexture(width, height)

            val maxEdge = max(width, height).coerceAtLeast(1)
            val thumbScale = min(1f, MAX_LAYER_THUMB_EDGE.toFloat() / maxEdge.toFloat())
            layerThumbTempTex = GlLayerTexture(
                (width * thumbScale).toInt().coerceAtLeast(1),
                (height * thumbScale).toInt().coerceAtLeast(1),
            )
            val previewScale = min(1f, MAX_COMPOSITE_PREVIEW_EDGE.toFloat() / maxEdge.toFloat())
            compositePreviewTempTex = GlLayerTexture(
                (width * previewScale).toInt().coerceAtLeast(1),
                (height * previewScale).toInt().coerceAtLeast(1),
            )

            rebuildCanvasQuad(width.toFloat(), height.toFloat())

            val consumedLayerBmps = HashSet<String>()
            val consumedMaskBmps = HashSet<String>()

            for (layer in layerModels) {
                if (layer.type == LayerType.GROUP) continue

                val tex = GlLayerTexture(width, height)
                layerBitmaps[layer.id]?.let { bmp ->
                    if (!bmp.isRecycled) {
                        tex.uploadBitmap(bmp)
                        bmp.recycle()
                    }
                    consumedLayerBmps.add(layer.id)
                }
                layerTextures[layer.id] = tex

                val maskBmp = maskBitmaps[layer.id]
                if (maskBmp != null) {
                    val mTex = GlLayerTexture(width, height)
                    if (!maskBmp.isRecycled) {
                        mTex.uploadBitmap(maskBmp)
                        maskBmp.recycle()
                    }
                    consumedMaskBmps.add(layer.id)
                    layerMaskTextures[layer.id] = mTex
                } else if (layer.hasLayerMask) {
                    val mTex = GlLayerTexture(width, height)
                    mTex.clear(1f, 1f, 1f, 1f)
                    layerMaskTextures[layer.id] = mTex
                }
            }

            // Recycle any unmatched bitmaps to prevent leaks
            for ((id, bmp) in layerBitmaps) {
                if (id !in consumedLayerBmps && !bmp.isRecycled) bmp.recycle()
            }
            for ((id, bmp) in maskBitmaps) {
                if (id !in consumedMaskBmps && !bmp.isRecycled) bmp.recycle()
            }

            transform = transform.copy(
                canvasWidth = width,
                canvasHeight = height,
                flipHorizontal = false,
                flipVertical = false,
            ).fitToViewport(resetFlip = true)
            onTransformChanged(transform)

            for (layer in layerModels) {
                if (layer.type != LayerType.GROUP) {
                    emitLayerThumbnail(layer.id)
                    if (layerMaskTextures.containsKey(layer.id)) {
                        emitLayerMaskThumbnail(layer.id)
                    }
                }
            }
            markCompositePreviewDirty(force = true)
            onLoaded?.invoke()
        }
    }

    fun syncLayersState(
        layerModels: List<LayerModel>,
        activeId: String,
        backgroundColor: Int,
        backgroundVisible: Boolean,
    ) {
        enqueueGl {
            val activeLayerChanged = this.activeLayerId != activeId
            this.backgroundColorArgb = backgroundColor
            this.backgroundVisible = backgroundVisible
            this.activeLayerId = activeId
            this.layers = layerModels

            val validRasterIds = layerModels
                .filter { it.type != LayerType.GROUP }
                .map { it.id }
                .toSet()

            // Remove textures & masks for deleted or non-raster layers
            val removedLayerIds = layerTextures.keys.filter { it !in validRasterIds }
            for (id in removedLayerIds) {
                layerTextures.remove(id)?.release()
                layerMaskTextures.remove(id)?.release()
                history.removeEntriesForLayer(id)
                history.removeEntriesForLayer("$MASK_UNDO_PREFIX$id")
                if (editingMaskForLayerId == id) {
                    editingMaskForLayerId = null
                }
            }

            // Allocate textures and synchronize mask presence
            for (layer in layerModels) {
                if (layer.type == LayerType.GROUP) continue
                if (layer.id !in layerTextures && canvasWidth > 0 && canvasHeight > 0) {
                    layerTextures[layer.id] = GlLayerTexture(canvasWidth, canvasHeight)
                    emitLayerThumbnail(layer.id)
                }
                if (layer.hasLayerMask && layer.id !in layerMaskTextures && canvasWidth > 0 && canvasHeight > 0) {
                    val mTex = GlLayerTexture(canvasWidth, canvasHeight)
                    mTex.clear(1f, 1f, 1f, 1f)
                    layerMaskTextures[layer.id] = mTex
                    emitLayerMaskThumbnail(layer.id)
                } else if (!layer.hasLayerMask && layer.id in layerMaskTextures) {
                    layerMaskTextures.remove(layer.id)?.release()
                    history.removeEntriesForLayer("$MASK_UNDO_PREFIX${layer.id}")
                    if (editingMaskForLayerId == layer.id) {
                        editingMaskForLayerId = null
                    }
                    onLayerMaskThumbnailUpdated?.invoke(layer.id, null)
                }
            }

            if (activeLayerChanged && editingMaskForLayerId != null && editingMaskForLayerId != activeId) {
                editingMaskForLayerId = null
            }

            onHistoryChanged(history.canUndo, history.canRedo)
            markCompositePreviewDirty(force = false)
        }
    }

    // -------------------------------------------------------------------------
    // Layer Mask API
    // -------------------------------------------------------------------------

    fun addLayerMask(layerId: String) {
        enqueueGl {
            if (canvasWidth <= 0 || canvasHeight <= 0) return@enqueueGl
            val layer = layers.firstOrNull { it.id == layerId }
            if (layer != null && layer.type == LayerType.GROUP) return@enqueueGl

            if (layerId !in layerMaskTextures) {
                val maskTex = GlLayerTexture(canvasWidth, canvasHeight)
                // Solid white mask = 100% visible
                maskTex.clear(1f, 1f, 1f, 1f)
                layerMaskTextures[layerId] = maskTex
                emitLayerMaskThumbnail(layerId)
                markCompositePreviewDirty(force = true)
                onCanvasModified()
            }
        }
    }

    fun removeLayerMask(layerId: String) {
        enqueueGl {
            val removed = layerMaskTextures.remove(layerId)
            removed?.release()
            if (editingMaskForLayerId == layerId) {
                editingMaskForLayerId = null
            }
            history.removeEntriesForLayer("$MASK_UNDO_PREFIX$layerId")
            onHistoryChanged(history.canUndo, history.canRedo)
            onLayerMaskThumbnailUpdated?.invoke(layerId, null)
            if (removed != null) {
                markCompositePreviewDirty(force = true)
                onCanvasModified()
            }
        }
    }

    fun setEditingMaskForLayer(layerId: String?) {
        enqueueGl {
            editingMaskForLayerId = layerId
        }
    }

    // -------------------------------------------------------------------------
    // Pro Layer Operations (Duplicate, Clear, Merge Down, Flatten, Photo Import)
    // -------------------------------------------------------------------------

    fun duplicateLayerPixels(sourceLayerId: String, newLayerId: String) {
        enqueueGl {
            val src = layerTextures[sourceLayerId] ?: return@enqueueGl
            val dst = layerTextures.getOrPut(newLayerId) { GlLayerTexture(canvasWidth, canvasHeight) }
            dst.copyFrom(src)

            layerMaskTextures[sourceLayerId]?.let { srcMask ->
                val dstMask = layerMaskTextures.getOrPut(newLayerId) {
                    GlLayerTexture(canvasWidth, canvasHeight).apply { clear(1f, 1f, 1f, 1f) }
                }
                dstMask.copyFrom(srcMask)
                emitLayerMaskThumbnail(newLayerId)
            }

            emitLayerThumbnail(newLayerId)
            markCompositePreviewDirty(force = true)
            onCanvasModified()
        }
    }

    fun clearLayer(layerId: String) {
        enqueueGl {
            val targetingMask = editingMaskForLayerId == layerId && layerMaskTextures.containsKey(layerId)
            val tex = if (targetingMask) layerMaskTextures[layerId] else layerTextures[layerId]
            if (tex == null) return@enqueueGl

            val before = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            if (targetingMask) {
                // Clearing a mask resets it to solid white (fully visible)
                tex.clear(1f, 1f, 1f, 1f)
            } else {
                tex.clear(0f, 0f, 0f, 0f)
            }
            val after = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            val historyId = if (targetingMask) "$MASK_UNDO_PREFIX$layerId" else layerId
            history.pushPixelPatch(historyId, 0, 0, canvasWidth, canvasHeight, before, after)
            onHistoryChanged(history.canUndo, history.canRedo)
            onCanvasModified()
            if (targetingMask) {
                emitLayerMaskThumbnail(layerId)
            } else {
                emitLayerThumbnail(layerId)
            }
            markCompositePreviewDirty(force = true)
        }
    }

    fun mergeLayerDown(
        topLayerId: String,
        bottomLayerId: String,
        onMerged: () -> Unit = {},
    ) {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val topModel = layers.firstOrNull { it.id == topLayerId }
            val bottomTex = layerTextures[bottomLayerId]
            val topTex = layerTextures[topLayerId]
            val tempTex = bakeTempTexture
            val shader = layerCompositeShader

            if (topModel != null && bottomTex != null && topTex != null && tempTex != null && shader != null) {
                val groupMap = buildGroupMap()
                val topGroupOpacity = resolveGroupOpacity(topModel, groupMap)
                val topEffectiveOpacity = (topModel.opacity * topGroupOpacity).coerceIn(0f, 1f)

                if (topModel.isVisible && topEffectiveOpacity > 0.001f) {
                    val beforeRaw = bottomTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)

                    val topMaskTex = layerMaskTextures[topLayerId]

                    tempTex.bindFbo()
                    GLES30.glDisable(GLES30.GL_BLEND)
                    shader.use()

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bottomTex.textureId)
                    GLES30.glUniform1i(shader.uniform("uBackdrop"), 0)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, topTex.textureId)
                    GLES30.glUniform1i(shader.uniform("uLayer"), 1)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, topTex.textureId)
                    GLES30.glUniform1i(shader.uniform("uActiveStroke"), 2)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (topMaskTex ?: topTex).textureId)
                    GLES30.glUniform1i(shader.uniform("uLayerMaskTex"), 3)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bottomTex.textureId)
                    GLES30.glUniform1i(shader.uniform("uClipBaseTex"), 4)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bottomTex.textureId)
                    GLES30.glUniform1i(shader.uniform("uClipBaseMaskTex"), 5)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
                    GLES30.glUniform1i(shader.uniform("uSelectionMaskTex"), 6)

                    GLES30.glUniform1f(shader.uniform("uLayerOpacity"), topEffectiveOpacity)
                    GLES30.glUniform1i(shader.uniform("uBlendMode"), topModel.blendMode.glShaderId)
                    GLES30.glUniform1i(shader.uniform("uHasActiveStroke"), 0)
                    GLES30.glUniform1i(shader.uniform("uStrokeOnMask"), 0)
                    GLES30.glUniform1f(shader.uniform("uStrokeOpacity"), 1f)
                    GLES30.glUniform1i(shader.uniform("uStrokeIsEraser"), 0)
                    GLES30.glUniform1i(shader.uniform("uAlphaLock"), 0)
                    GLES30.glUniform1i(shader.uniform("uHasLayerMask"), if (topMaskTex != null) 1 else 0)
                    GLES30.glUniform1i(shader.uniform("uHasClippingMask"), if (topModel.clippingMask) 1 else 0)
                    GLES30.glUniform1f(shader.uniform("uClipBaseAlphaScale"), 1f)
                    GLES30.glUniform1i(shader.uniform("uHasClipBaseMask"), 0)
                    GLES30.glUniform1i(shader.uniform("uHasSelectionMask"), 0)

                    drawFullscreenQuad()
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

                    bottomTex.copyFrom(tempTex)
                    val afterRaw = bottomTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                    history.pushPixelPatch(
                        layerId = bottomLayerId,
                        x = 0,
                        y = 0,
                        width = canvasWidth,
                        height = canvasHeight,
                        beforeRaw = beforeRaw,
                        afterRaw = afterRaw,
                    )
                    onHistoryChanged(history.canUndo, history.canRedo)
                    onCanvasModified()
                    emitLayerThumbnail(bottomLayerId)
                    markCompositePreviewDirty(force = true)
                }
            }
            onMerged()
        }
    }

    fun flattenLayers(
        targetLayerId: String,
        onFlattened: () -> Unit = {},
    ) {
        enqueueGl {
            cancelActiveInteractionsInternal()
            if (canvasWidth > 0 && canvasHeight > 0) {
                val targetTex = layerTextures.getOrPut(targetLayerId) {
                    GlLayerTexture(canvasWidth, canvasHeight)
                }
                val beforeRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)

                // Composite all visible layers over transparent so the Background row stays independent
                val prevBgVisible = backgroundVisible
                backgroundVisible = false
                val flattenedComp = compositeLayersOnGpu()
                backgroundVisible = prevBgVisible

                if (flattenedComp != null) {
                    targetTex.copyFrom(flattenedComp)
                } else {
                    targetTex.clear(0f, 0f, 0f, 0f)
                }

                // Target layer mask has been baked into the flattened composite
                layerMaskTextures.remove(targetLayerId)?.release()
                if (editingMaskForLayerId == targetLayerId) {
                    editingMaskForLayerId = null
                }
                onLayerMaskThumbnailUpdated?.invoke(targetLayerId, null)

                val afterRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                history.pushPixelPatch(
                    layerId = targetLayerId,
                    x = 0,
                    y = 0,
                    width = canvasWidth,
                    height = canvasHeight,
                    beforeRaw = beforeRaw,
                    afterRaw = afterRaw,
                )
                onHistoryChanged(history.canUndo, history.canRedo)
                onCanvasModified()
                emitLayerThumbnail(targetLayerId)
                markCompositePreviewDirty(force = true)
            }
            onFlattened()
        }
    }

    fun importBitmapToLayer(
        layerId: String,
        bitmap: Bitmap,
        recycleSource: Boolean = false,
        onImported: (() -> Unit)? = null,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        enqueueGl {
            if (canvasWidth <= 0 || canvasHeight <= 0 || bitmap.isRecycled) return@enqueueGl
            val tex = layerTextures.getOrPut(layerId) { GlLayerTexture(canvasWidth, canvasHeight) }
            val beforeRaw = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)

            val fitted = Bitmap.createBitmap(canvasWidth, canvasHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(fitted)
            val scale = min(
                canvasWidth.toFloat() / bitmap.width.toFloat(),
                canvasHeight.toFloat() / bitmap.height.toFloat(),
            )
            val dstW = bitmap.width * scale
            val dstH = bitmap.height * scale
            val left = (canvasWidth - dstW) * 0.5f
            val top = (canvasHeight - dstH) * 0.5f
            val dstRect = RectF(left, top, left + dstW, top + dstH)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(bitmap, null, dstRect, paint)

            tex.uploadBitmap(fitted)
            fitted.recycle()
            if (recycleSource && !bitmap.isRecycled) {
                bitmap.recycle()
            }

            val afterRaw = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            history.pushPixelPatch(layerId, 0, 0, canvasWidth, canvasHeight, beforeRaw, afterRaw)
            onHistoryChanged(history.canUndo, history.canRedo)
            onCanvasModified()
            emitLayerThumbnail(layerId)
            markCompositePreviewDirty(force = true)
            onImported?.invoke()
        }
    }

    /**
     * Uploads a rasterized Text layer bitmap onto [layerId] with Undo history recording.
     */
    fun renderTextBitmapToLayer(
        layerId: String,
        bitmap: Bitmap,
        recycleSource: Boolean = true,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        enqueueGl {
            if (canvasWidth <= 0 || canvasHeight <= 0 || bitmap.isRecycled) return@enqueueGl
            val tex = layerTextures.getOrPut(layerId) { GlLayerTexture(canvasWidth, canvasHeight) }
            val beforeRaw = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)

            tex.uploadBitmap(bitmap)
            if (recycleSource && !bitmap.isRecycled) {
                bitmap.recycle()
            }

            val afterRaw = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            history.pushPixelPatch(layerId, 0, 0, canvasWidth, canvasHeight, beforeRaw, afterRaw)
            onHistoryChanged(history.canUndo, history.canRedo)
            onCanvasModified()
            emitLayerThumbnail(layerId)
            markCompositePreviewDirty(force = true)
        }
    }

    // -------------------------------------------------------------------------
    // Selection Mask API
    // -------------------------------------------------------------------------

    /**
     * Uploads a single-channel top-down selection alpha mask (`0` or `0xFF`, length `width * height`)
     * to a GL_R8 texture so strokes, fills, filters, liquify, and transform respect the selection.
     */
    fun setSelectionMask(maskAlpha: ByteArray, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || maskAlpha.size < width * height) return
        val copy = maskAlpha.copyOf(width * height)
        enqueueGl {
            // Flip rows top-down -> GL bottom-up to match GlLayerTexture UV orientation
            val flipped = ByteArray(width * height)
            for (row in 0 until height) {
                val srcOff = (height - 1 - row) * width
                val dstOff = row * width
                System.arraycopy(copy, srcOff, flipped, dstOff, width)
            }

            if (selectionMaskTexId == 0) {
                selectionMaskTexId = createR8Texture(width, height, flipped, linear = false)
            } else {
                uploadR8Texture(selectionMaskTexId, width, height, flipped, linear = false)
            }
            selectionMaskWidth = width
            selectionMaskHeight = height
            hasSelectionMask = true
        }
    }

    fun clearSelectionMask() {
        enqueueGl {
            hasSelectionMask = false
        }
    }

    /**
     * Reads the active layer's premultiplied RGBA8 pixels in GL bottom-up order (matches
     * `SelectionEngine.rasterizeMagicWand(..., glBottomUp = true)`).
     */
    fun readActiveLayerRgba(onRead: (ByteArray, Int, Int) -> Unit) {
        enqueueGl {
            if (canvasWidth <= 0 || canvasHeight <= 0) return@enqueueGl
            val tex = layerTextures[activeLayerId] ?: return@enqueueGl
            val rgba = tex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            onRead(rgba, canvasWidth, canvasHeight)
        }
    }

    /**
     * Fills the active selection (or entire active layer if no selection is active) with [colorArgb]
     * respecting Alpha Lock and recording an Undo patch.
     */
    fun fillSelection(colorArgb: Int) {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) return@enqueueGl

            val targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures.containsKey(activeLayerId)
            val targetTex = if (targetingMask) layerMaskTextures[activeLayerId] else layerTextures[activeLayerId]
            val stTex = strokeTexture
            val tempTex = bakeTempTexture
            val shader = strokeBakeShader
            if (targetTex == null || stTex == null || tempTex == null || shader == null) return@enqueueGl

            val beforeRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)

            val a = Color.alpha(colorArgb) / 255f
            val r = Color.red(colorArgb) / 255f
            val g = Color.green(colorArgb) / 255f
            val b = Color.blue(colorArgb) / 255f
            if (targetingMask) {
                val gray = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f)
                stTex.clear(gray * a, gray * a, gray * a, a)
            } else {
                stTex.clear(r * a, g * a, b * a, a)
            }

            bakeTextureWithStroke(
                baseTex = targetTex,
                stTex = stTex,
                dstTempTex = tempTex,
                strokeOpacity = 1f,
                isEraser = false,
                alphaLock = !targetingMask && activeModel.alphaLock,
                shader = shader,
            )

            targetTex.copyFrom(tempTex)
            stTex.clear(0f, 0f, 0f, 0f)

            val afterRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            val historyId = if (targetingMask) "$MASK_UNDO_PREFIX$activeLayerId" else activeLayerId
            history.pushPixelPatch(
                layerId = historyId,
                x = 0,
                y = 0,
                width = canvasWidth,
                height = canvasHeight,
                beforeRaw = beforeRaw,
                afterRaw = afterRaw,
            )
            onHistoryChanged(history.canUndo, history.canRedo)
            onCanvasModified()
            if (targetingMask) {
                emitLayerMaskThumbnail(activeLayerId)
            } else {
                emitLayerThumbnail(activeLayerId)
            }
            markCompositePreviewDirty(force = true)
        }
    }

    // -------------------------------------------------------------------------
    // Live GPU Adjustments & Filters Session (HSB, Curves, Gaussian Blur, Sharpen)
    // -------------------------------------------------------------------------

    fun beginFilterPreview() {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) return@enqueueGl
            val targetTex = layerTextures[activeLayerId] ?: return@enqueueGl
            if (canvasWidth <= 0 || canvasHeight <= 0) return@enqueueGl

            releaseSessionScratchBuffers()
            sessionBackupTex = GlLayerTexture(canvasWidth, canvasHeight).apply { copyFrom(targetTex) }
            isFilterSessionActive = true
            filterTargetLayerId = activeLayerId
        }
    }

    fun updateFilterPreview(params: FilterPreviewParams) {
        enqueueGl {
            if (!isFilterSessionActive) return@enqueueGl
            val backupTex = sessionBackupTex ?: return@enqueueGl
            val targetTex = layerTextures[filterTargetLayerId] ?: return@enqueueGl
            val tempTex = bakeTempTexture ?: return@enqueueGl
            val scratchTex = strokeTexture ?: return@enqueueGl

            if (params.isIdentity) {
                targetTex.copyFrom(backupTex)
                markCompositePreviewDirty(force = false)
                return@enqueueGl
            }

            var currentSrc: GlLayerTexture = backupTex
            val selTexId = activeSelectionTexId()
            val selFlag = if (hasSelectionMask) 1 else 0

            // 1. HSB + Tone Curve LUT pass
            val hasHsb = abs(params.hueDegrees) >= 0.01f ||
                abs(params.saturation) >= 0.01f ||
                abs(params.brightness) >= 0.01f
            val hasCurve = params.toneCurve != PressureCurve.LINEAR
            if (hasHsb || hasCurve) {
                val hsbShader = filterHsbCurvesShader
                if (hsbShader != null) {
                    if (hasCurve && curveLutTexId != 0) {
                        uploadR8Texture(curveLutTexId, 256, 1, params.buildToneCurveLut256(), linear = true)
                    }
                    tempTex.bindFbo()
                    GLES30.glDisable(GLES30.GL_BLEND)
                    hsbShader.use()

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentSrc.textureId)
                    GLES30.glUniform1i(hsbShader.uniform("uSourceTex"), 0)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (curveLutTexId != 0) curveLutTexId else fallbackWhiteMaskTexId)
                    GLES30.glUniform1i(hsbShader.uniform("uCurveLutTex"), 1)

                    GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selTexId)
                    GLES30.glUniform1i(hsbShader.uniform("uSelectionMaskTex"), 2)

                    GLES30.glUniform1i(hsbShader.uniform("uHasSelectionMask"), selFlag)
                    GLES30.glUniform1f(hsbShader.uniform("uHueShift"), params.hueDegrees)
                    GLES30.glUniform1f(hsbShader.uniform("uSaturation"), params.saturation)
                    GLES30.glUniform1f(hsbShader.uniform("uBrightness"), params.brightness)
                    GLES30.glUniform1i(hsbShader.uniform("uHasCurve"), if (hasCurve) 1 else 0)

                    drawFullscreenQuad()
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    currentSrc = tempTex
                }
            }

            // 2. Separable 2-pass Gaussian Blur (Horizontal -> Vertical)
            if (params.blurRadiusPx >= 0.05f) {
                val blurShader = filterBlurShader
                if (blurShader != null) {
                    val texelW = 1f / canvasWidth.toFloat()
                    val texelH = 1f / canvasHeight.toFloat()

                    // Pass 1 (H): currentSrc -> scratchTex
                    scratchTex.bindFbo()
                    GLES30.glDisable(GLES30.GL_BLEND)
                    blurShader.use()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentSrc.textureId)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                    GLES30.glUniform1i(blurShader.uniform("uSourceTex"), 0)
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selTexId)
                    GLES30.glUniform1i(blurShader.uniform("uSelectionMaskTex"), 1)
                    GLES30.glUniform1i(blurShader.uniform("uHasSelectionMask"), selFlag)
                    GLES30.glUniform2f(blurShader.uniform("uTexelSize"), texelW, texelH)
                    GLES30.glUniform2f(blurShader.uniform("uDirection"), 1f, 0f)
                    GLES30.glUniform1f(blurShader.uniform("uRadius"), params.blurRadiusPx)
                    drawFullscreenQuad()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentSrc.textureId)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)

                    // Pass 2 (V): scratchTex -> tempTex
                    tempTex.bindFbo()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, scratchTex.textureId)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                    GLES30.glUniform2f(blurShader.uniform("uDirection"), 0f, 1f)
                    drawFullscreenQuad()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, scratchTex.textureId)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

                    currentSrc = tempTex
                }
            }

            // 3. Unsharp / Sharpen pass
            if (params.sharpenStrength >= 0.01f) {
                val sharpShader = filterSharpenShader
                if (sharpShader != null) {
                    val dstTex = if (currentSrc === tempTex) scratchTex else tempTex
                    dstTex.bindFbo()
                    GLES30.glDisable(GLES30.GL_BLEND)
                    sharpShader.use()
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentSrc.textureId)
                    GLES30.glUniform1i(sharpShader.uniform("uSourceTex"), 0)
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selTexId)
                    GLES30.glUniform1i(sharpShader.uniform("uSelectionMaskTex"), 1)
                    GLES30.glUniform1i(sharpShader.uniform("uHasSelectionMask"), selFlag)
                    GLES30.glUniform2f(sharpShader.uniform("uTexelSize"), 1f / canvasWidth.toFloat(), 1f / canvasHeight.toFloat())
                    GLES30.glUniform1f(sharpShader.uniform("uStrength"), params.sharpenStrength)
                    drawFullscreenQuad()
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    currentSrc = dstTex
                }
            }

            targetTex.copyFrom(currentSrc)
            scratchTex.clear(0f, 0f, 0f, 0f)
            markCompositePreviewDirty(force = false)
        }
    }

    fun commitFilterPreview() {
        enqueueGl {
            if (!isFilterSessionActive) return@enqueueGl
            val backupTex = sessionBackupTex
            val targetTex = layerTextures[filterTargetLayerId]
            if (backupTex != null && targetTex != null) {
                val beforeRaw = backupTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                val afterRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                history.pushPixelPatch(
                    layerId = filterTargetLayerId,
                    x = 0,
                    y = 0,
                    width = canvasWidth,
                    height = canvasHeight,
                    beforeRaw = beforeRaw,
                    afterRaw = afterRaw,
                )
                onHistoryChanged(history.canUndo, history.canRedo)
                onCanvasModified()
                emitLayerThumbnail(filterTargetLayerId)
                markCompositePreviewDirty(force = true)
            }
            isFilterSessionActive = false
            filterTargetLayerId = ""
            releaseSessionScratchBuffers()
        }
    }

    fun cancelFilterPreview() {
        enqueueGl {
            cancelFilterSessionInternal()
        }
    }

    // -------------------------------------------------------------------------
    // Interactive GPU Liquify Session
    // -------------------------------------------------------------------------

    fun beginLiquifySession() {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) return@enqueueGl
            val targetTex = layerTextures[activeLayerId] ?: return@enqueueGl
            val tempTex = bakeTempTexture ?: return@enqueueGl
            if (canvasWidth <= 0 || canvasHeight <= 0) return@enqueueGl

            releaseSessionScratchBuffers()
            sessionBackupTex = GlLayerTexture(canvasWidth, canvasHeight).apply { copyFrom(targetTex) }
            tempTex.copyFrom(targetTex)
            isLiquifySessionActive = true
            liquifyTargetLayerId = activeLayerId
            resetDirtyBounds()
        }
    }

    fun applyLiquifyDab(
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float,
        radius: Float,
        strength: Float,
        mode: LiquifyMode,
    ) {
        enqueueGl {
            if (!isLiquifySessionActive) return@enqueueGl
            val targetTex = layerTextures[liquifyTargetLayerId] ?: return@enqueueGl
            val tempTex = bakeTempTexture ?: return@enqueueGl
            val shader = liquifyShader ?: return@enqueueGl
            if (radius < 1f || strength <= 0.001f) return@enqueueGl

            val pad = radius + 4f
            val minX = floor(cx - pad).toInt().coerceIn(0, canvasWidth)
            val minY = floor(cy - pad).toInt().coerceIn(0, canvasHeight)
            val maxX = ceil(cx + pad).toInt().coerceIn(0, canvasWidth)
            val maxY = ceil(cy + pad).toInt().coerceIn(0, canvasHeight)
            if (maxX <= minX || maxY <= minY) return@enqueueGl

            val glMinY = canvasHeight - maxY
            val glMaxY = canvasHeight - minY
            val scissorW = maxX - minX
            val scissorH = maxY - minY

            tempTex.bindFbo()
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
            GLES30.glScissor(minX, glMinY, scissorW, scissorH)

            shader.use()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetTex.textureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glUniform1i(shader.uniform("uSourceTex"), 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
            GLES30.glUniform1i(shader.uniform("uSelectionMaskTex"), 1)
            GLES30.glUniform1i(shader.uniform("uHasSelectionMask"), if (hasSelectionMask) 1 else 0)

            GLES30.glUniform2f(shader.uniform("uCanvasSize"), canvasWidth.toFloat(), canvasHeight.toFloat())
            GLES30.glUniform2f(shader.uniform("uCenter"), cx, cy)
            GLES30.glUniform2f(shader.uniform("uDelta"), dx, dy)
            GLES30.glUniform1f(shader.uniform("uRadius"), radius)
            GLES30.glUniform1f(shader.uniform("uStrength"), strength.coerceIn(0f, 1f))
            GLES30.glUniform1i(shader.uniform("uMode"), mode.shaderId)

            drawFullscreenQuad()

            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetTex.textureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)

            // Copy only the warped dab bounding box from tempTex back to targetTex
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, tempTex.fboId)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, targetTex.fboId)
            GLES30.glBlitFramebuffer(
                minX, glMinY, maxX, glMaxY,
                minX, glMinY, maxX, glMaxY,
                GLES30.GL_COLOR_BUFFER_BIT,
                GLES30.GL_NEAREST,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

            strokeDirtyMinX = min(strokeDirtyMinX, minX.toFloat())
            strokeDirtyMinY = min(strokeDirtyMinY, minY.toFloat())
            strokeDirtyMaxX = max(strokeDirtyMaxX, maxX.toFloat())
            strokeDirtyMaxY = max(strokeDirtyMaxY, maxY.toFloat())
            markCompositePreviewDirty(force = false)
        }
    }

    fun commitLiquifySession() {
        enqueueGl {
            if (!isLiquifySessionActive) return@enqueueGl
            val backupTex = sessionBackupTex
            val targetTex = layerTextures[liquifyTargetLayerId]
            if (backupTex != null && targetTex != null &&
                strokeDirtyMinX <= strokeDirtyMaxX && strokeDirtyMinY <= strokeDirtyMaxY
            ) {
                val minX = floor(strokeDirtyMinX).toInt().coerceIn(0, canvasWidth - 1)
                val minY = floor(strokeDirtyMinY).toInt().coerceIn(0, canvasHeight - 1)
                val maxX = ceil(strokeDirtyMaxX).toInt().coerceIn(minX + 1, canvasWidth)
                val maxY = ceil(strokeDirtyMaxY).toInt().coerceIn(minY + 1, canvasHeight)
                val patchW = maxX - minX
                val patchH = maxY - minY
                if (patchW > 0 && patchH > 0) {
                    val beforeRaw = backupTex.readSubRegionGlOrder(minX, minY, patchW, patchH)
                    val afterRaw = targetTex.readSubRegionGlOrder(minX, minY, patchW, patchH)
                    history.pushPixelPatch(
                        layerId = liquifyTargetLayerId,
                        x = minX,
                        y = minY,
                        width = patchW,
                        height = patchH,
                        beforeRaw = beforeRaw,
                        afterRaw = afterRaw,
                    )
                    onHistoryChanged(history.canUndo, history.canRedo)
                    onCanvasModified()
                    emitLayerThumbnail(liquifyTargetLayerId)
                    markCompositePreviewDirty(force = true)
                }
            }
            isLiquifySessionActive = false
            liquifyTargetLayerId = ""
            releaseSessionScratchBuffers()
        }
    }

    fun cancelLiquifySession() {
        enqueueGl {
            cancelLiquifySessionInternal()
        }
    }

    // -------------------------------------------------------------------------
    // Live GPU Free Transform Session (Uniform / Free / 4-Corner Distort)
    // -------------------------------------------------------------------------

    fun beginTransformSession() {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) return@enqueueGl
            val targetTex = layerTextures[activeLayerId] ?: return@enqueueGl
            if (canvasWidth <= 0 || canvasHeight <= 0) return@enqueueGl

            releaseSessionScratchBuffers()
            val backup = GlLayerTexture(canvasWidth, canvasHeight).apply { copyFrom(targetTex) }
            sessionBackupTex = backup
            isTransformSessionActive = true
            transformTargetLayerId = activeLayerId
            transformUsedSelection = hasSelectionMask && maskExtractShader != null

            if (transformUsedSelection) {
                val bg = GlLayerTexture(canvasWidth, canvasHeight)
                val cutout = GlLayerTexture(canvasWidth, canvasHeight)
                extractMaskedRegion(backup, bg, invertMask = true)
                extractMaskedRegion(backup, cutout, invertMask = false)
                transformBgTex = bg
                transformCutoutTex = cutout
            }
        }
    }

    fun updateTransformPreview(state: LayerTransformState) {
        enqueueGl {
            if (!isTransformSessionActive) return@enqueueGl
            val targetTex = layerTextures[transformTargetLayerId] ?: return@enqueueGl
            val shader = transformQuadShader ?: return@enqueueGl
            if (transformGridVbo == 0) return@enqueueGl

            val srcTex = if (transformUsedSelection) {
                transformCutoutTex ?: return@enqueueGl
            } else {
                sessionBackupTex ?: return@enqueueGl
            }

            // Reset destination to stationary unselected background (or transparent for full-layer transform)
            if (transformUsedSelection) {
                transformBgTex?.let { targetTex.copyFrom(it) } ?: targetTex.clear(0f, 0f, 0f, 0f)
            } else {
                targetTex.clear(0f, 0f, 0f, 0f)
            }

            val cw = canvasWidth.coerceAtLeast(1).toFloat()
            val ch = canvasHeight.coerceAtLeast(1).toFloat()
            val hasValidSrcRect = state.srcWidth >= 1f && state.srcHeight >= 1f
            val uMin = if (hasValidSrcRect) (state.srcLeft / cw).coerceIn(0f, 1f) else 0f
            val uMax = if (hasValidSrcRect) (state.srcRight / cw).coerceIn(0f, 1f) else 1f
            val vMax = if (hasValidSrcRect) (1f - state.srcTop / ch).coerceIn(0f, 1f) else 1f
            val vMin = if (hasValidSrcRect) (1f - state.srcBottom / ch).coerceIn(0f, 1f) else 0f

            val corners = state.computeQuadCorners()
            if (corners.size < 8) return@enqueueGl

            targetTex.bindFbo()
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

            shader.use()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex.textureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glUniform1i(shader.uniform("uSourceTex"), 0)

            GLES30.glUniform2f(shader.uniform("uCanvasSize"), cw, ch)
            GLES30.glUniform2f(shader.uniform("uCornerTL"), corners[0], corners[1])
            GLES30.glUniform2f(shader.uniform("uCornerTR"), corners[2], corners[3])
            GLES30.glUniform2f(shader.uniform("uCornerBR"), corners[4], corners[5])
            GLES30.glUniform2f(shader.uniform("uCornerBL"), corners[6], corners[7])
            GLES30.glUniform4f(shader.uniform("uSrcUvRect"), uMin, vMin, uMax, vMax)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, transformGridVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glVertexAttribDivisor(0, 0)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, TRANSFORM_GRID_VERTEX_COUNT)

            GLES30.glDisableVertexAttribArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex.textureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

            markCompositePreviewDirty(force = false)
        }
    }

    fun commitTransformSession() {
        enqueueGl {
            if (!isTransformSessionActive) return@enqueueGl
            val backupTex = sessionBackupTex
            val targetTex = layerTextures[transformTargetLayerId]
            if (backupTex != null && targetTex != null) {
                val beforeRaw = backupTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                val afterRaw = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
                history.pushPixelPatch(
                    layerId = transformTargetLayerId,
                    x = 0,
                    y = 0,
                    width = canvasWidth,
                    height = canvasHeight,
                    beforeRaw = beforeRaw,
                    afterRaw = afterRaw,
                )
                onHistoryChanged(history.canUndo, history.canRedo)
                onCanvasModified()
                emitLayerThumbnail(transformTargetLayerId)
                markCompositePreviewDirty(force = true)
            }
            isTransformSessionActive = false
            transformTargetLayerId = ""
            transformUsedSelection = false
            releaseSessionScratchBuffers()
        }
    }

    fun cancelTransformSession() {
        enqueueGl {
            cancelTransformSessionInternal()
        }
    }

    // -------------------------------------------------------------------------
    // Viewport Transform & Flip View
    // -------------------------------------------------------------------------

    fun applyViewportGesture(
        panDx: Float,
        panDy: Float,
        zoomFactor: Float,
        rotationDeltaRad: Float,
        pivotX: Float,
        pivotY: Float,
    ) {
        transform = transform.applyGesture(panDx, panDy, zoomFactor, rotationDeltaRad, pivotX, pivotY)
        onTransformChanged(transform)
        requestRender()
    }

    fun resetViewportFit(resetFlip: Boolean = false) {
        transform = transform.fitToViewport(resetFlip = resetFlip)
        onTransformChanged(transform)
        requestRender()
    }

    fun toggleFlipHorizontal() {
        transform = transform.copy(flipHorizontal = !transform.flipHorizontal)
        onTransformChanged(transform)
        requestRender()
    }

    fun toggleFlipVertical() {
        transform = transform.copy(flipVertical = !transform.flipVertical)
        onTransformChanged(transform)
        requestRender()
    }

    // -------------------------------------------------------------------------
    // Brush & Eraser Stroke Pipeline (+ Symmetry, Assisted Guides, QuickShape)
    // -------------------------------------------------------------------------

    fun beginStroke(point: StrokePoint, brush: BrushConfig, colorArgb: Int) {
        enqueueGl {
            if (isSmudgeInProgress) {
                cancelSmudgeInternal()
            }
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) {
                return@enqueueGl
            }

            val stTex = strokeTexture ?: return@enqueueGl
            stTex.clear(0f, 0f, 0f, 0f)

            val paintingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures.containsKey(activeLayerId)
            isStrokeTargetingMask = paintingMask
            isQuickShapeLocked = false
            strokeAnchorPoint = point

            val clampedBrush = brush.clamped()
            activeStrokeBrush = clampedBrush

            val r = Color.red(colorArgb) / 255f
            val g = Color.green(colorArgb) / 255f
            val b = Color.blue(colorArgb) / 255f
            activeStrokeColorRgb = if (paintingMask) {
                val gray = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f)
                floatArrayOf(gray, gray, gray)
            } else {
                floatArrayOf(r, g, b)
            }

            strokeSmoother = StrokeSmoother(clampedBrush)
            isStrokeInProgress = true
            resetDirtyBounds()

            val baseStamps = strokeSmoother!!.begin(point)
            val mirroredStamps = SymmetryTransform.mirrorStamps(baseStamps, guideConfig, canvasWidth, canvasHeight)
            renderStampsToStrokeFbo(mirroredStamps, clampedBrush)
        }
    }

    fun continueStroke(points: List<StrokePoint>) {
        if (points.isEmpty()) return
        enqueueGl {
            if (!isStrokeInProgress || isQuickShapeLocked) return@enqueueGl
            val smoother = strokeSmoother ?: return@enqueueGl
            val brush = activeStrokeBrush ?: return@enqueueGl
            val baseStamps = ArrayList<BrushStamp>(points.size * 2)
            for (rawPt in points) {
                val pt = SymmetryTransform.snapPointToGuide(
                    point = rawPt,
                    anchorPoint = strokeAnchorPoint,
                    config = guideConfig,
                    canvasW = canvasWidth,
                    canvasH = canvasHeight,
                )
                baseStamps.addAll(smoother.addPoint(pt))
            }
            if (baseStamps.isNotEmpty()) {
                val mirroredStamps = SymmetryTransform.mirrorStamps(
                    baseStamps,
                    guideConfig,
                    canvasWidth,
                    canvasHeight,
                )
                renderStampsToStrokeFbo(mirroredStamps, brush)
            }
        }
    }

    /**
     * Replaces the current in-progress live stroke buffer with a clean snapped QuickShape path
     * before [endStroke] bakes it into the active layer.
     */
    fun applyQuickShape(snappedPoints: List<StrokePoint>) {
        if (snappedPoints.isEmpty()) return
        enqueueGl {
            if (!isStrokeInProgress) return@enqueueGl
            val brush = activeStrokeBrush ?: return@enqueueGl
            val stTex = strokeTexture ?: return@enqueueGl

            stTex.clear(0f, 0f, 0f, 0f)
            resetDirtyBounds()

            // Zero StreamLine & taper preserves crisp geometric corners & seamless closed shapes
            val qsSmoother = StrokeSmoother(brush.copy(streamLine = 0f, taperStart = 0f, taperEnd = 0f))
            val baseStamps = ArrayList<BrushStamp>(snappedPoints.size * 2)
            baseStamps.addAll(qsSmoother.begin(snappedPoints[0]))
            for (i in 1 until snappedPoints.size) {
                baseStamps.addAll(qsSmoother.addPoint(snappedPoints[i]))
            }
            baseStamps.addAll(qsSmoother.end())

            if (baseStamps.isNotEmpty()) {
                val mirroredStamps = SymmetryTransform.mirrorStamps(
                    baseStamps,
                    guideConfig,
                    canvasWidth,
                    canvasHeight,
                )
                renderStampsToStrokeFbo(mirroredStamps, brush)
            }
            isQuickShapeLocked = true
        }
    }

    fun endStroke(endPoint: StrokePoint? = null) {
        enqueueGl {
            if (!isStrokeInProgress) return@enqueueGl
            val smoother = strokeSmoother
            val brush = activeStrokeBrush
            if (smoother != null && brush != null) {
                if (!isQuickShapeLocked) {
                    val snappedEnd = endPoint?.let {
                        SymmetryTransform.snapPointToGuide(
                            point = it,
                            anchorPoint = strokeAnchorPoint,
                            config = guideConfig,
                            canvasW = canvasWidth,
                            canvasH = canvasHeight,
                        )
                    }
                    val tail = smoother.end(snappedEnd)
                    if (tail.isNotEmpty()) {
                        val mirroredTail = SymmetryTransform.mirrorStamps(
                            tail,
                            guideConfig,
                            canvasWidth,
                            canvasHeight,
                        )
                        renderStampsToStrokeFbo(mirroredTail, brush)
                    }
                }
                bakeStrokeIntoActiveLayer(brush)
            }
            strokeTexture?.clear(0f, 0f, 0f, 0f)
            isStrokeInProgress = false
            isStrokeTargetingMask = false
            isQuickShapeLocked = false
            strokeAnchorPoint = null
            strokeSmoother = null
            activeStrokeBrush = null
        }
    }

    /**
     * Cancels an in-progress stroke (e.g., when a second finger lands for pinch-zoom).
     * Leaves the active layer completely untouched.
     */
    fun cancelStroke() {
        enqueueGl {
            cancelStrokeInternal()
        }
    }

    // -------------------------------------------------------------------------
    // GPU Smudge Tool Pipeline
    // -------------------------------------------------------------------------

    fun beginSmudge(point: StrokePoint, brush: BrushConfig) {
        enqueueGl {
            if (isStrokeInProgress) {
                cancelStrokeInternal()
            }
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) {
                return@enqueueGl
            }

            val targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures.containsKey(activeLayerId)
            val targetTex = if (targetingMask) layerMaskTextures[activeLayerId] else layerTextures[activeLayerId]
            val backupTex = strokeTexture
            val workTex = bakeTempTexture
            if (targetTex == null || backupTex == null || workTex == null) return@enqueueGl

            // Keep pristine pre-smudge snapshot in strokeTexture for cancel & Undo dirty-rect diff
            backupTex.copyFrom(targetTex)
            // Keep ping-pong scratch buffer synced with targetTex so sub-rect blits stay exact
            workTex.copyFrom(targetTex)

            val clampedBrush = brush.clamped()
            activeSmudgeBrush = clampedBrush
            smudgeSmoother = StrokeSmoother(clampedBrush)
            isSmudgeInProgress = true
            isSmudgeTargetingMask = targetingMask
            smudgeTargetLayerId = activeLayerId
            smudgeAnchorPoint = point
            resetDirtyBounds()

            val initialStamps = SymmetryTransform.mirrorStamps(
                smudgeSmoother!!.begin(point),
                guideConfig,
                canvasWidth,
                canvasHeight,
            )
            smudgeLastPositions.clear()
            for (s in initialStamps) {
                smudgeLastPositions.add(s.x to s.y)
            }
        }
    }

    fun continueSmudge(points: List<StrokePoint>) {
        if (points.isEmpty()) return
        enqueueGl {
            if (!isSmudgeInProgress) return@enqueueGl
            val smoother = smudgeSmoother ?: return@enqueueGl
            val brush = activeSmudgeBrush ?: return@enqueueGl
            val baseStamps = ArrayList<BrushStamp>(points.size * 2)
            for (rawPt in points) {
                val pt = SymmetryTransform.snapPointToGuide(
                    point = rawPt,
                    anchorPoint = smudgeAnchorPoint,
                    config = guideConfig,
                    canvasW = canvasWidth,
                    canvasH = canvasHeight,
                )
                baseStamps.addAll(smoother.addPoint(pt))
            }
            if (baseStamps.isNotEmpty()) {
                applySmudgeStamps(baseStamps, brush)
            }
        }
    }

    fun endSmudge(endPoint: StrokePoint? = null) {
        enqueueGl {
            if (!isSmudgeInProgress) return@enqueueGl
            val smoother = smudgeSmoother
            val brush = activeSmudgeBrush
            if (smoother != null && brush != null) {
                val snappedEnd = endPoint?.let {
                    SymmetryTransform.snapPointToGuide(
                        point = it,
                        anchorPoint = smudgeAnchorPoint,
                        config = guideConfig,
                        canvasW = canvasWidth,
                        canvasH = canvasHeight,
                    )
                }
                val tail = smoother.end(snappedEnd)
                if (tail.isNotEmpty()) {
                    applySmudgeStamps(tail, brush)
                }
            }

            commitSmudgeUndoPatch()
            strokeTexture?.clear(0f, 0f, 0f, 0f)
            isSmudgeInProgress = false
            isSmudgeTargetingMask = false
            smudgeTargetLayerId = ""
            smudgeAnchorPoint = null
            smudgeSmoother = null
            activeSmudgeBrush = null
            smudgeLastPositions.clear()
        }
    }

    fun cancelSmudge() {
        enqueueGl {
            cancelSmudgeInternal()
        }
    }

    // -------------------------------------------------------------------------
    // Flood Fill / ColorDrop
    // -------------------------------------------------------------------------

    fun applyFloodFill(
        canvasX: Float,
        canvasY: Float,
        colorArgb: Int,
        tolerance: Float,
        referenceLayerId: String? = null,
    ) {
        enqueueGl {
            cancelActiveInteractionsInternal()
            val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return@enqueueGl
            if (!isLayerEditable(activeModel)) {
                return@enqueueGl
            }
            val startX = canvasX.toInt()
            val startY = canvasY.toInt()
            if (startX !in 0 until canvasWidth || startY !in 0 until canvasHeight) return@enqueueGl

            val targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures.containsKey(activeLayerId)
            val targetTex = if (targetingMask) layerMaskTextures[activeLayerId] else layerTextures[activeLayerId]
            if (targetTex == null) return@enqueueGl

            val effectiveColorArgb = if (targetingMask) {
                val gray = (
                    0.299f * Color.red(colorArgb) +
                        0.587f * Color.green(colorArgb) +
                        0.114f * Color.blue(colorArgb)
                    ).toInt().coerceIn(0, 255)
                Color.rgb(gray, gray, gray)
            } else {
                colorArgb
            }

            val targetRgba = targetTex.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            val referenceRgba = if (!targetingMask && referenceLayerId != null && referenceLayerId != activeLayerId) {
                layerTextures[referenceLayerId]?.readSubRegionGlOrder(0, 0, canvasWidth, canvasHeight)
            } else {
                null
            }

            val result = FloodFillEngine.floodFill(
                targetRgba = targetRgba,
                referenceRgba = referenceRgba,
                width = canvasWidth,
                height = canvasHeight,
                startX = startX,
                startY = startY,
                fillColorArgb = effectiveColorArgb,
                tolerance = tolerance,
                glBottomUp = true,
            ) ?: return@enqueueGl

            targetTex.writeSubRegionGlOrder(
                canvasX = result.x,
                canvasY = result.y,
                regionW = result.width,
                regionH = result.height,
                rgbaBytes = result.patchedRegionRgba,
            )

            val historyId = if (targetingMask) "$MASK_UNDO_PREFIX$activeLayerId" else activeLayerId
            history.pushPixelPatch(
                layerId = historyId,
                x = result.x,
                y = result.y,
                width = result.width,
                height = result.height,
                beforeRaw = result.beforeRegionRgba,
                afterRaw = result.patchedRegionRgba,
            )
            onHistoryChanged(history.canUndo, history.canRedo)
            onCanvasModified()
            if (targetingMask) {
                emitLayerMaskThumbnail(activeLayerId)
            } else {
                emitLayerThumbnail(activeLayerId)
            }
            markCompositePreviewDirty(force = true)
        }
    }

    // -------------------------------------------------------------------------
    // Undo / Redo & Eyedropper
    // -------------------------------------------------------------------------

    fun undo() {
        enqueueGl {
            val entry = history.popUndo() ?: return@enqueueGl
            applyHistoryPatch(entry, useBefore = true)
            onHistoryChanged(history.canUndo, history.canRedo)
        }
    }

    fun redo() {
        enqueueGl {
            val entry = history.popRedo() ?: return@enqueueGl
            applyHistoryPatch(entry, useBefore = false)
            onHistoryChanged(history.canUndo, history.canRedo)
        }
    }

    fun pickColorAtCanvas(canvasX: Float, canvasY: Float) {
        enqueueGl {
            val comp = compositeLayersOnGpu() ?: return@enqueueGl
            val ix = canvasX.toInt()
            val iy = canvasY.toInt()
            if (ix in 0 until canvasWidth && iy in 0 until canvasHeight) {
                val argb = comp.readPixelArgb(ix, iy)
                val opaque = Color.rgb(Color.red(argb), Color.green(argb), Color.blue(argb))
                onColorSampled(opaque)
            }
        }
    }

    /**
     * Captures all individual layer bitmaps + composited bitmap on the GL thread for saving or export.
     */
    fun captureSnapshot(
        includeLayers: Boolean,
        includeBackground: Boolean = true,
        onCaptured: (composite: Bitmap?, layerBitmaps: Map<String, Bitmap>) -> Unit,
    ) {
        captureSnapshotInternal(
            includeLayers = includeLayers,
            includeMasks = false,
            includeBackground = includeBackground,
        ) { comp, layersMap, _ ->
            onCaptured(comp, layersMap)
        }
    }

    /**
     * Captures composited bitmap, all individual layer bitmaps, and all optional layer mask bitmaps
     * on the GL thread for full native `.jottix` archive saving.
     */
    fun captureProjectSnapshot(
        includeLayers: Boolean,
        includeBackground: Boolean = true,
        onCaptured: (
            composite: Bitmap?,
            layerBitmaps: Map<String, Bitmap>,
            maskBitmaps: Map<String, Bitmap>,
        ) -> Unit,
    ) {
        captureSnapshotInternal(
            includeLayers = includeLayers,
            includeMasks = includeLayers,
            includeBackground = includeBackground,
            onCaptured = onCaptured,
        )
    }

    private fun captureSnapshotInternal(
        includeLayers: Boolean,
        includeMasks: Boolean,
        includeBackground: Boolean,
        onCaptured: (
            composite: Bitmap?,
            layerBitmaps: Map<String, Bitmap>,
            maskBitmaps: Map<String, Bitmap>,
        ) -> Unit,
    ) {
        enqueueGl {
            val prevBgVisible = backgroundVisible
            backgroundVisible = includeBackground
            val compTex = compositeLayersOnGpu()
            backgroundVisible = prevBgVisible

            val compBmp = compTex?.toBitmap()
            val layersMap = LinkedHashMap<String, Bitmap>()
            val masksMap = LinkedHashMap<String, Bitmap>()
            if (includeLayers) {
                for (layer in layers) {
                    if (layer.type == LayerType.GROUP) continue
                    layerTextures[layer.id]?.let { tex ->
                        layersMap[layer.id] = tex.toBitmap()
                    }
                    if (includeMasks) {
                        layerMaskTextures[layer.id]?.let { mTex ->
                            masksMap[layer.id] = mTex.toBitmap()
                        }
                    }
                }
            }
            onCaptured(compBmp, layersMap, masksMap)
        }
    }

    fun release() {
        enqueueGl {
            cancelActiveInteractionsInternal()
            releaseAllBuffers()
            brushShader?.release()
            smudgeShader?.release()
            strokeBakeShader?.release()
            layerCompositeShader?.release()
            canvasDisplayShader?.release()
            filterHsbCurvesShader?.release()
            filterBlurShader?.release()
            filterSharpenShader?.release()
            liquifyShader?.release()
            transformQuadShader?.release()
            maskExtractShader?.release()
            brushShader = null
            smudgeShader = null
            strokeBakeShader = null
            layerCompositeShader = null
            canvasDisplayShader = null
            filterHsbCurvesShader = null
            filterBlurShader = null
            filterSharpenShader = null
            liquifyShader = null
            transformQuadShader = null
            maskExtractShader = null
            val vbos = intArrayOf(
                fullscreenQuadVbo,
                unitStampQuadVbo,
                canvasQuadVbo,
                stampGeomVbo,
                stampAttrVbo,
                smudgeDeltaVbo,
                transformGridVbo,
            )
            GLES30.glDeleteBuffers(vbos.size, vbos, 0)
            fullscreenQuadVbo = 0
            unitStampQuadVbo = 0
            canvasQuadVbo = 0
            stampGeomVbo = 0
            stampAttrVbo = 0
            smudgeDeltaVbo = 0
            transformGridVbo = 0
            val r8Tex = intArrayOf(selectionMaskTexId, curveLutTexId, fallbackWhiteMaskTexId)
            GLES30.glDeleteTextures(r8Tex.size, r8Tex, 0)
            selectionMaskTexId = 0
            curveLutTexId = 0
            fallbackWhiteMaskTexId = 0
            hasSelectionMask = false
            hasCanvasQuad = false
            isGlReady = false
        }
    }

    // -------------------------------------------------------------------------
    // Internal GPU Passes (GL thread only)
    // -------------------------------------------------------------------------

    private fun resetDirtyBounds() {
        strokeDirtyMinX = Float.POSITIVE_INFINITY
        strokeDirtyMinY = Float.POSITIVE_INFINITY
        strokeDirtyMaxX = Float.NEGATIVE_INFINITY
        strokeDirtyMaxY = Float.NEGATIVE_INFINITY
    }

    private fun cancelStrokeInternal() {
        if (!isStrokeInProgress) return
        strokeTexture?.clear(0f, 0f, 0f, 0f)
        isStrokeInProgress = false
        isStrokeTargetingMask = false
        isQuickShapeLocked = false
        strokeAnchorPoint = null
        strokeSmoother = null
        activeStrokeBrush = null
    }

    private fun cancelSmudgeInternal() {
        if (!isSmudgeInProgress) return
        val targetTex = if (isSmudgeTargetingMask) {
            layerMaskTextures[smudgeTargetLayerId]
        } else {
            layerTextures[smudgeTargetLayerId]
        }
        val backupTex = strokeTexture
        if (targetTex != null && backupTex != null) {
            targetTex.copyFrom(backupTex)
        }
        backupTex?.clear(0f, 0f, 0f, 0f)
        isSmudgeInProgress = false
        isSmudgeTargetingMask = false
        smudgeTargetLayerId = ""
        smudgeAnchorPoint = null
        smudgeSmoother = null
        activeSmudgeBrush = null
        smudgeLastPositions.clear()
    }

    private fun cancelFilterSessionInternal() {
        if (!isFilterSessionActive) return
        val backupTex = sessionBackupTex
        val targetTex = layerTextures[filterTargetLayerId]
        if (backupTex != null && targetTex != null) {
            targetTex.copyFrom(backupTex)
            markCompositePreviewDirty(force = true)
        }
        isFilterSessionActive = false
        filterTargetLayerId = ""
        releaseSessionScratchBuffers()
    }

    private fun cancelLiquifySessionInternal() {
        if (!isLiquifySessionActive) return
        val backupTex = sessionBackupTex
        val targetTex = layerTextures[liquifyTargetLayerId]
        if (backupTex != null && targetTex != null) {
            targetTex.copyFrom(backupTex)
            markCompositePreviewDirty(force = true)
        }
        isLiquifySessionActive = false
        liquifyTargetLayerId = ""
        releaseSessionScratchBuffers()
    }

    private fun cancelTransformSessionInternal() {
        if (!isTransformSessionActive) return
        val backupTex = sessionBackupTex
        val targetTex = layerTextures[transformTargetLayerId]
        if (backupTex != null && targetTex != null) {
            targetTex.copyFrom(backupTex)
            markCompositePreviewDirty(force = true)
        }
        isTransformSessionActive = false
        transformTargetLayerId = ""
        transformUsedSelection = false
        releaseSessionScratchBuffers()
    }

    private fun cancelActiveInteractionsInternal() {
        cancelStrokeInternal()
        cancelSmudgeInternal()
        cancelFilterSessionInternal()
        cancelLiquifySessionInternal()
        cancelTransformSessionInternal()
    }

    private fun applyHistoryPatch(entry: UndoHistoryManager.PixelPatchEntry, useBefore: Boolean) {
        val isMask = entry.layerId.startsWith(MASK_UNDO_PREFIX)
        val realLayerId = if (isMask) entry.layerId.removePrefix(MASK_UNDO_PREFIX) else entry.layerId
        val tex = if (isMask) layerMaskTextures[realLayerId] else layerTextures[realLayerId]
        if (tex != null) {
            val compressed = if (useBefore) entry.beforeCompressed else entry.afterCompressed
            val raw = UndoHistoryManager.decompress(compressed, entry.rawByteCount)
            tex.writeSubRegionGlOrder(entry.x, entry.y, entry.width, entry.height, raw)
            onCanvasModified()
            if (isMask) {
                emitLayerMaskThumbnail(realLayerId)
            } else {
                emitLayerThumbnail(realLayerId)
            }
            markCompositePreviewDirty(force = true)
        }
    }

    private fun renderStampsToStrokeFbo(stamps: List<BrushStamp>, brush: BrushConfig) {
        val stTex = strokeTexture ?: return
        val shader = brushShader ?: return
        if (unitStampQuadVbo == 0 || stamps.isEmpty()) return

        stTex.bindFbo()
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        shader.use()
        GLES30.glUniform2f(shader.uniform("uCanvasSize"), canvasWidth.toFloat(), canvasHeight.toFloat())
        if (brush.isEraser) {
            GLES30.glUniform3f(shader.uniform("uColor"), 1f, 1f, 1f)
        } else {
            GLES30.glUniform3f(
                shader.uniform("uColor"),
                activeStrokeColorRgb[0],
                activeStrokeColorRgb[1],
                activeStrokeColorRgb[2],
            )
        }
        GLES30.glUniform1f(shader.uniform("uHardness"), brush.hardness)
        GLES30.glUniform1f(shader.uniform("uGrainStrength"), brush.grainStrength)
        GLES30.glUniform1f(shader.uniform("uGrainScale"), brush.grainScale)
        GLES30.glUniform1i(shader.uniform("uTipType"), brush.tipType.shaderTipId)

        // Vertex attribute 0: static unit quad VBO
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, unitStampQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(0, 0)

        // Instance buffers for batch of stamps
        val count = stamps.size
        val geomData = FloatArray(count * 4)
        val attrData = FloatArray(count * 4)
        for (i in 0 until count) {
            val s = stamps[i]
            val base = i * 4
            geomData[base] = s.x
            geomData[base + 1] = s.y
            geomData[base + 2] = s.radiusPx
            geomData[base + 3] = s.angleRad

            attrData[base] = s.alpha
            attrData[base + 1] = s.aspectRatio
            attrData[base + 2] = s.seed
            attrData[base + 3] = 0f

            val paddedR = s.radiusPx + 1.5f
            val pad = hypot(paddedR, paddedR * s.aspectRatio) + 2f
            strokeDirtyMinX = min(strokeDirtyMinX, s.x - pad)
            strokeDirtyMinY = min(strokeDirtyMinY, s.y - pad)
            strokeDirtyMaxX = max(strokeDirtyMaxX, s.x + pad)
            strokeDirtyMaxY = max(strokeDirtyMaxY, s.y + pad)
        }

        val geomBuf = makeFloatBuffer(geomData)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampGeomVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, geomData.size * 4, geomBuf, GLES30.GL_STREAM_DRAW)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(1, 1)

        val attrBuf = makeFloatBuffer(attrData)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampAttrVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, attrData.size * 4, attrBuf, GLES30.GL_STREAM_DRAW)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(2, 1)

        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, count)

        GLES30.glVertexAttribDivisor(1, 0)
        GLES30.glVertexAttribDivisor(2, 0)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun applySmudgeStamps(baseStamps: List<BrushStamp>, brush: BrushConfig) {
        val activeModel = layers.firstOrNull { it.id == smudgeTargetLayerId } ?: return
        val targetTex = if (isSmudgeTargetingMask) {
            layerMaskTextures[smudgeTargetLayerId]
        } else {
            layerTextures[smudgeTargetLayerId]
        } ?: return
        val tempTex = bakeTempTexture ?: return
        val shader = smudgeShader ?: return
        if (unitStampQuadVbo == 0 || smudgeDeltaVbo == 0) return

        // Expand each stamp with symmetry & compute per-branch drag delta
        val expandedStamps = ArrayList<BrushStamp>(baseStamps.size * 2)
        val deltasX = ArrayList<Float>(baseStamps.size * 2)
        val deltasY = ArrayList<Float>(baseStamps.size * 2)

        val pullMultiplier = 0.6f + brush.smudgePull * 1.4f
        for (baseStamp in baseStamps) {
            val mirrored = SymmetryTransform.mirrorStamps(
                listOf(baseStamp),
                guideConfig,
                canvasWidth,
                canvasHeight,
            )
            if (smudgeLastPositions.size != mirrored.size) {
                smudgeLastPositions.clear()
                for (m in mirrored) {
                    smudgeLastPositions.add(m.x to m.y)
                }
                continue
            }
            for (k in mirrored.indices) {
                val cur = mirrored[k]
                val prev = smudgeLastPositions[k]
                val rawDx = cur.x - prev.first
                val rawDy = cur.y - prev.second
                smudgeLastPositions[k] = cur.x to cur.y

                val rawLen = hypot(rawDx, rawDy)
                if (rawLen < 0.05f) continue

                var dx = rawDx * pullMultiplier
                var dy = rawDy * pullMultiplier
                val maxPull = max(cur.radiusPx * 0.85f, 2f)
                val scaledLen = hypot(dx, dy)
                if (scaledLen > maxPull) {
                    val clampFactor = maxPull / scaledLen
                    dx *= clampFactor
                    dy *= clampFactor
                }

                expandedStamps.add(cur)
                deltasX.add(dx)
                deltasY.add(dy)
            }
        }

        val count = expandedStamps.size
        if (count == 0) return

        val geomData = FloatArray(count * 4)
        val attrData = FloatArray(count * 4)
        val deltaData = FloatArray(count * 2)
        for (i in 0 until count) {
            val s = expandedStamps[i]
            val base4 = i * 4
            geomData[base4] = s.x
            geomData[base4 + 1] = s.y
            geomData[base4 + 2] = s.radiusPx
            geomData[base4 + 3] = s.angleRad

            attrData[base4] = s.alpha
            attrData[base4 + 1] = s.aspectRatio
            attrData[base4 + 2] = s.seed
            attrData[base4 + 3] = 0f

            val base2 = i * 2
            deltaData[base2] = deltasX[i]
            deltaData[base2 + 1] = deltasY[i]
        }

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampGeomVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, geomData.size * 4, makeFloatBuffer(geomData), GLES30.GL_STREAM_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampAttrVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, attrData.size * 4, makeFloatBuffer(attrData), GLES30.GL_STREAM_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smudgeDeltaVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, deltaData.size * 4, makeFloatBuffer(deltaData), GLES30.GL_STREAM_DRAW)

        shader.use()
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUniform2f(shader.uniform("uCanvasSize"), canvasWidth.toFloat(), canvasHeight.toFloat())
        GLES30.glUniform1f(shader.uniform("uHardness"), brush.hardness)
        GLES30.glUniform1f(shader.uniform("uGrainStrength"), brush.grainStrength)
        GLES30.glUniform1f(shader.uniform("uGrainScale"), brush.grainScale)
        GLES30.glUniform1f(shader.uniform("uSmudgeStrength"), (brush.smudgeStrength * brush.opacity).coerceIn(0.05f, 0.98f))
        GLES30.glUniform1i(shader.uniform("uTipType"), brush.tipType.shaderTipId)
        GLES30.glUniform1i(shader.uniform("uAlphaLock"), if (!isSmudgeTargetingMask && activeModel.alphaLock) 1 else 0)
        GLES30.glUniform1i(shader.uniform("uSourceTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
        GLES30.glUniform1i(shader.uniform("uSelectionMaskTex"), 1)
        GLES30.glUniform1i(shader.uniform("uHasSelectionMask"), if (hasSelectionMask) 1 else 0)

        // Enable bilinear filtering on source layer during smudge for smooth sub-pixel pulling
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetTex.textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, unitStampQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(0, 0)

        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribDivisor(1, 1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribDivisor(2, 1)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribDivisor(3, 1)

        // Sequential per-stamp ping-pong via tiny sub-rect blit so paint carries smoothly across drags
        for (i in 0 until count) {
            val s = expandedStamps[i]
            val paddedR = s.radiusPx + 1.5f
            val pad = hypot(paddedR, paddedR * s.aspectRatio) + 2f
            val minX = floor(s.x - pad).toInt().coerceIn(0, canvasWidth)
            val minY = floor(s.y - pad).toInt().coerceIn(0, canvasHeight)
            val maxX = ceil(s.x + pad).toInt().coerceIn(0, canvasWidth)
            val maxY = ceil(s.y + pad).toInt().coerceIn(0, canvasHeight)
            if (maxX <= minX || maxY <= minY) continue

            tempTex.bindFbo()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetTex.textureId)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampGeomVbo)
            GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 0, i * 16)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, stampAttrVbo)
            GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, 0, i * 16)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, smudgeDeltaVbo)
            GLES30.glVertexAttribPointer(3, 2, GLES30.GL_FLOAT, false, 0, i * 8)

            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, 1)

            // Copy only the touched stamp bounding rect from tempTex back into targetTex
            val glMinY = canvasHeight - maxY
            val glMaxY = canvasHeight - minY
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, tempTex.fboId)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, targetTex.fboId)
            GLES30.glBlitFramebuffer(
                minX, glMinY, maxX, glMaxY,
                minX, glMinY, maxX, glMaxY,
                GLES30.GL_COLOR_BUFFER_BIT,
                GLES30.GL_NEAREST,
            )

            strokeDirtyMinX = min(strokeDirtyMinX, minX.toFloat())
            strokeDirtyMinY = min(strokeDirtyMinY, minY.toFloat())
            strokeDirtyMaxX = max(strokeDirtyMaxX, maxX.toFloat())
            strokeDirtyMaxY = max(strokeDirtyMaxY, maxY.toFloat())
        }

        // Restore GL state
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetTex.textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)

        GLES30.glVertexAttribDivisor(1, 0)
        GLES30.glVertexAttribDivisor(2, 0)
        GLES30.glVertexAttribDivisor(3, 0)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun commitSmudgeUndoPatch() {
        val targetTex = if (isSmudgeTargetingMask) {
            layerMaskTextures[smudgeTargetLayerId]
        } else {
            layerTextures[smudgeTargetLayerId]
        } ?: return
        val backupTex = strokeTexture ?: return

        if (strokeDirtyMinX > strokeDirtyMaxX || strokeDirtyMinY > strokeDirtyMaxY) return

        val minX = floor(strokeDirtyMinX).toInt().coerceIn(0, canvasWidth - 1)
        val minY = floor(strokeDirtyMinY).toInt().coerceIn(0, canvasHeight - 1)
        val maxX = ceil(strokeDirtyMaxX).toInt().coerceIn(minX + 1, canvasWidth)
        val maxY = ceil(strokeDirtyMaxY).toInt().coerceIn(minY + 1, canvasHeight)
        val patchW = maxX - minX
        val patchH = maxY - minY
        if (patchW <= 0 || patchH <= 0) return

        val beforeRaw = backupTex.readSubRegionGlOrder(minX, minY, patchW, patchH)
        val afterRaw = targetTex.readSubRegionGlOrder(minX, minY, patchW, patchH)
        val historyId = if (isSmudgeTargetingMask) {
            "$MASK_UNDO_PREFIX$smudgeTargetLayerId"
        } else {
            smudgeTargetLayerId
        }
        history.pushPixelPatch(
            layerId = historyId,
            x = minX,
            y = minY,
            width = patchW,
            height = patchH,
            beforeRaw = beforeRaw,
            afterRaw = afterRaw,
        )
        onHistoryChanged(history.canUndo, history.canRedo)
        onCanvasModified()
        if (isSmudgeTargetingMask) {
            emitLayerMaskThumbnail(smudgeTargetLayerId)
        } else {
            emitLayerThumbnail(smudgeTargetLayerId)
        }
        markCompositePreviewDirty(force = true)
    }

    private fun bakeStrokeIntoActiveLayer(brush: BrushConfig) {
        val activeModel = layers.firstOrNull { it.id == activeLayerId } ?: return
        val targetTex = if (isStrokeTargetingMask) {
            layerMaskTextures[activeLayerId]
        } else {
            layerTextures[activeLayerId]
        } ?: return
        val stTex = strokeTexture ?: return
        val tempTex = bakeTempTexture ?: return
        val shader = strokeBakeShader ?: return
        if (fullscreenQuadVbo == 0) return

        if (strokeDirtyMinX > strokeDirtyMaxX || strokeDirtyMinY > strokeDirtyMaxY) return

        val minX = floor(strokeDirtyMinX).toInt().coerceIn(0, canvasWidth - 1)
        val minY = floor(strokeDirtyMinY).toInt().coerceIn(0, canvasHeight - 1)
        val maxX = ceil(strokeDirtyMaxX).toInt().coerceIn(minX + 1, canvasWidth)
        val maxY = ceil(strokeDirtyMaxY).toInt().coerceIn(minY + 1, canvasHeight)
        val patchW = maxX - minX
        val patchH = maxY - minY
        if (patchW <= 0 || patchH <= 0) return

        // 1. Capture pre-stroke dirty region from untouched target texture
        val beforeRaw = targetTex.readSubRegionGlOrder(minX, minY, patchW, patchH)

        // 2. Bake targetTex + strokeFbo -> tempTex
        bakeTextureWithStroke(
            baseTex = targetTex,
            stTex = stTex,
            dstTempTex = tempTex,
            strokeOpacity = brush.opacity,
            isEraser = brush.isEraser,
            alphaLock = !isStrokeTargetingMask && activeModel.alphaLock,
            shader = shader,
        )

        // 3. Copy tempTex back into target texture
        targetTex.copyFrom(tempTex)

        // 4. Capture post-stroke dirty region and push to undo stack
        val afterRaw = targetTex.readSubRegionGlOrder(minX, minY, patchW, patchH)
        val historyId = if (isStrokeTargetingMask) "$MASK_UNDO_PREFIX$activeLayerId" else activeLayerId
        history.pushPixelPatch(
            layerId = historyId,
            x = minX,
            y = minY,
            width = patchW,
            height = patchH,
            beforeRaw = beforeRaw,
            afterRaw = afterRaw,
        )
        onHistoryChanged(history.canUndo, history.canRedo)
        onCanvasModified()
        if (isStrokeTargetingMask) {
            emitLayerMaskThumbnail(activeLayerId)
        } else {
            emitLayerThumbnail(activeLayerId)
        }
        markCompositePreviewDirty(force = true)
    }

    private fun bakeTextureWithStroke(
        baseTex: GlLayerTexture,
        stTex: GlLayerTexture,
        dstTempTex: GlLayerTexture,
        strokeOpacity: Float,
        isEraser: Boolean,
        alphaLock: Boolean,
        shader: ShaderProgram,
    ) {
        dstTempTex.bindFbo()
        GLES30.glDisable(GLES30.GL_BLEND)
        shader.use()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, baseTex.textureId)
        GLES30.glUniform1i(shader.uniform("uBaseLayer"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, stTex.textureId)
        GLES30.glUniform1i(shader.uniform("uStrokeLayer"), 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
        GLES30.glUniform1i(shader.uniform("uSelectionMaskTex"), 2)

        GLES30.glUniform1f(shader.uniform("uStrokeOpacity"), strokeOpacity)
        GLES30.glUniform1i(shader.uniform("uIsEraser"), if (isEraser) 1 else 0)
        GLES30.glUniform1i(shader.uniform("uAlphaLock"), if (alphaLock) 1 else 0)
        GLES30.glUniform1i(shader.uniform("uHasSelectionMask"), if (hasSelectionMask) 1 else 0)

        drawFullscreenQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun isLayerEditable(layer: LayerModel): Boolean {
        if (layer.type == LayerType.GROUP || !layer.isVisible || layer.isLocked) return false
        return resolveGroupOpacity(layer, buildGroupMap()) > 0.001f
    }

    private fun buildGroupMap(): Map<String, LayerModel> {
        val map = HashMap<String, LayerModel>()
        for (layer in layers) {
            if (layer.type == LayerType.GROUP) {
                map[layer.id] = layer
            }
        }
        return map
    }

    private fun resolveGroupOpacity(layer: LayerModel, groupMap: Map<String, LayerModel>): Float {
        var parentId = layer.parentGroupId
        var acc = 1f
        var hops = 0
        while (parentId != null && hops < 8) {
            val group = groupMap[parentId] ?: break
            if (!group.isVisible || group.opacity <= 0.001f) return 0f
            acc *= group.opacity
            parentId = group.parentGroupId
            hops++
        }
        return acc
    }

    private fun hasClippedLayerAbove(baseIndex: Int): Boolean {
        for (i in (baseIndex + 1) until layers.size) {
            val next = layers[i]
            if (next.type == LayerType.GROUP) continue
            return next.clippingMask
        }
        return false
    }

    private fun compositeLayersOnGpu(): GlLayerTexture? {
        var readComp = compositeA ?: return null
        var writeComp = compositeB ?: return null
        val shader = layerCompositeShader ?: return null
        if (fullscreenQuadVbo == 0) return null

        // Initialize backdrop with background color (or transparent)
        if (backgroundVisible) {
            val a = Color.alpha(backgroundColorArgb) / 255f
            val r = (Color.red(backgroundColorArgb) / 255f) * a
            val g = (Color.green(backgroundColorArgb) / 255f) * a
            val b = (Color.blue(backgroundColorArgb) / 255f) * a
            readComp.clear(r, g, b, a)
        } else {
            readComp.clear(0f, 0f, 0f, 0f)
        }

        GLES30.glDisable(GLES30.GL_BLEND)
        shader.use()

        val stTex = strokeTexture
        val activeBrush = activeStrokeBrush
        val groupMap = buildGroupMap()

        var clipBaseLayer: LayerModel? = null
        var clipBaseTex: GlLayerTexture? = null
        var clipBaseMaskTex: GlLayerTexture? = null
        var clipBaseAlphaScale = 1f
        var clipBaseVisible = false

        for (index in layers.indices) {
            val layer = layers[index]
            if (layer.type == LayerType.GROUP) continue

            val groupOpacity = resolveGroupOpacity(layer, groupMap)
            val isEffectivelyVisible = layer.isVisible && groupOpacity > 0.001f
            val effectiveOpacity = (layer.opacity * groupOpacity).coerceIn(0f, 1f)
            val layerTex = layerTextures[layer.id]
            val layerMaskTex = layerMaskTextures[layer.id]

            val showLiveStroke = isStrokeInProgress &&
                layer.id == activeLayerId &&
                stTex != null &&
                activeBrush != null

            if (!layer.clippingMask) {
                clipBaseLayer = layer
                clipBaseVisible = isEffectivelyVisible && effectiveOpacity > 0.001f && layerTex != null
                clipBaseAlphaScale = effectiveOpacity
                clipBaseMaskTex = layerMaskTex
                clipBaseTex = layerTex

                if (!clipBaseVisible || layerTex == null) continue

                // If painting live RGB stroke on a base layer that has clipping layers above it,
                // pre-bake base + stroke into bakeTempTexture so clipped layers react live.
                if (showLiveStroke && !isStrokeTargetingMask && hasClippedLayerAbove(index)) {
                    val tempTex = bakeTempTexture
                    val bakeShader = strokeBakeShader
                    if (tempTex != null && bakeShader != null && stTex != null && activeBrush != null) {
                        bakeTextureWithStroke(
                            baseTex = layerTex,
                            stTex = stTex,
                            dstTempTex = tempTex,
                            strokeOpacity = activeBrush.opacity,
                            isEraser = activeBrush.isEraser,
                            alphaLock = layer.alphaLock,
                            shader = bakeShader,
                        )
                        clipBaseTex = tempTex
                        shader.use()
                    }
                }
            } else {
                // Clipped layer: hidden if its base layer is hidden
                if (clipBaseLayer != null && !clipBaseVisible) continue
                if (!isEffectivelyVisible || effectiveOpacity <= 0.001f || layerTex == null) continue
            }

            val useClipping = layer.clippingMask && clipBaseLayer != null && clipBaseTex != null
            val useClipBaseMask = useClipping && clipBaseMaskTex != null

            writeComp.bindFbo()

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, readComp.textureId)
            GLES30.glUniform1i(shader.uniform("uBackdrop"), 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layerTex.textureId)
            GLES30.glUniform1i(shader.uniform("uLayer"), 1)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (stTex ?: layerTex).textureId)
            GLES30.glUniform1i(shader.uniform("uActiveStroke"), 2)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (layerMaskTex ?: layerTex).textureId)
            GLES30.glUniform1i(shader.uniform("uLayerMaskTex"), 3)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (clipBaseTex ?: layerTex).textureId)
            GLES30.glUniform1i(shader.uniform("uClipBaseTex"), 4)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (clipBaseMaskTex ?: layerTex).textureId)
            GLES30.glUniform1i(shader.uniform("uClipBaseMaskTex"), 5)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
            GLES30.glUniform1i(shader.uniform("uSelectionMaskTex"), 6)

            GLES30.glUniform1f(shader.uniform("uLayerOpacity"), effectiveOpacity)
            GLES30.glUniform1i(shader.uniform("uBlendMode"), layer.blendMode.glShaderId)
            GLES30.glUniform1i(shader.uniform("uHasActiveStroke"), if (showLiveStroke) 1 else 0)
            GLES30.glUniform1i(shader.uniform("uStrokeOnMask"), if (showLiveStroke && isStrokeTargetingMask) 1 else 0)
            GLES30.glUniform1f(shader.uniform("uStrokeOpacity"), activeBrush?.opacity ?: 1f)
            GLES30.glUniform1i(shader.uniform("uStrokeIsEraser"), if (activeBrush?.isEraser == true) 1 else 0)
            GLES30.glUniform1i(shader.uniform("uAlphaLock"), if (layer.alphaLock) 1 else 0)
            GLES30.glUniform1i(shader.uniform("uHasLayerMask"), if (layerMaskTex != null) 1 else 0)
            GLES30.glUniform1i(shader.uniform("uHasClippingMask"), if (useClipping) 1 else 0)
            GLES30.glUniform1f(shader.uniform("uClipBaseAlphaScale"), if (useClipping) clipBaseAlphaScale else 1f)
            GLES30.glUniform1i(shader.uniform("uHasClipBaseMask"), if (useClipBaseMask) 1 else 0)
            GLES30.glUniform1i(shader.uniform("uHasSelectionMask"), if (hasSelectionMask) 1 else 0)

            drawFullscreenQuad()

            // Ping-pong swap
            val tmp = readComp
            readComp = writeComp
            writeComp = tmp
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return readComp
    }

    private fun drawCompositeToScreen(compositeTex: GlLayerTexture, tf: CanvasTransform) {
        val shader = canvasDisplayShader ?: return
        if (canvasQuadVbo == 0) return

        shader.use()
        val mvp = tf.buildCanvasToNdcMatrix()
        GLES30.glUniformMatrix4fv(shader.uniform("uMvpMatrix"), 1, false, mvp, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex.textureId)
        // Use linear filtering when zoomed out, crisp pixel grid when zoomed > 4x
        val magFilter = if (tf.scale >= 4f) GLES30.GL_NEAREST else GLES30.GL_LINEAR
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, magFilter)
        GLES30.glUniform1i(shader.uniform("uCompositeTex"), 0)

        val checkerPx = (16f / tf.scale).coerceIn(4f, 128f)
        GLES30.glUniform1f(shader.uniform("uCheckerSizePx"), checkerPx)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, canvasQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun emitLayerThumbnail(layerId: String) {
        val cb = onLayerThumbnailUpdated ?: return
        val src = layerTextures[layerId] ?: return
        val tmp = layerThumbTempTex ?: return
        cb(layerId, downsampleTextureToBitmap(src, tmp))
    }

    private fun emitLayerMaskThumbnail(layerId: String) {
        val cb = onLayerMaskThumbnailUpdated ?: return
        val src = layerMaskTextures[layerId]
        if (src == null) {
            cb(layerId, null)
            return
        }
        val tmp = layerThumbTempTex ?: return
        cb(layerId, downsampleTextureToBitmap(src, tmp))
    }

    private fun markCompositePreviewDirty(force: Boolean) {
        compositePreviewDirty = true
        if (force) {
            compositePreviewForce = true
        }
    }

    private fun downsampleTextureToBitmap(source: GlLayerTexture, targetTemp: GlLayerTexture): Bitmap {
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, source.fboId)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, targetTemp.fboId)
        GLES30.glBlitFramebuffer(
            0, 0, source.width, source.height,
            0, 0, targetTemp.width, targetTemp.height,
            GLES30.GL_COLOR_BUFFER_BIT,
            GLES30.GL_LINEAR,
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return targetTemp.toBitmap()
    }

    private fun drawFullscreenQuad() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, fullscreenQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun rebuildCanvasQuad(w: Float, h: Float) {
        // Canvas (0,0) top-left maps to UV (0,1); Canvas (w,h) bottom-right maps to UV (1,0)
        uploadStaticVbo(
            canvasQuadVbo,
            floatArrayOf(
                0f, h, 0f, 0f,
                w, h, 1f, 0f,
                0f, 0f, 0f, 1f,
                w, 0f, 1f, 1f,
            ),
        )
        hasCanvasQuad = true
    }

    private fun uploadStaticVbo(vboId: Int, data: FloatArray) {
        if (vboId == 0) return
        val buf = makeFloatBuffer(data)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun releaseSessionScratchBuffers() {
        sessionBackupTex?.release()
        transformBgTex?.release()
        transformCutoutTex?.release()
        sessionBackupTex = null
        transformBgTex = null
        transformCutoutTex = null
    }

    private fun releaseAllBuffers() {
        releaseSessionScratchBuffers()
        for (tex in layerTextures.values) {
            tex.release()
        }
        layerTextures.clear()
        for (tex in layerMaskTextures.values) {
            tex.release()
        }
        layerMaskTextures.clear()
        strokeTexture?.release()
        bakeTempTexture?.release()
        compositeA?.release()
        compositeB?.release()
        layerThumbTempTex?.release()
        compositePreviewTempTex?.release()
        strokeTexture = null
        bakeTempTexture = null
        compositeA = null
        compositeB = null
        lastComposite = null
        layerThumbTempTex = null
        compositePreviewTempTex = null
    }

    private fun activeSelectionTexId(): Int =
        if (hasSelectionMask && selectionMaskTexId != 0) selectionMaskTexId else fallbackWhiteMaskTexId

    private fun extractMaskedRegion(
        source: GlLayerTexture,
        destination: GlLayerTexture,
        invertMask: Boolean,
    ) {
        val shader = maskExtractShader ?: return
        destination.bindFbo()
        GLES30.glDisable(GLES30.GL_BLEND)
        shader.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, source.textureId)
        GLES30.glUniform1i(shader.uniform("uSourceTex"), 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, activeSelectionTexId())
        GLES30.glUniform1i(shader.uniform("uMaskTex"), 1)
        GLES30.glUniform1i(shader.uniform("uInvertMask"), if (invertMask) 1 else 0)
        drawFullscreenQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun createR8Texture(width: Int, height: Int, data: ByteArray, linear: Boolean): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        uploadR8Texture(texId, width, height, data, linear)
        return texId
    }

    private fun uploadR8Texture(texId: Int, width: Int, height: Int, data: ByteArray, linear: Boolean) {
        val filter = if (linear) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        val buf = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder()).apply {
            put(data)
            position(0)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            width,
            height,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun buildTransformGridData(subdivisions: Int): FloatArray {
        val out = FloatArray(subdivisions * subdivisions * 6 * 2)
        var idx = 0
        val inv = 1f / subdivisions.toFloat()
        for (gy in 0 until subdivisions) {
            val v0 = gy * inv
            val v1 = (gy + 1) * inv
            for (gx in 0 until subdivisions) {
                val u0 = gx * inv
                val u1 = (gx + 1) * inv
                // Triangle 1: (u0,v0), (u0,v1), (u1,v0)
                out[idx++] = u0; out[idx++] = v0
                out[idx++] = u0; out[idx++] = v1
                out[idx++] = u1; out[idx++] = v0
                // Triangle 2: (u1,v0), (u0,v1), (u1,v1)
                out[idx++] = u1; out[idx++] = v0
                out[idx++] = u0; out[idx++] = v1
                out[idx++] = u1; out[idx++] = v1
            }
        }
        return out
    }

    private fun makeFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    companion object {
        private const val TAG = "JottixGlRenderer"
        private const val MASK_UNDO_PREFIX = "mask:"
        private const val MAX_LAYER_THUMB_EDGE = 96
        private const val MAX_COMPOSITE_PREVIEW_EDGE = 256
        private const val COMPOSITE_PREVIEW_THROTTLE_MS = 140L
        private const val TRANSFORM_GRID_SUBDIVISIONS = 8
        private const val TRANSFORM_GRID_VERTEX_COUNT = TRANSFORM_GRID_SUBDIVISIONS * TRANSFORM_GRID_SUBDIVISIONS * 6
    }
}
