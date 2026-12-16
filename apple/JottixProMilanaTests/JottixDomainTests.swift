import XCTest
@testable import JottixProMilana

final class JottixDomainTests: XCTestCase {

    func testPressureCurveIdentityAndPresets() {
        XCTAssertEqual(PressureCurve.linear.evaluate(0.0), 0.0, accuracy: 1e-4)
        XCTAssertEqual(PressureCurve.linear.evaluate(0.5), 0.5, accuracy: 1e-4)
        XCTAssertEqual(PressureCurve.linear.evaluate(1.0), 1.0, accuracy: 1e-4)

        let softVal = PressureCurve.soft.evaluate(0.28)
        XCTAssertEqual(softVal, 0.58, accuracy: 1e-3)
        let firmVal = PressureCurve.firm.evaluate(0.35)
        XCTAssertEqual(firmVal, 0.14, accuracy: 1e-3)

        let added = PressureCurve.linear.withAddedPoint(x: 0.5, y: 0.8)
        XCTAssertEqual(added.points.count, 3)
        XCTAssertEqual(added.evaluate(0.5), 0.8, accuracy: 1e-3)
    }

    func testStrokeSmootherProducesStamps() {
        let smoother = StrokeSmoother(brush: DefaultBrushes.studioInk)
        let start = smoother.begin(StrokePoint(x: 100, y: 100, pressure: 0.5))
        XCTAssertEqual(start.count, 1)

        var moved: [BrushStamp] = []
        for i in 1...10 {
            moved.append(contentsOf: smoother.addPoint(StrokePoint(x: 100 + Float(i) * 20, y: 100 + Float(i) * 5, pressure: 0.7)))
        }
        moved.append(contentsOf: smoother.end(nil))
        XCTAssertGreaterThan(moved.count, 5)
    }

    func testCanvasTransformRoundTrip() {
        var tf = CanvasTransform(canvasWidth: 2048, canvasHeight: 2048, viewportWidth: 1200, viewportHeight: 900)
        tf = tf.fitToViewport()
        tf = tf.applyGesture(panDx: 45, panDy: -30, zoomFactor: 1.5, rotationDeltaRad: 0.4, pivotX: 600, pivotY: 450)
        let (cx, cy) = tf.screenToCanvas(screenX: 720, screenY: 310)
        let (sx, sy) = tf.canvasToScreen(canvasX: cx, canvasY: cy)
        XCTAssertEqual(sx, 720, accuracy: 1e-2)
        XCTAssertEqual(sy, 310, accuracy: 1e-2)
    }

    func testSymmetryTransformRadialAndMirror() {
        let cfg = DrawingGuideConfig(mode: .symmetryRadial, radialSegments: 6, radialRotationalOnly: false)
        let paths = SymmetryTransform.mirrorPoints([StrokePoint(x: 120, y: 80)], config: cfg, canvasW: 400, canvasH: 400)
        XCTAssertEqual(paths.count, 12)

        let stampCfg = DrawingGuideConfig(mode: .symmetryQuadrant)
        let stamps = SymmetryTransform.mirrorStamps(
            [BrushStamp(x: 100, y: 100, radiusPx: 10, alpha: 1, angleRad: 0, aspectRatio: 1, seed: 0.5)],
            config: stampCfg,
            canvasW: 400,
            canvasH: 400
        )
        XCTAssertEqual(stamps.count, 4)
    }

    func testQuickShapeRecognizerLineAndCircle() {
        let linePts = (0...20).map { i in
            StrokePoint(x: 50 + Float(i) * 10, y: 100 + Float(i) * 2, pressure: 0.6)
        }
        let lineResult = QuickShapeRecognizer.recognize(rawPoints: linePts)
        XCTAssertEqual(lineResult?.shapeType, .line)

        let circlePts = (0...48).map { i -> StrokePoint in
            let a = (Float(i) / 48.0) * 2 * Float.pi
            return StrokePoint(x: 300 + cos(a) * 120, y: 300 + sin(a) * 120, pressure: 0.7)
        }
        let circleResult = QuickShapeRecognizer.recognize(rawPoints: circlePts)
        XCTAssertEqual(circleResult?.shapeType, .circle)
    }

