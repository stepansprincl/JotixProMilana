import SwiftUI
import MetalKit
import UIKit

/// SwiftUI wrapper around `JottixMTKView` supporting Apple Pencil pressure/tilt/azimuth,
/// hover cursor, Pencil double-tap interaction, palm rejection, QuickShape hold, and multitouch gestures.
struct CanvasInputView: UIViewRepresentable {
    let renderer: JottixMetalRenderer
    let settings: StudioSettings
    let activeTool: ActiveTool
    let onStrokeBegin: (StrokePoint, Bool) -> Void
    let onStrokeMove: ([StrokePoint]) -> Void
    let onStrokeEnd: (StrokePoint?) -> Void
    let onStrokeCancel: () -> Void
    let onViewportGesture: (Float, Float, Float, Float, Float, Float) -> Void
    let onUndoGesture: () -> Void
    let onRedoGesture: () -> Void
    let onEyedropperPick: (Float, Float, Float, Float) -> Void
    let onHoverChanged: (HoverCursorState) -> Void
    let onEyedropperLoupeChanged: (EyedropperLoupeState) -> Void
    let onZenModeGesture: () -> Void
    let onQuickMenuGesture: (Float, Float) -> Void
    let onQuickShapeHold: ([StrokePoint]) -> Void
    let onFillTap: (Float, Float) -> Void
    let onSelectionBegin: (Float, Float) -> Void
    let onSelectionMove: (Float, Float) -> Void
    let onSelectionEnd: (Float, Float) -> Void
    let onSelectionCancel: () -> Void
    let onLiquifyBegin: (Float, Float) -> Void
    let onLiquifyMove: (Float, Float, Float, Float) -> Void
    let onLiquifyEnd: () -> Void
    let onLiquifyCancel: () -> Void
    let onTextTap: (Float, Float) -> Void
    let onPencilDoubleTap: () -> Void

    func makeUIView(context: Context) -> JottixMTKView {
        let view = JottixMTKView(frame: .zero, device: renderer.device)
        view.coordinator = context.coordinator
        renderer.attach(mtkView: view)
        return view
    }

