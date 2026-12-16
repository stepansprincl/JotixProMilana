package com.jottix.app.engine.input

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import com.jottix.app.domain.model.ActiveTool
import com.jottix.app.domain.model.InputMode
import com.jottix.app.domain.model.StudioSettings
import com.jottix.app.domain.stroke.StrokePoint
import com.jottix.app.engine.gl.CanvasTransform
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

data class HoverCursorState(
    val visible: Boolean = false,
    val screenX: Float = 0f,
    val screenY: Float = 0f,
    val isEraserTip: Boolean = false,
)

data class EyedropperLoupeState(
    val visible: Boolean = false,
    val screenX: Float = 0f,
    val screenY: Float = 0f,
)

/**
 * Handles stylus & multitouch input on the OpenGL canvas surface:
 * - Stylus pressure, tilt, orientation, historical batching, and hardware eraser tip
 * - Default Stylus-only draw mode (fingers pan/zoom/rotate/undo/redo) + optional finger drawing
 * - Seamless palm rejection & accidental stroke cancellation when 2nd finger lands
 * - Finger-only long-press Eyedropper (420ms, 42px slop) with live loupe & haptic trigger
 * - 2-finger tap Undo, 3-finger tap Redo, 4-finger tap Zen Mode, 3-finger swipe down QuickMenu
 * - QuickShape hold detection (path >= 36px + 520ms steady hold within 16px)
 * - Direct Fill tap when ActiveTool.FILL is active
 */