    func testSelectionEngineRectAndInvert() {
        let mask = SelectionEngine.rasterizeRectangle(width: 64, height: 64, left: 10, top: 10, right: 30, bottom: 25)
        let bounds = SelectionEngine.computeBounds(mask: mask, width: 64, height: 64)
        XCTAssertEqual(bounds, SelectionBounds(left: 10, top: 10, right: 30, bottom: 25))

        let inv = SelectionEngine.invertMask(mask)
        XCTAssertEqual(inv[0], SelectionEngine.maskSelected)
        XCTAssertEqual(inv[15 * 64 + 15], SelectionEngine.maskUnselected)
    }

    func testFloodFillEngineBasicRegion() {
        let w = 16, h = 16
        var rgba = [UInt8](repeating: 0, count: w * h * 4)
        // Draw black opaque border box at x/y = 2..13
        for y in 2...13 {
            for x in 2...13 {
                if x == 2 || x == 13 || y == 2 || y == 13 {
                    let off = (y * w + x) * 4
                    rgba[off] = 0; rgba[off + 1] = 0; rgba[off + 2] = 0; rgba[off + 3] = 255
                }
            }
        }
        let result = FloodFillEngine.floodFill(
            targetRgba: rgba,
            referenceRgba: nil,
            width: w,
            height: h,
            startX: 6,
            startY: 6,
            fillColorArgb: 0xFFFF0000,
            tolerance: 0.05
        )
        XCTAssertNotNil(result)
        XCTAssertGreaterThan(result?.filledPixelCount ?? 0, 80)
    }

    func testUndoHistoryManagerCompressionRoundTrip() {
        let mgr = UndoHistoryManager(maxSteps: 10)
        let before = [UInt8](repeating: 10, count: 400)
        let after = [UInt8](repeating: 220, count: 400)
        mgr.pushPixelPatch(layerId: "L1", x: 0, y: 0, width: 10, height: 10, beforeRaw: before, afterRaw: after)
        XCTAssertTrue(mgr.canUndo)
        let popped = mgr.popUndo()
        XCTAssertNotNil(popped)
        let decodedBefore = UndoHistoryManager.decompress(popped!.beforeCompressed, expectedSize: 400)
        XCTAssertEqual(decodedBefore, before)
        XCTAssertTrue(mgr.canRedo)
    }

    func testLayerTransformStateModes() {
        let tf = LayerTransformState.forBounds(left: 100, top: 100, right: 300, bottom: 200)
        let corners = tf.applyRotate90().computeCornerPairs()
        XCTAssertEqual(corners.count, 4)
        let distort = tf.withMode(.distort)
        XCTAssertEqual(distort.mode, .distort)
        XCTAssertEqual(distort.distortCorners.count, 4)
    }

    func testPsdCodecRoundTrip() throws {
        let w = 8, h = 8
        var layerBytes = [UInt8](repeating: 0, count: w * h * 4)
        for i in 0..<(w * h) {
            let off = i * 4
            layerBytes[off] = 120
            layerBytes[off + 1] = 60
            layerBytes[off + 2] = 200
            layerBytes[off + 3] = 255
        }
        let doc = PsdRawDocument(
            width: w,
            height: h,
            dpi: 300,
            layers: [
                PsdRawLayer(
                    name: "Vrstva 1 — Milan",
                    opacity: 0.8,
                    blendMode: .multiply,
                    isVisible: true,
                    left: 0,
                    top: 0,
                    width: w,
                    height: h,
                    premulRgbaBytes: layerBytes
                )
            ],
            compositePremulRgba: layerBytes
        )
        let encoded = PsdCodec.writePsdRaw(doc)
        let decoded = try PsdCodec.readPsdRaw(data: encoded)
        XCTAssertEqual(decoded.width, w)
        XCTAssertEqual(decoded.height, h)
        XCTAssertEqual(decoded.dpi, 300)
        XCTAssertEqual(decoded.layers.count, 1)
        XCTAssertEqual(decoded.layers[0].name, "Vrstva 1 — Milan")
        XCTAssertEqual(decoded.layers[0].blendMode, .multiply)
    }
}