    func updateUIView(_ uiView: JottixMTKView, context: Context) {
        context.coordinator.parent = self
        uiView.coordinator = context.coordinator
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    @MainActor
    final class Coordinator: NSObject, UIPencilInteractionDelegate {
        var parent: CanvasInputView

        enum Mode {
            case idle, drawing, eyedropper, fillTap, selecting, liquifying, textTap, singleFingerPan, multiGesture
        }

        private var mode: Mode = .idle
        private weak var drawingTouch: UITouch?
        private weak var eyedropperTouch: UITouch?
        private var activeTouches: Set<UITouch> = []

        private var strokeStartTime: TimeInterval = 0
        private var downPoint = CGPoint.zero
        private var lastPoint = CGPoint.zero
        private var singlePanStarted = false
        private var prevLiquifyCanvas = CGPoint.zero

        private var maxPointersSeen = 0
        private var multiDownTime: TimeInterval = 0
        private var multiMovedBeyondSlop = false
        private var prevMid = CGPoint.zero
        private var prevSpan: CGFloat = 0
        private var prevAngle: CGFloat = 0
        private var threeFingerStart = CGPoint.zero
        private var trackingThreeFingerSwipe = false
        private var threeFingerTriggered = false
        private var fourFingerStart = CGPoint.zero

        // QuickShape
        private var rawStrokePoints: [StrokePoint] = []
        private var rawStrokeLengthPx: Float = 0
        private var lastDrawPoint = CGPoint.zero
        private var quickShapeAnchor = CGPoint.zero
        private var quickShapeFired = false
        private var quickShapeSuppressedMove = false

        private var longPressWorkItem: DispatchWorkItem?
        private var quickShapeWorkItem: DispatchWorkItem?

        init(parent: CanvasInputView) {
            self.parent = parent
            super.init()
        }

        // MARK: - Apple Pencil Double-Tap

        func pencilInteractionDidTap(_ interaction: UIPencilInteraction) {
            parent.onPencilDoubleTap()
        }

        // MARK: - Apple Pencil Hover

        @objc func handleHover(_ recognizer: UIHoverGestureRecognizer) {
            guard parent.settings.showStylusHoverCursor else {
                parent.onHoverChanged(HoverCursorState(visible: false))
                return
            }
            let loc = recognizer.location(in: recognizer.view)
            switch recognizer.state {
            case .began, .changed:
                parent.onHoverChanged(HoverCursorState(
                    visible: true,
                    screenX: Float(loc.x),
                    screenY: Float(loc.y),
                    isEraserTip: parent.activeTool == .eraser
                ))
            default:
                parent.onHoverChanged(HoverCursorState(visible: false))
            }
        }

        // MARK: - Touch Dispatch

        func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?, in view: UIView) {
            let wasEmpty = activeTouches.isEmpty
            for t in touches { activeTouches.insert(t) }

            if wasEmpty && activeTouches.count == 1, let touch = touches.first {
                handlePrimaryDown(touch, in: view)
            } else {
                handlePointerDown(touches, in: view)
            }
        }

        func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?, in view: UIView) {
            switch mode {
            case .drawing:
                guard let dt = drawingTouch, touches.contains(dt) else { return }
                let loc = dt.location(in: view)
                lastPoint = loc
                if quickShapeFired && quickShapeSuppressedMove {
                    if hypot(Float(loc.x - quickShapeAnchor.x), Float(loc.y - quickShapeAnchor.y)) > 20 {
                        quickShapeSuppressedMove = false
                    } else {
                        return
                    }
                }

                let coalesced = event?.coalescedTouches(for: dt) ?? [dt]
                var pts: [StrokePoint] = []
                pts.reserveCapacity(coalesced.count)
                for ct in coalesced {
                    let cLoc = ct.location(in: view)
                    let sp = toStrokePoint(ct, at: cLoc, in: view)
                    pts.append(sp)
                    updateQuickShapeTracking(sp, screenX: Float(cLoc.x), screenY: Float(cLoc.y))
                }
                if !pts.isEmpty {
                    parent.onStrokeMove(pts)
                }

            case .eyedropper:
                guard let et = eyedropperTouch, touches.contains(et) else { return }
                let loc = et.location(in: view)
                updateEyedropper(loc)

            case .fillTap, .textTap:
                guard let dt = drawingTouch, touches.contains(dt) else { return }
                let loc = dt.location(in: view)
                if hypot(loc.x - downPoint.x, loc.y - downPoint.y) > 42 {
                    cancelLongPress()
                }

            case .selecting:
                guard let dt = drawingTouch, touches.contains(dt) else { return }
                let loc = dt.location(in: view)
                if hypot(loc.x - downPoint.x, loc.y - downPoint.y) > 42 {
                    cancelLongPress()
                }
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
                parent.onSelectionMove(cx, cy)

            case .liquifying:
                guard let dt = drawingTouch, touches.contains(dt) else { return }
                let loc = dt.location(in: view)
                if hypot(loc.x - downPoint.x, loc.y - downPoint.y) > 42 {
                    cancelLongPress()
                }
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
                let dx = cx - Float(prevLiquifyCanvas.x)
                let dy = cy - Float(prevLiquifyCanvas.y)
                prevLiquifyCanvas = CGPoint(x: CGFloat(cx), y: CGFloat(cy))
                parent.onLiquifyMove(cx, cy, dx, dy)

            case .singleFingerPan:
                guard let t = activeTouches.first else { return }
                let loc = t.location(in: view)
                let dist = hypot(loc.x - downPoint.x, loc.y - downPoint.y)
                if !singlePanStarted && dist > 16 {
                    singlePanStarted = true
                    cancelLongPress()
                }
                if singlePanStarted {
                    let dx = Float(loc.x - lastPoint.x)
                    let dy = Float(loc.y - lastPoint.y)
                    parent.onViewportGesture(dx, dy, 1, 0, Float(loc.x), Float(loc.y))
                }
                lastPoint = loc

            case .multiGesture:
                handleMultiMove(in: view)

            case .idle:
                break
            }
        }