class CanvasTouchController(
    private val getTransform: () -> CanvasTransform,
    private val getSettings: () -> StudioSettings,
    private val getActiveTool: () -> ActiveTool,
    private val onStrokeBegin: (point: StrokePoint, hardwareEraser: Boolean) -> Unit,
    private val onStrokeMove: (points: List<StrokePoint>) -> Unit,
    private val onStrokeEnd: (point: StrokePoint?) -> Unit,
    private val onStrokeCancel: () -> Unit,
    private val onViewportGesture: (panDx: Float, panDy: Float, zoomFactor: Float, rotDeltaRad: Float, pivotX: Float, pivotY: Float) -> Unit,
    private val onUndoGesture: () -> Unit,
    private val onRedoGesture: () -> Unit,
    private val onEyedropperPick: (canvasX: Float, canvasY: Float, screenX: Float, screenY: Float) -> Unit,
    private val onHoverChanged: (HoverCursorState) -> Unit,
    private val onEyedropperLoupeChanged: (EyedropperLoupeState) -> Unit = {},
    private val onEyedropperActivatedHaptic: () -> Unit = {},
    private val onZenModeGesture: () -> Unit = {},
    private val onQuickMenuGesture: (screenX: Float, screenY: Float) -> Unit = { _, _ -> },
    private val onQuickShapeHold: (List<StrokePoint>) -> Unit = {},
    private val onFillTap: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
    private val onSelectionBegin: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
    private val onSelectionMove: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
    private val onSelectionEnd: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
    private val onSelectionCancel: () -> Unit = {},
    private val onLiquifyBegin: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
    private val onLiquifyMove: (canvasX: Float, canvasY: Float, dx: Float, dy: Float) -> Unit = { _, _, _, _ -> },
    private val onLiquifyEnd: () -> Unit = {},
    private val onLiquifyCancel: () -> Unit = {},
    private val onTextTap: (canvasX: Float, canvasY: Float) -> Unit = { _, _ -> },
) {
    private enum class Mode {
        IDLE,
        DRAWING,
        EYEDROPPER,
        FILL_TAP,
        SELECTING,
        LIQUIFYING,
        TEXT_TAP,
        SINGLE_FINGER_PAN,
        MULTI_GESTURE,
    }

    private var mode = Mode.IDLE
    private var drawingPointerId = MotionEvent.INVALID_POINTER_ID
    private var eyedropperPointerId = MotionEvent.INVALID_POINTER_ID
    private var strokeStartTimeMs = 0L

    // Single-finger / primary pointer tracking
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var singlePanStarted = false
    private var loupeVisible = false
    private var prevLiquifyCanvasX = 0f
    private var prevLiquifyCanvasY = 0f

    // Multi-finger gesture tracking
    private var maxPointersSeen = 0
    private var multiDownTimeMs = 0L
    private var multiMovedBeyondTapSlop = false
    private var startMidX = 0f
    private var startMidY = 0f
    private var startSpan = 0f
    private var startAngle = 0f
    private var prevMidX = 0f
    private var prevMidY = 0f
    private var prevSpan = 0f
    private var prevAngle = 0f

    // 3-finger swipe down QuickMenu & 4-finger tap tracking
    private var trackingThreeFingerSwipe = false
    private var threeFingerStartX = 0f
    private var threeFingerStartY = 0f
    private var threeFingerSwipeTriggered = false
    private var fourFingerStartX = 0f
    private var fourFingerStartY = 0f

    // QuickShape hold tracking
    private val rawStrokePoints = ArrayList<StrokePoint>(128)
    private var rawStrokeScreenLengthPx = 0f
    private var lastDrawScreenX = 0f
    private var lastDrawScreenY = 0f
    private var quickShapeAnchorX = 0f
    private var quickShapeAnchorY = 0f
    private var quickShapeFiredForStroke = false
    private var quickShapeHoldSuppressedMove = false

    // Main-thread timers for long-press Eyedropper & QuickShape hold
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingLongPressRunnable: Runnable? = null
    private var pendingQuickShapeRunnable: Runnable? = null

    fun cancelPendingTimers() {
        cancelLongPress()
        cancelQuickShapeHold()
        dismissEyedropperLoupe()
    }

    fun onHoverEvent(event: MotionEvent): Boolean {
        val settings = getSettings()
        if (!settings.showStylusHoverCursor) {
            onHoverChanged(HoverCursorState(visible = false))
            return false
        }
        val toolType = event.getToolType(0)
        val isStylus = isStylusToolType(toolType)
        if (!isStylus) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                onHoverChanged(
                    HoverCursorState(
                        visible = true,
                        screenX = event.x,
                        screenY = event.y,
                        isEraserTip = toolType == MotionEvent.TOOL_TYPE_ERASER,
                    ),
                )
            }

            MotionEvent.ACTION_HOVER_EXIT -> {
                onHoverChanged(HoverCursorState(visible = false))
            }
        }
        return true
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val settings = getSettings()
        val action = event.actionMasked

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                cancelLongPress()
                cancelQuickShapeHold()
                dismissEyedropperLoupe()
                onHoverChanged(HoverCursorState(visible = false))

                val toolType = event.getToolType(0)
                val isStylus = isStylusToolType(toolType)
                val isHardwareEraser = toolType == MotionEvent.TOOL_TYPE_ERASER
                val isFinger = isFingerToolType(toolType)

                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                singlePanStarted = false
                maxPointersSeen = 1
                multiDownTimeMs = event.eventTime
                multiMovedBeyondTapSlop = false
                trackingThreeFingerSwipe = false
                threeFingerSwipeTriggered = false

                val activeTool = getActiveTool()

                if (activeTool == ActiveTool.EYEDROPPER) {
                    mode = Mode.EYEDROPPER
                    eyedropperPointerId = event.getPointerId(0)
                    onEyedropperActivatedHaptic()
                    updateEyedropperLoupeAndPick(event.x, event.y)
                    return true
                }

                if (activeTool == ActiveTool.TEXT) {
                    mode = Mode.TEXT_TAP
                    drawingPointerId = event.getPointerId(0)
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                    return true
                }

                if (activeTool == ActiveTool.SELECT) {
                    mode = Mode.SELECTING
                    drawingPointerId = event.getPointerId(0)
                    strokeStartTimeMs = event.eventTime
                    val (cx, cy) = getTransform().screenToCanvas(event.x, event.y)
                    onSelectionBegin(cx, cy)
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                    return true
                }

                if (activeTool == ActiveTool.LIQUIFY) {
                    mode = Mode.LIQUIFYING
                    drawingPointerId = event.getPointerId(0)
                    strokeStartTimeMs = event.eventTime
                    val (cx, cy) = getTransform().screenToCanvas(event.x, event.y)
                    prevLiquifyCanvasX = cx
                    prevLiquifyCanvasY = cy
                    onLiquifyBegin(cx, cy)
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                    return true
                }

                if (activeTool == ActiveTool.TRANSFORM) {
                    // TransformOverlay handles interactive transform drags; canvas surface stays pan/zoom-only
                    mode = Mode.SINGLE_FINGER_PAN
                    return true
                }

                val shouldDraw = isStylus || settings.inputMode == InputMode.STYLUS_AND_FINGER_DRAW

                if (activeTool == ActiveTool.FILL && shouldDraw) {
                    mode = Mode.FILL_TAP
                    drawingPointerId = event.getPointerId(0)
                    // Finger-only long-press Eyedropper even while Fill tool is active
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                    return true
                }

                if (shouldDraw) {
                    mode = Mode.DRAWING
                    drawingPointerId = event.getPointerId(0)
                    strokeStartTimeMs = event.eventTime
                    val pt = toStrokePoint(event, 0, isStylus)
                    resetQuickShapeState(pt, event.x, event.y)
                    onStrokeBegin(pt, isHardwareEraser)

                    // STRICTLY finger-only long-press Eyedropper (never triggers on stylus!)
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                } else {
                    // Stylus-only mode: single finger smoothly pans & long-presses Eyedropper
                    mode = Mode.SINGLE_FINGER_PAN
                    if (isFinger && settings.longPressEyedropperEnabled) {
                        scheduleLongPressEyedropper(event.getPointerId(0))
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLongPress()
                maxPointersSeen = maxOf(maxPointersSeen, event.pointerCount)

                // True palm rejection: ignore secondary finger touches while actively drawing/selecting/liquifying with stylus
                if (
                    mode == Mode.DRAWING ||
                    mode == Mode.FILL_TAP ||
                    mode == Mode.SELECTING ||
                    mode == Mode.LIQUIFYING ||
                    mode == Mode.TEXT_TAP
                ) {
                    val drawIdx = event.findPointerIndex(drawingPointerId)
                    val isStylusDraw = drawIdx >= 0 && isStylusToolType(event.getToolType(drawIdx))
                    if (isStylusDraw) {
                        return true
                    }
                    cancelQuickShapeHold()
                    rawStrokePoints.clear()
                    val elapsed = event.eventTime - strokeStartTimeMs
                    when (mode) {
                        Mode.DRAWING -> {
                            if (elapsed < 180L) onStrokeCancel() else onStrokeEnd(null)
                        }
                        Mode.SELECTING -> onSelectionCancel()
                        Mode.LIQUIFYING -> {
                            if (elapsed < 180L) onLiquifyCancel() else onLiquifyEnd()
                        }
                        else -> Unit
                    }
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                }

                if (mode == Mode.EYEDROPPER) {
                    dismissEyedropperLoupe()
                    eyedropperPointerId = MotionEvent.INVALID_POINTER_ID
                }

                mode = Mode.MULTI_GESTURE
                if (event.pointerCount == 2) {
                    multiDownTimeMs = event.eventTime
                    multiMovedBeyondTapSlop = false
                    initTwoFingerMetrics(event)
                } else if (event.pointerCount == 3) {
                    val (cx, cy) = computeCentroid(event, 3)
                    threeFingerStartX = cx
                    threeFingerStartY = cy
                    trackingThreeFingerSwipe = true
                    threeFingerSwipeTriggered = false
                    if (event.eventTime - multiDownTimeMs <= STAGGER_LANDING_GRACE_MS) {
                        multiMovedBeyondTapSlop = false
                    }
                } else if (event.pointerCount >= 4) {
                    val (cx, cy) = computeCentroid(event, event.pointerCount)
                    fourFingerStartX = cx
                    fourFingerStartY = cy
                    trackingThreeFingerSwipe = false
                    if (event.eventTime - multiDownTimeMs <= STAGGER_LANDING_GRACE_MS) {
                        multiMovedBeyondTapSlop = false
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.DRAWING -> {
                        val idx = event.findPointerIndex(drawingPointerId)
                        if (idx < 0) return true
                        val sx = event.getX(idx)
                        val sy = event.getY(idx)
                        lastTouchX = sx
                        lastTouchY = sy

                        val toolType = event.getToolType(idx)
                        val isStylus = isStylusToolType(toolType)

                        val distFromDown = hypot(sx - downX, sy - downY)
                        if (distFromDown > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }

                        // If QuickShape already snapped this stroke, suppress lift micro-jitter
                        // unless the user intentionally drags far away to keep freehand drawing.
                        if (quickShapeFiredForStroke && quickShapeHoldSuppressedMove) {
                            val driftFromSnap = hypot(sx - quickShapeAnchorX, sy - quickShapeAnchorY)
                            if (driftFromSnap <= QUICK_SHAPE_POST_SNAP_DEADZONE_PX) {
                                return true
                            }
                            quickShapeHoldSuppressedMove = false
                        }

                        val batch = ArrayList<StrokePoint>(event.historySize + 1)
                        val transform = getTransform()
                        for (h in 0 until event.historySize) {
                            val hx = event.getHistoricalX(idx, h)
                            val hy = event.getHistoricalY(idx, h)
                            rawStrokeScreenLengthPx += hypot(hx - lastDrawScreenX, hy - lastDrawScreenY)
                            lastDrawScreenX = hx
                            lastDrawScreenY = hy

                            val (cx, cy) = transform.screenToCanvas(hx, hy)
                            val pressure = if (isStylus) event.getHistoricalPressure(idx, h) else 0.72f
                            val tilt = if (isStylus) event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, idx, h) else 0f
                            val orient = if (isStylus) event.getHistoricalOrientation(idx, h) else 0f
                            val histPt = StrokePoint(
                                x = cx,
                                y = cy,
                                pressure = pressure.coerceIn(0.02f, 1f),
                                tilt = tilt,
                                orientation = orient,
                                timestampMs = event.getHistoricalEventTime(h),
                            )
                            batch.add(histPt)
                            if (!quickShapeFiredForStroke) {
                                rawStrokePoints.add(histPt)
                            }
                        }

                        rawStrokeScreenLengthPx += hypot(sx - lastDrawScreenX, sy - lastDrawScreenY)
                        lastDrawScreenX = sx
                        lastDrawScreenY = sy

                        val currentPt = toStrokePoint(event, idx, isStylus)
                        batch.add(currentPt)
                        if (!quickShapeFiredForStroke) {
                            rawStrokePoints.add(currentPt)
                        }

                        // Drawing a path longer than slop (e.g., small circle returning to start)
                        // must cancel finger long-press eyedropper.
                        if (rawStrokeScreenLengthPx > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }

                        onStrokeMove(batch)
                        updateQuickShapeHold(sx, sy, settings)
                    }

                    Mode.EYEDROPPER -> {
                        val idx = event.findPointerIndex(eyedropperPointerId).takeIf { it >= 0 } ?: 0
                        val sx = event.getX(idx)
                        val sy = event.getY(idx)
                        lastTouchX = sx
                        lastTouchY = sy
                        updateEyedropperLoupeAndPick(sx, sy)
                    }

                    Mode.FILL_TAP, Mode.TEXT_TAP -> {
                        val idx = event.findPointerIndex(drawingPointerId).takeIf { it >= 0 } ?: 0
                        val sx = event.getX(idx)
                        val sy = event.getY(idx)
                        lastTouchX = sx
                        lastTouchY = sy
                        if (hypot(sx - downX, sy - downY) > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }
                    }

                    Mode.SELECTING -> {
                        val idx = event.findPointerIndex(drawingPointerId)
                        if (idx < 0) return true
                        val sx = event.getX(idx)
                        val sy = event.getY(idx)
                        lastTouchX = sx
                        lastTouchY = sy
                        if (hypot(sx - downX, sy - downY) > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }
                        val (cx, cy) = getTransform().screenToCanvas(sx, sy)
                        onSelectionMove(cx, cy)
                    }

                    Mode.LIQUIFYING -> {
                        val idx = event.findPointerIndex(drawingPointerId)
                        if (idx < 0) return true
                        val sx = event.getX(idx)
                        val sy = event.getY(idx)
                        lastTouchX = sx
                        lastTouchY = sy
                        if (hypot(sx - downX, sy - downY) > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }
                        val (cx, cy) = getTransform().screenToCanvas(sx, sy)
                        val dx = cx - prevLiquifyCanvasX
                        val dy = cy - prevLiquifyCanvasY
                        prevLiquifyCanvasX = cx
                        prevLiquifyCanvasY = cy
                        onLiquifyMove(cx, cy, dx, dy)
                    }

                    Mode.SINGLE_FINGER_PAN -> {
                        val sx = event.x
                        val sy = event.y
                        val distFromDown = hypot(sx - downX, sy - downY)
                        if (distFromDown > LONG_PRESS_SLOP_PX) {
                            cancelLongPress()
                        }
                        if (!singlePanStarted && distFromDown > SINGLE_PAN_DEADZONE_PX) {
                            singlePanStarted = true
                            lastTouchX = sx
                            lastTouchY = sy
                        }
                        if (singlePanStarted) {
                            val dx = sx - lastTouchX
                            val dy = sy - lastTouchY
                            lastTouchX = sx
                            lastTouchY = sy
                            onViewportGesture(dx, dy, 1f, 0f, sx, sy)
                        } else {
                            lastTouchX = sx
                            lastTouchY = sy
                        }
                    }

                    Mode.MULTI_GESTURE -> {
                        if (event.pointerCount == 3 && maxPointersSeen == 3 && trackingThreeFingerSwipe) {
                            val (cx, cy) = computeCentroid(event, 3)
                            val dx = cx - threeFingerStartX
                            val dy = cy - threeFingerStartY
                            if (hypot(dx, dy) > MULTI_TAP_SLOP_PX) {
                                multiMovedBeyondTapSlop = true
                            }
                            if (
                                settings.threeFingerQuickMenuEnabled &&
                                !threeFingerSwipeTriggered &&
                                dy > THREE_FINGER_SWIPE_DOWN_PX &&
                                dy > abs(dx) * 1.15f
                            ) {
                                threeFingerSwipeTriggered = true
                                multiMovedBeyondTapSlop = true
                                onQuickMenuGesture(cx, cy)
                            }
                        } else if (event.pointerCount == 2 && maxPointersSeen == 2 && !threeFingerSwipeTriggered) {
                            val x0 = event.getX(0)
                            val y0 = event.getY(0)
                            val x1 = event.getX(1)
                            val y1 = event.getY(1)

                            val midX = (x0 + x1) * 0.5f
                            val midY = (y0 + y1) * 0.5f
                            val span = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                            val angle = atan2(y1 - y0, x1 - x0)

                            val panDx = midX - prevMidX
                            val panDy = midY - prevMidY
                            val zoomFactor = if (prevSpan > 10f) span / prevSpan else 1f
                            var rotDelta = angle - prevAngle
                            if (rotDelta > Math.PI) rotDelta -= (2.0 * Math.PI).toFloat()
                            if (rotDelta < -Math.PI) rotDelta += (2.0 * Math.PI).toFloat()

                            var totalRot = angle - startAngle
                            if (totalRot > Math.PI) totalRot -= (2.0 * Math.PI).toFloat()
                            if (totalRot < -Math.PI) totalRot += (2.0 * Math.PI).toFloat()

                            if (
                                hypot(midX - startMidX, midY - startMidY) > MULTI_TAP_SLOP_PX ||
                                abs(span - startSpan) > MULTI_TAP_SLOP_PX ||
                                abs(totalRot) > 0.14f
                            ) {
                                multiMovedBeyondTapSlop = true
                            }

                            if (multiMovedBeyondTapSlop) {
                                onViewportGesture(panDx, panDy, zoomFactor, rotDelta, midX, midY)
                            }

                            prevMidX = midX
                            prevMidY = midY
                            prevSpan = span
                            prevAngle = angle
                        } else if (event.pointerCount >= 4) {
                            val (cx, cy) = computeCentroid(event, event.pointerCount)
                            if (hypot(cx - fourFingerStartX, cy - fourFingerStartY) > MULTI_TAP_SLOP_PX * 1.4f) {
                                multiMovedBeyondTapSlop = true
                            }
                        }
                    }

                    Mode.IDLE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedPointerId = event.getPointerId(event.actionIndex)
                if (mode == Mode.DRAWING && liftedPointerId == drawingPointerId) {
                    cancelQuickShapeHold()
                    val idx = event.actionIndex
                    val pt = if (quickShapeFiredForStroke && quickShapeHoldSuppressedMove) {
                        null
                    } else {
                        val isStylus = isStylusToolType(event.getToolType(idx))
                        toStrokePoint(event, idx, isStylus)
                    }
                    onStrokeEnd(pt)
                    rawStrokePoints.clear()
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    mode = Mode.IDLE
                } else if (mode == Mode.FILL_TAP && liftedPointerId == drawingPointerId) {
                    val idx = event.actionIndex
                    val sx = event.getX(idx)
                    val sy = event.getY(idx)
                    if (hypot(sx - downX, sy - downY) <= LONG_PRESS_SLOP_PX) {
                        val (cx, cy) = getTransform().screenToCanvas(sx, sy)
                        onFillTap(cx, cy)
                    }
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    mode = Mode.IDLE
                } else if (mode == Mode.TEXT_TAP && liftedPointerId == drawingPointerId) {
                    val idx = event.actionIndex
                    val sx = event.getX(idx)
                    val sy = event.getY(idx)
                    if (hypot(sx - downX, sy - downY) <= LONG_PRESS_SLOP_PX) {
                        val (cx, cy) = getTransform().screenToCanvas(sx, sy)
                        onTextTap(cx, cy)
                    }
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    mode = Mode.IDLE
                } else if (mode == Mode.SELECTING && liftedPointerId == drawingPointerId) {
                    val idx = event.actionIndex
                    val (cx, cy) = getTransform().screenToCanvas(event.getX(idx), event.getY(idx))
                    onSelectionEnd(cx, cy)
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    mode = Mode.IDLE
                } else if (mode == Mode.LIQUIFYING && liftedPointerId == drawingPointerId) {
                    onLiquifyEnd()
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    mode = Mode.IDLE
                } else if (mode == Mode.MULTI_GESTURE && event.pointerCount == 3) {
                    // Remaining 2 pointers: re-anchor metrics cleanly
                    val lifted = event.actionIndex
                    val remaining = (0 until 3).filter { it != lifted }
                    if (remaining.size == 2) {
                        val x0 = event.getX(remaining[0])
                        val y0 = event.getY(remaining[0])
                        val x1 = event.getX(remaining[1])
                        val y1 = event.getY(remaining[1])
                        prevMidX = (x0 + x1) * 0.5f
                        prevMidY = (y0 + y1) * 0.5f
                        prevSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                        prevAngle = atan2(y1 - y0, x1 - x0)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                cancelQuickShapeHold()
                when (mode) {
                    Mode.DRAWING -> {
                        val pt = if (quickShapeFiredForStroke && quickShapeHoldSuppressedMove) {
                            null
                        } else {
                            val idx = event.findPointerIndex(drawingPointerId)
                            if (idx >= 0) {
                                val isStylus = isStylusToolType(event.getToolType(idx))
                                toStrokePoint(event, idx, isStylus)
                            } else {
                                null
                            }
                        }
                        onStrokeEnd(pt)
                        rawStrokePoints.clear()
                        drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.EYEDROPPER -> {
                        dismissEyedropperLoupe()
                        eyedropperPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.FILL_TAP -> {
                        if (hypot(event.x - downX, event.y - downY) <= LONG_PRESS_SLOP_PX) {
                            val (cx, cy) = getTransform().screenToCanvas(event.x, event.y)
                            onFillTap(cx, cy)
                        }
                        drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.TEXT_TAP -> {
                        if (hypot(event.x - downX, event.y - downY) <= LONG_PRESS_SLOP_PX) {
                            val (cx, cy) = getTransform().screenToCanvas(event.x, event.y)
                            onTextTap(cx, cy)
                        }
                        drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.SELECTING -> {
                        val (cx, cy) = getTransform().screenToCanvas(event.x, event.y)
                        onSelectionEnd(cx, cy)
                        drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.LIQUIFYING -> {
                        onLiquifyEnd()
                        drawingPointerId = MotionEvent.INVALID_POINTER_ID
                    }

                    Mode.MULTI_GESTURE -> {
                        val duration = event.eventTime - multiDownTimeMs
                        if (
                            !multiMovedBeyondTapSlop &&
                            !threeFingerSwipeTriggered &&
                            duration <= MULTI_TAP_TIMEOUT_MS
                        ) {
                            when {
                                maxPointersSeen == 2 && settings.twoFingerUndoEnabled -> onUndoGesture()
                                maxPointersSeen == 3 && settings.threeFingerRedoEnabled -> onRedoGesture()
                                maxPointersSeen == 4 && settings.fourFingerZenEnabled -> onZenModeGesture()
                            }
                        }
                    }

                    else -> Unit
                }
                mode = Mode.IDLE
                maxPointersSeen = 0
                trackingThreeFingerSwipe = false
                threeFingerSwipeTriggered = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                cancelQuickShapeHold()
                dismissEyedropperLoupe()
                when (mode) {
                    Mode.DRAWING -> onStrokeCancel()
                    Mode.SELECTING -> onSelectionCancel()
                    Mode.LIQUIFYING -> onLiquifyCancel()
                    else -> Unit
                }
                rawStrokePoints.clear()
                drawingPointerId = MotionEvent.INVALID_POINTER_ID
                eyedropperPointerId = MotionEvent.INVALID_POINTER_ID
                mode = Mode.IDLE
                maxPointersSeen = 0
                trackingThreeFingerSwipe = false
                threeFingerSwipeTriggered = false
                return true
            }
        }
        return false
    }

    private fun isStylusToolType(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    private fun isFingerToolType(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_FINGER || toolType == MotionEvent.TOOL_TYPE_UNKNOWN

    private fun isQuickShapeEligibleTool(): Boolean {
        val tool = getActiveTool()
        return tool == ActiveTool.BRUSH || tool == ActiveTool.ERASER
    }

    private fun initTwoFingerMetrics(event: MotionEvent) {
        val x0 = event.getX(0)
        val y0 = event.getY(0)
        val x1 = event.getX(1)
        val y1 = event.getY(1)
        prevMidX = (x0 + x1) * 0.5f
        prevMidY = (y0 + y1) * 0.5f
        prevSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        prevAngle = atan2(y1 - y0, x1 - x0)

        startMidX = prevMidX
        startMidY = prevMidY
        startSpan = prevSpan
        startAngle = prevAngle
    }

    private fun computeCentroid(event: MotionEvent, count: Int): Pair<Float, Float> {
        val n = count.coerceAtMost(event.pointerCount).coerceAtLeast(1)
        var sx = 0f
        var sy = 0f
        for (i in 0 until n) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        return Pair(sx / n, sy / n)
    }

    // -------------------------------------------------------------------------
    // Finger-only Long-Press Eyedropper & Loupe
    // -------------------------------------------------------------------------

    private fun scheduleLongPressEyedropper(pointerId: Int) {
        cancelLongPress()
        val runnable = Runnable {
            pendingLongPressRunnable = null
            when (mode) {
                Mode.DRAWING -> {
                    cancelQuickShapeHold()
                    rawStrokePoints.clear()
                    onStrokeCancel()
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                }
                Mode.SELECTING -> {
                    onSelectionCancel()
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                }
                Mode.LIQUIFYING -> {
                    onLiquifyCancel()
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                }
                Mode.FILL_TAP, Mode.TEXT_TAP -> {
                    drawingPointerId = MotionEvent.INVALID_POINTER_ID
                }
                else -> Unit
            }
            if (
                mode == Mode.DRAWING ||
                mode == Mode.SINGLE_FINGER_PAN ||
                mode == Mode.FILL_TAP ||
                mode == Mode.SELECTING ||
                mode == Mode.LIQUIFYING ||
                mode == Mode.TEXT_TAP
            ) {
                mode = Mode.EYEDROPPER
                eyedropperPointerId = pointerId
                onEyedropperActivatedHaptic()
                updateEyedropperLoupeAndPick(lastTouchX, lastTouchY)
            }
        }
        pendingLongPressRunnable = runnable
        mainHandler.postDelayed(runnable, LONG_PRESS_EYEDROPPER_MS)
    }

    private fun cancelLongPress() {
        pendingLongPressRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingLongPressRunnable = null
    }

    private fun updateEyedropperLoupeAndPick(screenX: Float, screenY: Float) {
        loupeVisible = true
        onEyedropperLoupeChanged(
            EyedropperLoupeState(
                visible = true,
                screenX = screenX,
                screenY = screenY,
            ),
        )
        pickAtScreen(screenX, screenY)
    }

    private fun dismissEyedropperLoupe() {
        if (loupeVisible) {
            loupeVisible = false
            onEyedropperLoupeChanged(EyedropperLoupeState(visible = false))
        }
    }

    private fun pickAtScreen(screenX: Float, screenY: Float) {
        val (cx, cy) = getTransform().screenToCanvas(screenX, screenY)
        onEyedropperPick(cx, cy, screenX, screenY)
    }

    // -------------------------------------------------------------------------
    // QuickShape Hold Detection
    // -------------------------------------------------------------------------

    private fun resetQuickShapeState(firstPoint: StrokePoint, screenX: Float, screenY: Float) {
        cancelQuickShapeHold()
        rawStrokePoints.clear()
        rawStrokePoints.add(firstPoint)
        rawStrokeScreenLengthPx = 0f
        lastDrawScreenX = screenX
        lastDrawScreenY = screenY
        quickShapeAnchorX = screenX
        quickShapeAnchorY = screenY
        quickShapeFiredForStroke = false
        quickShapeHoldSuppressedMove = false
    }

    private fun updateQuickShapeHold(screenX: Float, screenY: Float, settings: StudioSettings) {
        if (quickShapeFiredForStroke || !settings.quickShapeEnabled || !isQuickShapeEligibleTool()) {
            return
        }
        if (rawStrokeScreenLengthPx < QUICK_SHAPE_MIN_PATH_PX) {
            quickShapeAnchorX = screenX
            quickShapeAnchorY = screenY
            cancelQuickShapeHold()
            return
        }

        val drift = hypot(screenX - quickShapeAnchorX, screenY - quickShapeAnchorY)
        if (drift > QUICK_SHAPE_HOLD_SLOP_PX) {
            quickShapeAnchorX = screenX
            quickShapeAnchorY = screenY
            scheduleQuickShapeHold()
        } else if (pendingQuickShapeRunnable == null) {
            scheduleQuickShapeHold()
        }
    }

    private fun scheduleQuickShapeHold() {
        cancelQuickShapeHold()
        val runnable = Runnable {
            pendingQuickShapeRunnable = null
            if (
                mode == Mode.DRAWING &&
                !quickShapeFiredForStroke &&
                rawStrokeScreenLengthPx >= QUICK_SHAPE_MIN_PATH_PX &&
                rawStrokePoints.size >= 2
            ) {
                quickShapeFiredForStroke = true
                quickShapeHoldSuppressedMove = true
                onQuickShapeHold(rawStrokePoints.toList())
            }
        }
        pendingQuickShapeRunnable = runnable
        mainHandler.postDelayed(runnable, QUICK_SHAPE_HOLD_MS)
    }

    private fun cancelQuickShapeHold() {
        pendingQuickShapeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingQuickShapeRunnable = null
    }

    private fun toStrokePoint(event: MotionEvent, pointerIndex: Int, isStylus: Boolean): StrokePoint {
        val sx = event.getX(pointerIndex)
        val sy = event.getY(pointerIndex)
        val (cx, cy) = getTransform().screenToCanvas(sx, sy)
        val pressure = if (isStylus) event.getPressure(pointerIndex) else 0.72f
        val tilt = if (isStylus) event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex) else 0f
        val orientation = if (isStylus) event.getOrientation(pointerIndex) else 0f
        return StrokePoint(
            x = cx,
            y = cy,
            pressure = pressure.coerceIn(0.02f, 1f),
            tilt = tilt,
            orientation = orientation,
            timestampMs = event.eventTime,
        )
    }

    companion object {
        private const val LONG_PRESS_SLOP_PX = 42f
        private const val LONG_PRESS_EYEDROPPER_MS = 420L
        private const val SINGLE_PAN_DEADZONE_PX = 12f
        private const val MULTI_TAP_SLOP_PX = 28f
        private const val MULTI_TAP_TIMEOUT_MS = 340L
        private const val STAGGER_LANDING_GRACE_MS = 140L
        private const val THREE_FINGER_SWIPE_DOWN_PX = 70f
        private const val QUICK_SHAPE_MIN_PATH_PX = 36f
        private const val QUICK_SHAPE_HOLD_SLOP_PX = 16f
        private const val QUICK_SHAPE_HOLD_MS = 520L
        private const val QUICK_SHAPE_POST_SNAP_DEADZONE_PX = 26f
    }
}