        func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?, in view: UIView) {
            for t in touches { activeTouches.remove(t) }
            if activeTouches.isEmpty {
                finishAll(endedTouches: touches, in: view)
            }
        }

        func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?, in view: UIView) {
            for t in touches { activeTouches.remove(t) }
            cancelLongPress()
            cancelQuickShapeHold()
            dismissEyedropper()
            if mode == .drawing { parent.onStrokeCancel() }
            else if mode == .selecting { parent.onSelectionCancel() }
            else if mode == .liquifying { parent.onLiquifyCancel() }
            if activeTouches.isEmpty {
                mode = .idle
                drawingTouch = nil
                eyedropperTouch = nil
            }
        }

        // MARK: - Internal Handlers

        private func handlePrimaryDown(_ touch: UITouch, in view: UIView) {
            cancelLongPress()
            cancelQuickShapeHold()
            dismissEyedropper()
            parent.onHoverChanged(HoverCursorState(visible: false))

            let isPencil = touch.type == .pencil
            let loc = touch.location(in: view)
            downPoint = loc
            lastPoint = loc
            singlePanStarted = false
            maxPointersSeen = 1
            multiDownTime = touch.timestamp
            multiMovedBeyondSlop = false
            trackingThreeFingerSwipe = false
            threeFingerTriggered = false

            let tool = parent.activeTool
            if tool == .eyedropper {
                mode = .eyedropper
                eyedropperTouch = touch
                triggerLightHaptic()
                updateEyedropper(loc)
                return
            }
            if tool == .text {
                mode = .textTap
                drawingTouch = touch
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
                return
            }
            if tool == .select {
                mode = .selecting
                drawingTouch = touch
                strokeStartTime = touch.timestamp
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
                parent.onSelectionBegin(cx, cy)
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
                return
            }
            if tool == .liquify {
                mode = .liquifying
                drawingTouch = touch
                strokeStartTime = touch.timestamp
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
                prevLiquifyCanvas = CGPoint(x: CGFloat(cx), y: CGFloat(cy))
                parent.onLiquifyBegin(cx, cy)
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
                return
            }
            if tool == .transform {
                mode = .singleFingerPan
                return
            }

            let shouldDraw = isPencil || parent.settings.inputMode == .stylusAndFingerDraw
            if tool == .fill && shouldDraw {
                mode = .fillTap
                drawingTouch = touch
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
                return
            }

            if shouldDraw {
                mode = .drawing
                drawingTouch = touch
                strokeStartTime = touch.timestamp
                let sp = toStrokePoint(touch, at: loc, in: view)
                resetQuickShape(sp, screenPoint: loc)
                parent.onStrokeBegin(sp, false)
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
            } else {
                mode = .singleFingerPan
                if !isPencil && parent.settings.longPressEyedropperEnabled {
                    scheduleLongPressEyedropper(for: touch, in: view)
                }
            }
        }

        private func handlePointerDown(_ newTouches: Set<UITouch>, in view: UIView) {
            cancelLongPress()
            maxPointersSeen = max(maxPointersSeen, activeTouches.count)

            // Palm rejection: ignore finger touches when Apple Pencil is drawing
            if let dt = drawingTouch, dt.type == .pencil,
               (mode == .drawing || mode == .fillTap || mode == .selecting || mode == .liquifying || mode == .textTap) {
                return
            }

            if mode == .drawing || mode == .selecting || mode == .liquifying {
                cancelQuickShapeHold()
                rawStrokePoints.removeAll()
                let elapsed = (newTouches.first?.timestamp ?? CACurrentMediaTime()) - strokeStartTime
                if mode == .drawing {
                    if elapsed < 0.18 { parent.onStrokeCancel() } else { parent.onStrokeEnd(nil) }
                } else if mode == .selecting {
                    parent.onSelectionCancel()
                } else if mode == .liquifying {
                    if elapsed < 0.18 { parent.onLiquifyCancel() } else { parent.onLiquifyEnd() }
                }
                drawingTouch = nil
            }
            if mode == .eyedropper {
                dismissEyedropper()
                eyedropperTouch = nil
            }

            mode = .multiGesture
            let arr = Array(activeTouches)
            if arr.count == 2 {
                multiDownTime = arr[0].timestamp
                multiMovedBeyondSlop = false
                let p0 = arr[0].location(in: view)
                let p1 = arr[1].location(in: view)
                prevMid = CGPoint(x: (p0.x + p1.x) * 0.5, y: (p0.y + p1.y) * 0.5)
                prevSpan = max(hypot(p1.x - p0.x, p1.y - p0.y), 1)
                prevAngle = atan2(p1.y - p0.y, p1.x - p0.x)
            } else if arr.count == 3 {
                threeFingerStart = centroid(of: arr, in: view)
                trackingThreeFingerSwipe = true
                threeFingerTriggered = false
            } else if arr.count >= 4 {
                fourFingerStart = centroid(of: arr, in: view)
                trackingThreeFingerSwipe = false
            }
        }

        private func handleMultiMove(in view: UIView) {
            let arr = Array(activeTouches)
            if arr.count >= 4 {
                let c = centroid(of: arr, in: view)
                if hypot(c.x - fourFingerStart.x, c.y - fourFingerStart.y) > 36 {
                    multiMovedBeyondSlop = true
                }
            }
            if arr.count == 3 && trackingThreeFingerSwipe && !threeFingerTriggered {
                let c = centroid(of: arr, in: view)
                let dy = c.y - threeFingerStart.y
                let dist = hypot(c.x - threeFingerStart.x, dy)
                if dist > 28 { multiMovedBeyondSlop = true }
                if dy >= 96 && abs(c.x - threeFingerStart.x) < dy * 0.85 && parent.settings.threeFingerQuickMenuEnabled {
                    threeFingerTriggered = true
                    triggerLightHaptic()
                    parent.onQuickMenuGesture(Float(c.x), Float(c.y))
                }
            }
            if arr.count == 2 {
                let p0 = arr[0].location(in: view)
                let p1 = arr[1].location(in: view)
                let mid = CGPoint(x: (p0.x + p1.x) * 0.5, y: (p0.y + p1.y) * 0.5)
                let span = max(hypot(p1.x - p0.x, p1.y - p0.y), 1)
                let angle = atan2(p1.y - p0.y, p1.x - p0.x)

                let panDx = Float(mid.x - prevMid.x)
                let panDy = Float(mid.y - prevMid.y)
                let zoomFactor = Float(span / max(prevSpan, 1))
                var rotDelta = Float(angle - prevAngle)
                if rotDelta > .pi { rotDelta -= 2 * .pi }
                if rotDelta < -.pi { rotDelta += 2 * .pi }

                if hypot(panDx, panDy) > 3 || abs(zoomFactor - 1) > 0.015 || abs(rotDelta) > 0.025 {
                    multiMovedBeyondSlop = true
                }

                parent.onViewportGesture(panDx, panDy, zoomFactor, rotDelta, Float(mid.x), Float(mid.y))
                prevMid = mid
                prevSpan = span
                prevAngle = angle
            }
        }

        private func finishAll(endedTouches: Set<UITouch>, in view: UIView) {
            cancelLongPress()
            cancelQuickShapeHold()

            let lastTouch = endedTouches.first
            let endLoc = lastTouch?.location(in: view) ?? lastPoint
            let endTime = lastTouch?.timestamp ?? CACurrentMediaTime()

            switch mode {
            case .drawing:
                if let dt = drawingTouch {
                    let loc = dt.location(in: view)
                    parent.onStrokeEnd(quickShapeFired ? nil : toStrokePoint(dt, at: loc, in: view))
                } else {
                    parent.onStrokeEnd(nil)
                }
            case .eyedropper:
                dismissEyedropper()
            case .fillTap:
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(endLoc.x), screenY: Float(endLoc.y))
                parent.onFillTap(cx, cy)
            case .textTap:
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(endLoc.x), screenY: Float(endLoc.y))
                parent.onTextTap(cx, cy)
            case .selecting:
                let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(endLoc.x), screenY: Float(endLoc.y))
                parent.onSelectionEnd(cx, cy)
            case .liquifying:
                parent.onLiquifyEnd()
            case .multiGesture:
                let duration = endTime - multiDownTime
                if !multiMovedBeyondSlop && !threeFingerTriggered && duration <= 0.34 {
                    if maxPointersSeen == 2 && parent.settings.twoFingerUndoEnabled {
                        parent.onUndoGesture()
                    } else if maxPointersSeen == 3 && parent.settings.threeFingerRedoEnabled {
                        parent.onRedoGesture()
                    } else if maxPointersSeen >= 4 && parent.settings.fourFingerZenEnabled {
                        parent.onZenModeGesture()
                    }
                }
            default:
                break
            }

            mode = .idle
            drawingTouch = nil
            eyedropperTouch = nil
            rawStrokePoints.removeAll()
        }

        // MARK: - Helpers

        private func toStrokePoint(_ touch: UITouch, at loc: CGPoint, in view: UIView) -> StrokePoint {
            let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
            let pressure: Float
            if touch.type == .pencil && touch.maximumPossibleForce > 0 {
                pressure = min(max(Float(touch.force / touch.maximumPossibleForce), 0.02), 1)
            } else {
                pressure = 0.72
            }
            let tilt: Float = touch.type == .pencil
                ? min(max(Float(CGFloat.pi * 0.5 - touch.altitudeAngle), 0), Float.pi * 0.5)
                : 0
            let azimuth: Float = touch.type == .pencil
                ? Float(touch.azimuthAngle(in: view))
                : 0
            return StrokePoint(
                x: cx,
                y: cy,
                pressure: pressure,
                tilt: tilt,
                orientation: azimuth,
                timestampMs: Int64(touch.timestamp * 1000)
            )
        }

        private func updateEyedropper(_ loc: CGPoint) {
            let (cx, cy) = parent.renderer.transform.screenToCanvas(screenX: Float(loc.x), screenY: Float(loc.y))
            parent.onEyedropperPick(cx, cy, Float(loc.x), Float(loc.y))
            parent.onEyedropperLoupeChanged(EyedropperLoupeState(visible: true, screenX: Float(loc.x), screenY: Float(loc.y)))
        }

        private func dismissEyedropper() {
            parent.onEyedropperLoupeChanged(EyedropperLoupeState(visible: false))
        }

        private func scheduleLongPressEyedropper(for touch: UITouch, in view: UIView) {
            cancelLongPress()
            let item = DispatchWorkItem { [weak self, weak touch, weak view] in
                guard let self, let touch, let view else { return }
                guard self.activeTouches.count == 1, self.activeTouches.contains(touch) else { return }
                let loc = touch.location(in: view)
                if hypot(loc.x - self.downPoint.x, loc.y - self.downPoint.y) > 42 { return }
                if self.mode == .drawing { self.parent.onStrokeCancel() }
                else if self.mode == .selecting { self.parent.onSelectionCancel() }
                else if self.mode == .liquifying { self.parent.onLiquifyCancel() }
                self.cancelQuickShapeHold()
                self.mode = .eyedropper
                self.eyedropperTouch = touch
                self.drawingTouch = nil
                self.triggerLightHaptic()
                self.updateEyedropper(loc)
            }
            longPressWorkItem = item
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.42, execute: item)
        }

        private func cancelLongPress() {
            longPressWorkItem?.cancel()
            longPressWorkItem = nil
        }

        private func resetQuickShape(_ firstPt: StrokePoint, screenPoint: CGPoint) {
            rawStrokePoints = [firstPt]
            rawStrokeLengthPx = 0
            lastDrawPoint = screenPoint
            quickShapeAnchor = screenPoint
            quickShapeFired = false
            quickShapeSuppressedMove = false
            cancelQuickShapeHold()
        }

        private func updateQuickShapeTracking(_ pt: StrokePoint, screenX: Float, screenY: Float) {
            rawStrokePoints.append(pt)
            let dx = screenX - Float(lastDrawPoint.x)
            let dy = screenY - Float(lastDrawPoint.y)
            rawStrokeLengthPx += hypot(dx, dy)
            lastDrawPoint = CGPoint(x: CGFloat(screenX), y: CGFloat(screenY))

            if hypot(Float(screenX) - Float(quickShapeAnchor.x), Float(screenY) - Float(quickShapeAnchor.y)) > 16 {
                quickShapeAnchor = CGPoint(x: CGFloat(screenX), y: CGFloat(screenY))
                cancelQuickShapeHold()
                if parent.settings.quickShapeEnabled && !quickShapeFired && rawStrokeLengthPx >= 36 {
                    let item = DispatchWorkItem { [weak self] in
                        guard let self, self.mode == .drawing, !self.quickShapeFired, self.rawStrokePoints.count >= 4 else { return }
                        self.quickShapeFired = true
                        self.quickShapeSuppressedMove = true
                        self.triggerLightHaptic()
                        self.parent.onQuickShapeHold(self.rawStrokePoints)
                    }
                    quickShapeWorkItem = item
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.52, execute: item)
                }
            }
        }

        private func cancelQuickShapeHold() {
            quickShapeWorkItem?.cancel()
            quickShapeWorkItem = nil
        }

        private func centroid(of touches: [UITouch], in view: UIView) -> CGPoint {
            var sx: CGFloat = 0, sy: CGFloat = 0
            for t in touches {
                let p = t.location(in: view)
                sx += p.x; sy += p.y
            }
            let n = CGFloat(max(touches.count, 1))
            return CGPoint(x: sx / n, y: sy / n)
        }

        private func triggerLightHaptic() {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
    }
}

final class JottixMTKView: MTKView {
    weak var coordinator: CanvasInputView.Coordinator? {
        didSet {
            pencilInteraction?.delegate = coordinator
        }
    }
    private var pencilInteraction: UIPencilInteraction?

    override init(frame frameRect: CGRect, device: MTLDevice?) {
        super.init(frame: frameRect, device: device)
        isMultipleTouchEnabled = true
        isUserInteractionEnabled = true

        let hover = UIHoverGestureRecognizer(target: self, action: #selector(handleHover(_:)))
        addGestureRecognizer(hover)

        let interaction = UIPencilInteraction()
        interaction.delegate = coordinator
        addInteraction(interaction)
        self.pencilInteraction = interaction
    }

    required init(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    @objc private func handleHover(_ recognizer: UIHoverGestureRecognizer) {
        coordinator?.handleHover(recognizer)
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        coordinator?.touchesBegan(touches, with: event, in: self)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        coordinator?.touchesMoved(touches, with: event, in: self)
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        coordinator?.touchesEnded(touches, with: event, in: self)
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        coordinator?.touchesCancelled(touches, with: event, in: self)
    }
}
