import Foundation
import Metal
import MetalKit
import simd
import UIKit

// MARK: - Swift <-> Metal Uniform & Instance Layouts

private struct StampInstanceData {
    var geom: SIMD4<Float>
    var attr: SIMD4<Float>
    var smudgeDelta: SIMD2<Float>
    var pad: SIMD2<Float> = .zero
}

private struct BrushStampUniforms {
    var colorAndTip: SIMD4<Float>
    var canvasSize: SIMD2<Float>
    var hardness: Float
    var grainStrength: Float
    var grainScale: Float
    var pad0: Float = 0
    var pad1: SIMD2<Float> = .zero
}

private struct SmudgeStampUniforms {
    var canvasSize: SIMD2<Float>
    var hardness: Float
    var grainStrength: Float
    var grainScale: Float
    var smudgeStrength: Float
    var tipType: Int32
    var alphaLock: Int32
    var hasSelectionMask: Int32
    var pad0: Int32 = 0
}

private struct StrokeBakeUniforms {
    var strokeOpacity: Float
    var isEraser: Int32
    var alphaLock: Int32
    var hasSelectionMask: Int32
}

private struct LayerCompositeUniforms {
    var layerOpacity: Float
    var blendMode: Int32
    var hasActiveStroke: Int32
    var strokeOnMask: Int32
    var strokeOpacity: Float
    var strokeIsEraser: Int32
    var alphaLock: Int32
    var hasLayerMask: Int32
    var hasClippingMask: Int32
    var clipBaseAlphaScale: Float
    var hasClipBaseMask: Int32
    var hasSelectionMask: Int32
}

private struct CanvasDisplayUniforms {
    var mvpMatrix: simd_float4x4
    var canvasSize: SIMD2<Float>
    var checkerSizePx: Float
    var pad0: Float = 0
}

private struct FilterHsbCurvesUniforms {
    var hueShift: Float
    var saturation: Float
    var brightness: Float
    var hasCurve: Int32
    var hasSelectionMask: Int32
    var pad0: Int32 = 0
    var pad1: SIMD2<Float> = .zero
}

private struct FilterBlurUniforms {
    var texelSize: SIMD2<Float>
    var direction: SIMD2<Float>
    var radius: Float
    var hasSelectionMask: Int32
    var pad0: SIMD2<Float> = .zero
}

private struct FilterSharpenUniforms {
    var texelSize: SIMD2<Float>
    var strength: Float
    var hasSelectionMask: Int32
}

private struct LiquifyUniforms {
    var canvasSize: SIMD2<Float>
    var center: SIMD2<Float>
    var delta: SIMD2<Float>
    var radius: Float
    var strength: Float
    var mode: Int32
    var hasSelectionMask: Int32
    var pad0: SIMD2<Float> = .zero
}

private struct TransformQuadUniforms {
    var canvasSize: SIMD2<Float>
    var cornerTL: SIMD2<Float>
    var cornerTR: SIMD2<Float>
    var cornerBR: SIMD2<Float>
    var cornerBL: SIMD2<Float>
    var pad0: SIMD2<Float> = .zero
    var srcUvRect: SIMD4<Float>
}

private struct MaskExtractUniforms {
    var invertMask: Int32
    var pad0: Int32 = 0
    var pad1: SIMD2<Float> = .zero
}

/// Core Metal 2D GPU rendering engine for Jottix pro Milana.
@MainActor
final class JottixMetalRenderer: NSObject, MTKViewDelegate {
    private static let maskUndoPrefix = "__mask__:"
    private static let maxLayerThumbEdge = 96
    private static let maxCompositePreviewEdge = 256
    private static let compositePreviewThrottleMs: TimeInterval = 0.08
    private static let transformGridSubdivisions = 12

    // Callbacks
    var onTransformChanged: ((CanvasTransform) -> Void)?
    var onHistoryChanged: ((Bool, Bool) -> Void)?
    var onColorSampled: ((UInt32) -> Void)?
    var onCanvasModified: (() -> Void)?
    var onSurfaceReady: (() -> Void)?
    var onLayerThumbnailUpdated: ((String, UIImage) -> Void)?
    var onCompositePreviewUpdated: ((UIImage) -> Void)?
    var onLayerMaskThumbnailUpdated: ((String, UIImage?) -> Void)?

    // Metal Core
    let device: MTLDevice
    private let commandQueue: MTLCommandQueue
    private weak var mtkView: MTKView?

    // Pipelines
    private var brushPipeline: MTLRenderPipelineState?
    private var smudgePipeline: MTLRenderPipelineState?
    private var strokeBakePipeline: MTLRenderPipelineState?
    private var layerCompositePipeline: MTLRenderPipelineState?
    private var canvasDisplayPipeline: MTLRenderPipelineState?
    private var filterHsbCurvesPipeline: MTLRenderPipelineState?
    private var filterBlurPipeline: MTLRenderPipelineState?
    private var filterSharpenPipeline: MTLRenderPipelineState?
    private var liquifyPipeline: MTLRenderPipelineState?
    private var transformQuadPipeline: MTLRenderPipelineState?
    private var maskExtractPipeline: MTLRenderPipelineState?

    // Static grid buffer for Free Transform
    private var transformGridBuffer: MTLBuffer?
    private var transformGridVertexCount: Int = 0

    // State
    private(set) var transform = CanvasTransform()
    private(set) var isReady = false
    private(set) var editingMaskForLayerId: String? = nil

    private var canvasWidth = 1920
    private var canvasHeight = 1080
    private var backgroundColorArgb: Int32 = Int32(bitPattern: 0xFFFFFFFF)
    private var backgroundVisible: Bool = true
    private var workspaceBackdrop = MTLClearColor(red: 0.086, green: 0.090, blue: 0.102, alpha: 1.0)

    private var layers: [LayerModel] = []
    private var activeLayerId: String = ""
    private var layerTextures: [String: MetalLayerTexture] = [:]
    private var layerMaskTextures: [String: MetalLayerTexture] = [:]
    private var guideConfig = DrawingGuideConfig()

    // Scratch & compositing buffers
    private var strokeTexture: MetalLayerTexture?
    private var bakeTempTexture: MetalLayerTexture?
    private var compositeA: MetalLayerTexture?
    private var compositeB: MetalLayerTexture?
    private var lastComposite: MetalLayerTexture?

    // Session scratch buffers
    private var sessionBackupTex: MetalLayerTexture?
    private var transformBgTex: MetalLayerTexture?
    private var transformCutoutTex: MetalLayerTexture?

    // Selection & Curve LUT textures (R8Unorm)
    private var selectionMaskTex: MTLTexture?
    private var hasSelectionMask = false
    private var selectionMaskWidth = 0
    private var selectionMaskHeight = 0
    private var curveLutTex: MTLTexture?
    private var fallbackWhiteMaskTex: MTLTexture?

    // Session flags
    private var isFilterSessionActive = false
    private var filterTargetLayerId = ""
    private var isLiquifySessionActive = false
    private var liquifyTargetLayerId = ""
    private var isTransformSessionActive = false
    private var transformTargetLayerId = ""
    private var transformUsedSelection = false

    // Preview throttle
    private var compositePreviewDirty = false
    private var compositePreviewForce = false
    private var lastCompositePreviewTime: TimeInterval = 0

    // Active stroke state
    private var strokeSmoother: StrokeSmoother?
    private var activeStrokeBrush: BrushConfig?
    private var activeStrokeColorRgb = SIMD3<Float>(0, 0, 0)
    private var isStrokeInProgress = false
    private var isStrokeTargetingMask = false
    private var isQuickShapeLocked = false
    private var strokeAnchorPoint: StrokePoint?
    private var strokeDirtyMinX: Float = .infinity
    private var strokeDirtyMinY: Float = .infinity
    private var strokeDirtyMaxX: Float = -.infinity
    private var strokeDirtyMaxY: Float = -.infinity

    // Active smudge state
    private var smudgeSmoother: StrokeSmoother?
    private var activeSmudgeBrush: BrushConfig?
    private var isSmudgeInProgress = false
    private var isSmudgeTargetingMask = false
    private var smudgeTargetLayerId = ""
    private var smudgeAnchorPoint: StrokePoint?
    private var smudgeLastPositions: [(Float, Float)] = []

    // History
    private let history = UndoHistoryManager()

    override init() {
        guard let dev = MTLCreateSystemDefaultDevice(), let queue = dev.makeCommandQueue() else {
            fatalError("Metal is not supported on this device")
        }
        self.device = dev
        self.commandQueue = queue
        super.init()
        setupPipelines()
    }

    func attach(mtkView: MTKView) {
        self.mtkView = mtkView
        mtkView.device = device
        mtkView.colorPixelFormat = .bgra8Unorm
        mtkView.clearColor = workspaceBackdrop
        mtkView.enableSetNeedsDisplay = true
        mtkView.isPaused = true
        mtkView.delegate = self
        isReady = true
        onSurfaceReady?()
        requestRender()
    }

    func requestRender() {
        mtkView?.setNeedsDisplay()
    }

    private func setupPipelines() {
        guard let library = device.makeDefaultLibrary() else { return }

        // Premultiplied alpha blending pipeline descriptor helper
        func makePipeline(
            vertex: String,
            fragment: String,
            pixelFormat: MTLPixelFormat = .rgba8Unorm,
            blending: Bool = false
        ) -> MTLRenderPipelineState? {
            guard let vFn = library.makeFunction(name: vertex),
                  let fFn = library.makeFunction(name: fragment) else {
                return nil
            }
            let desc = MTLRenderPipelineDescriptor()
            desc.vertexFunction = vFn
            desc.fragmentFunction = fFn
            desc.colorAttachments[0].pixelFormat = pixelFormat
            if blending {
                desc.colorAttachments[0].isBlendingEnabled = true
                desc.colorAttachments[0].rgbBlendOperation = .add
                desc.colorAttachments[0].alphaBlendOperation = .add
                desc.colorAttachments[0].sourceRGBBlendFactor = .one
                desc.colorAttachments[0].destinationRGBBlendFactor = .oneMinusSourceAlpha
                desc.colorAttachments[0].sourceAlphaBlendFactor = .one
                desc.colorAttachments[0].destinationAlphaBlendFactor = .oneMinusSourceAlpha
            }
            return try? device.makeRenderPipelineState(descriptor: desc)
        }

        brushPipeline = makePipeline(vertex: "brushStampVertex", fragment: "brushStampFragment", blending: true)
        smudgePipeline = makePipeline(vertex: "smudgeStampVertex", fragment: "smudgeStampFragment", blending: false)
        strokeBakePipeline = makePipeline(vertex: "fullscreenVertex", fragment: "strokeBakeFragment", blending: false)
        layerCompositePipeline = makePipeline(vertex: "fullscreenVertex", fragment: "layerCompositeFragment", blending: false)
        canvasDisplayPipeline = makePipeline(vertex: "canvasDisplayVertex", fragment: "canvasDisplayFragment", pixelFormat: .bgra8Unorm, blending: false)
        filterHsbCurvesPipeline = makePipeline(vertex: "fullscreenVertex", fragment: "filterHsbCurvesFragment", blending: false)
        filterBlurPipeline = makePipeline(vertex: "fullscreenVertex", fragment: "filterBlurFragment", blending: false)
        filterSharpenPipeline = makePipeline(vertex: "fullscreenVertex", fragment: "filterSharpenFragment", blending: false)
        liquifyPipeline = makePipeline(vertex: "fullscreenVertex", fragment: "liquifyDisplaceFragment", blending: false)
        transformQuadPipeline = makePipeline(vertex: "transformQuadVertex", fragment: "transformQuadFragment", blending: true)
        maskExtractPipeline = makePipeline(vertex: "fullscreenVertex", fragment: "maskExtractFragment", blending: false)

        let gridData = buildTransformGridData(subdivisions: Self.transformGridSubdivisions)
        transformGridVertexCount = gridData.count
        transformGridBuffer = device.makeBuffer(bytes: gridData, length: gridData.count * MemoryLayout<SIMD2<Float>>.stride, options: .storageModeShared)

        fallbackWhiteMaskTex = createR8Texture(width: 1, height: 1, data: [0xFF])
        let identityLut = (0..<256).map { UInt8($0) }
        curveLutTex = createR8Texture(width: 256, height: 1, data: identityLut)
    }

    // MARK: - MTKViewDelegate

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {
        let w = max(Int(size.width / view.contentScaleFactor), 1)
        let h = max(Int(size.height / view.contentScaleFactor), 1)
        let firstFit = transform.viewportWidth != w || transform.viewportHeight != h
        transform.viewportWidth = w
        transform.viewportHeight = h
        if firstFit {
            transform = transform.fitToViewport()
        }
        onTransformChanged?(transform)
        requestRender()
    }

    func draw(in view: MTKView) {
        let comp = compositeLayersOnGpu()
        lastComposite = comp

        if let comp, let previewCb = onCompositePreviewUpdated, compositePreviewDirty {
            let now = CACurrentMediaTime()
            if compositePreviewForce || (now - lastCompositePreviewTime) >= Self.compositePreviewThrottleMs {
                compositePreviewDirty = false
                compositePreviewForce = false
                lastCompositePreviewTime = now
                if let img = downsampleImage(from: comp, maxEdge: Self.maxCompositePreviewEdge) {
                    previewCb(img)
                }
            }
        }

        guard let drawable = view.currentDrawable,
              let passDesc = view.currentRenderPassDescriptor,
              let cmdBuffer = commandQueue.makeCommandBuffer() else {
            return
        }

        passDesc.colorAttachments[0].clearColor = workspaceBackdrop
        passDesc.colorAttachments[0].loadAction = .clear
        passDesc.colorAttachments[0].storeAction = .store

        if let encoder = cmdBuffer.makeRenderCommandEncoder(descriptor: passDesc) {
            if let comp, let displayPipeline = canvasDisplayPipeline {
                encoder.setRenderPipelineState(displayPipeline)
                var uniforms = CanvasDisplayUniforms(
                    mvpMatrix: transform.buildCanvasToNdcMatrix(),
                    canvasSize: SIMD2<Float>(Float(canvasWidth), Float(canvasHeight)),
                    checkerSizePx: max(12 / max(transform.scale, 0.25), 8)
                )
                encoder.setVertexBytes(&uniforms, length: MemoryLayout<CanvasDisplayUniforms>.stride, index: 0)
                encoder.setFragmentBytes(&uniforms, length: MemoryLayout<CanvasDisplayUniforms>.stride, index: 0)
                encoder.setFragmentTexture(comp.texture, index: 0)
                encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            }
            encoder.endEncoding()
        }

        cmdBuffer.present(drawable)
        cmdBuffer.commit()
    }

    // MARK: - Document & Layer Management

    func setWorkspaceBackdrop(isDarkTheme: Bool) {
        workspaceBackdrop = isDarkTheme
            ? MTLClearColor(red: 0.086, green: 0.090, blue: 0.102, alpha: 1.0)
            : MTLClearColor(red: 0.84, green: 0.85, blue: 0.87, alpha: 1.0)
        mtkView?.clearColor = workspaceBackdrop
        requestRender()
    }

    func setDrawingGuide(_ config: DrawingGuideConfig) {
        guideConfig = config.clamped()
    }

    func loadDocument(
        width: Int,
        height: Int,
        backgroundColor: Int32,
        backgroundVisible: Bool,
        layerModels: [LayerModel],
        activeId: String,
        layerImages: [String: UIImage],
        maskImages: [String: UIImage] = [:],
        onLoaded: (() -> Void)? = nil
    ) {
        cancelActiveInteractionsInternal()
        releaseAllBuffers()

        canvasWidth = width
        canvasHeight = height
        backgroundColorArgb = backgroundColor
        self.backgroundVisible = backgroundVisible
        layers = layerModels
        activeLayerId = activeId
        editingMaskForLayerId = nil
        hasSelectionMask = false
        selectionMaskTex = nil
        history.clear()
        onHistoryChanged?(false, false)

        strokeTexture = MetalLayerTexture(device: device, width: width, height: height)
        bakeTempTexture = MetalLayerTexture(device: device, width: width, height: height)
        compositeA = MetalLayerTexture(device: device, width: width, height: height)
        compositeB = MetalLayerTexture(device: device, width: width, height: height)

        for layer in layerModels where layer.type != .group {
            if let tex = MetalLayerTexture(device: device, width: width, height: height) {
                if let img = layerImages[layer.id], let cg = img.cgImage {
                    tex.uploadCGImage(cg)
                }
                layerTextures[layer.id] = tex
            }

            if let maskImg = maskImages[layer.id], let cg = maskImg.cgImage {
                if let mTex = MetalLayerTexture(device: device, width: width, height: height) {
                    mTex.uploadCGImage(cg)
                    layerMaskTextures[layer.id] = mTex
                }
            } else if layer.hasLayerMask {
                if let mTex = MetalLayerTexture(device: device, width: width, height: height) {
                    mTex.fill(r: 255, g: 255, b: 255, a: 255)
                    layerMaskTextures[layer.id] = mTex
                }
            }
        }

        transform.canvasWidth = width
        transform.canvasHeight = height
        transform.flipHorizontal = false
        transform.flipVertical = false
        transform = transform.fitToViewport(resetFlip: true)
        onTransformChanged?(transform)

        for layer in layerModels where layer.type != .group {
            emitLayerThumbnail(layer.id)
            if layerMaskTextures[layer.id] != nil {
                emitLayerMaskThumbnail(layer.id)
            }
        }
        markCompositePreviewDirty(force: true)
        requestRender()
        onLoaded?()
    }

    func syncLayersState(
        layerModels: [LayerModel],
        activeId: String,
        backgroundColor: Int32,
        backgroundVisible: Bool
    ) {
        let activeLayerChanged = activeLayerId != activeId
        backgroundColorArgb = backgroundColor
        self.backgroundVisible = backgroundVisible
        activeLayerId = activeId
        layers = layerModels

        let validRasterIds = Set(layerModels.filter { $0.type != .group }.map { $0.id })
        for id in layerTextures.keys where !validRasterIds.contains(id) {
            layerTextures.removeValue(forKey: id)
            layerMaskTextures.removeValue(forKey: id)
            history.removeEntries(forLayerId: id)
            history.removeEntries(forLayerId: "\(Self.maskUndoPrefix)\(id)")
            if editingMaskForLayerId == id { editingMaskForLayerId = nil }
        }

        for layer in layerModels where layer.type != .group {
            if layerTextures[layer.id] == nil, canvasWidth > 0, canvasHeight > 0 {
                layerTextures[layer.id] = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
                emitLayerThumbnail(layer.id)
            }
            if layer.hasLayerMask, layerMaskTextures[layer.id] == nil, canvasWidth > 0, canvasHeight > 0 {
                if let mTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight) {
                    mTex.fill(r: 255, g: 255, b: 255, a: 255)
                    layerMaskTextures[layer.id] = mTex
                    emitLayerMaskThumbnail(layer.id)
                }
            } else if !layer.hasLayerMask, layerMaskTextures[layer.id] != nil {
                layerMaskTextures.removeValue(forKey: layer.id)
                history.removeEntries(forLayerId: "\(Self.maskUndoPrefix)\(layer.id)")
                if editingMaskForLayerId == layer.id { editingMaskForLayerId = nil }
                onLayerMaskThumbnailUpdated?(layer.id, nil)
            }
        }

        if activeLayerChanged, let editId = editingMaskForLayerId, editId != activeId {
            editingMaskForLayerId = nil
        }
        onHistoryChanged?(history.canUndo, history.canRedo)
        markCompositePreviewDirty(force: false)
        requestRender()
    }

    // MARK: - Layer Masks & Operations

    func addLayerMask(layerId: String) {
        guard canvasWidth > 0, canvasHeight > 0 else { return }
        if let layer = layers.first(where: { $0.id == layerId }), layer.type == .group { return }
        if layerMaskTextures[layerId] == nil {
            if let mTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight) {
                mTex.fill(r: 255, g: 255, b: 255, a: 255)
                layerMaskTextures[layerId] = mTex
                emitLayerMaskThumbnail(layerId)
                markCompositePreviewDirty(force: true)
                onCanvasModified?()
                requestRender()
            }
        }
    }

    func removeLayerMask(layerId: String) {
        let removed = layerMaskTextures.removeValue(forKey: layerId)
        if editingMaskForLayerId == layerId { editingMaskForLayerId = nil }
        history.removeEntries(forLayerId: "\(Self.maskUndoPrefix)\(layerId)")
        onHistoryChanged?(history.canUndo, history.canRedo)
        onLayerMaskThumbnailUpdated?(layerId, nil)
        if removed != nil {
            markCompositePreviewDirty(force: true)
            onCanvasModified?()
            requestRender()
        }
    }

    func setEditingMask(forLayerId layerId: String?) {
        editingMaskForLayerId = layerId
    }

    func duplicateLayerPixels(sourceLayerId: String, newLayerId: String) {
        guard let src = layerTextures[sourceLayerId],
              let dst = layerTextures[newLayerId] ?? MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight) else {
            return
        }
        layerTextures[newLayerId] = dst
        dst.uploadRGBA(src.readAllRGBA())

        if let srcMask = layerMaskTextures[sourceLayerId],
           let dstMask = layerMaskTextures[newLayerId] ?? MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight) {
            layerMaskTextures[newLayerId] = dstMask
            dstMask.uploadRGBA(srcMask.readAllRGBA())
            emitLayerMaskThumbnail(newLayerId)
        }

        emitLayerThumbnail(newLayerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        requestRender()
    }

    func clearLayer(layerId: String) {
        let targetingMask = editingMaskForLayerId == layerId && layerMaskTextures[layerId] != nil
        guard let tex = targetingMask ? layerMaskTextures[layerId] : layerTextures[layerId] else { return }
        let before = tex.readAllRGBA()
        if targetingMask {
            tex.fill(r: 255, g: 255, b: 255, a: 255)
        } else {
            tex.clear()
        }
        let after = tex.readAllRGBA()
        let historyId = targetingMask ? "\(Self.maskUndoPrefix)\(layerId)" : layerId
        history.pushPixelPatch(layerId: historyId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        onCanvasModified?()
        if targetingMask { emitLayerMaskThumbnail(layerId) } else { emitLayerThumbnail(layerId) }
        markCompositePreviewDirty(force: true)
        requestRender()
    }

    func mergeLayerDown(topLayerId: String, bottomLayerId: String, onMerged: () -> Void = {}) {
        cancelActiveInteractionsInternal()
        guard let topModel = layers.first(where: { $0.id == topLayerId }),
              let bottomTex = layerTextures[bottomLayerId],
              let topTex = layerTextures[topLayerId],
              let tempTex = bakeTempTexture else {
            return
        }

        let groupMap = buildGroupMap()
        let topEffectiveOpacity = min(max(topModel.opacity * resolveGroupOpacity(topModel, groupMap: groupMap), 0), 1)
        if topModel.isVisible && topEffectiveOpacity > 0.001 {
            let before = bottomTex.readAllRGBA()
            let topMaskTex = layerMaskTextures[topLayerId]
            runLayerCompositePass(
                dst: tempTex,
                backdrop: bottomTex.texture,
                layer: topTex.texture,
                activeStroke: topTex.texture,
                layerMask: (topMaskTex ?? topTex).texture,
                clipBase: bottomTex.texture,
                clipBaseMask: bottomTex.texture,
                uniforms: LayerCompositeUniforms(
                    layerOpacity: topEffectiveOpacity,
                    blendMode: topModel.blendMode.shaderId,
                    hasActiveStroke: 0,
                    strokeOnMask: 0,
                    strokeOpacity: 1,
                    strokeIsEraser: 0,
                    alphaLock: 0,
                    hasLayerMask: topMaskTex != nil ? 1 : 0,
                    hasClippingMask: 0,
                    clipBaseAlphaScale: 1,
                    hasClipBaseMask: 0,
                    hasSelectionMask: 0
                )
            )
            bottomTex.uploadRGBA(tempTex.readAllRGBA())
            let after = bottomTex.readAllRGBA()
            history.pushPixelPatch(layerId: bottomLayerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
            onHistoryChanged?(history.canUndo, history.canRedo)
            emitLayerThumbnail(bottomLayerId)
            markCompositePreviewDirty(force: true)
            onCanvasModified?()
        }
        onMerged()
        requestRender()
    }

    func flattenLayers(targetLayerId: String, onFlattened: () -> Void = {}) {
        cancelActiveInteractionsInternal()
        guard let targetTex = layerTextures[targetLayerId],
              let comp = compositeLayersOnGpu(includeBackground: false) else {
            return
        }
        targetTex.uploadRGBA(comp.readAllRGBA())
        history.clear()
        onHistoryChanged?(false, false)
        emitLayerThumbnail(targetLayerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        onFlattened()
        requestRender()
    }

    func importImageToLayer(layerId: String, image: UIImage, onDone: (() -> Void)? = nil) {
        guard let tex = layerTextures[layerId] ?? MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight),
              let cg = image.cgImage else {
            onDone?()
            return
        }
        layerTextures[layerId] = tex
        let before = tex.readAllRGBA()

        // Fit image preserving aspect ratio centered on canvas
        var bytes = [UInt8](repeating: 0, count: canvasWidth * canvasHeight * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        if let ctx = CGContext(
            data: &bytes,
            width: canvasWidth,
            height: canvasHeight,
            bitsPerComponent: 8,
            bytesPerRow: canvasWidth * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) {
            let iw = CGFloat(cg.width)
            let ih = CGFloat(cg.height)
            let cw = CGFloat(canvasWidth)
            let ch = CGFloat(canvasHeight)
            let scale = min(cw / max(iw, 1), ch / max(ih, 1))
            let dw = iw * scale
            let dh = ih * scale
            let dx = (cw - dw) * 0.5
            let dy = (ch - dh) * 0.5
            ctx.draw(cg, in: CGRect(x: dx, y: dy, width: dw, height: dh))
            tex.uploadRGBA(bytes)
        }

        let after = tex.readAllRGBA()
        history.pushPixelPatch(layerId: layerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        emitLayerThumbnail(layerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        requestRender()
        onDone?()
    }

    func uploadRGBA(toLayerId layerId: String, rgba: [UInt8]) {
        guard let tex = layerTextures[layerId] ?? MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight) else { return }
        layerTextures[layerId] = tex
        let before = tex.readAllRGBA()
        tex.uploadRGBA(rgba)
        let after = tex.readAllRGBA()
        history.pushPixelPatch(layerId: layerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        emitLayerThumbnail(layerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        requestRender()
    }

    // MARK: - Brush & Eraser Stroke Pipeline

    func beginStroke(point: StrokePoint, brush: BrushConfig, colorArgb: UInt32) {
        if isTransformSessionActive || isFilterSessionActive || isLiquifySessionActive { return }
        guard let active = layers.first(where: { $0.id == activeLayerId }),
              active.type != .group,
              !active.isLocked else {
            return
        }

        let clampedBrush = brush.clamped()
        let targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures[activeLayerId] != nil
        isStrokeTargetingMask = targetingMask
        activeStrokeBrush = clampedBrush

        if targetingMask {
            let c: Float = clampedBrush.isEraser ? 0 : 1
            activeStrokeColorRgb = SIMD3<Float>(c, c, c)
        } else {
            activeStrokeColorRgb = SIMD3<Float>(
                Float((colorArgb >> 16) & 0xFF) / 255.0,
                Float((colorArgb >> 8) & 0xFF) / 255.0,
                Float(colorArgb & 0xFF) / 255.0
            )
        }

        strokeSmoother = StrokeSmoother(brush: clampedBrush)
        isStrokeInProgress = true
        isQuickShapeLocked = false
        strokeAnchorPoint = point
        resetStrokeDirtyBounds()

        strokeTexture?.clear()
        let snapped = SymmetryTransform.snapPointToGuide(point, anchorPoint: nil, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
        if let stamps = strokeSmoother?.begin(snapped), !stamps.isEmpty {
            let expanded = SymmetryTransform.mirrorStamps(stamps, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            renderStampsToStrokeTexture(expanded, brush: clampedBrush)
        }
        requestRender()
    }

    func moveStroke(points: [StrokePoint]) {
        guard isStrokeInProgress, !isQuickShapeLocked,
              let smoother = strokeSmoother, let brush = activeStrokeBrush else { return }

        var allStamps: [BrushStamp] = []
        for pt in points {
            let snapped = SymmetryTransform.snapPointToGuide(pt, anchorPoint: strokeAnchorPoint, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            allStamps.append(contentsOf: smoother.addPoint(snapped))
        }
        if !allStamps.isEmpty {
            let expanded = SymmetryTransform.mirrorStamps(allStamps, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            renderStampsToStrokeTexture(expanded, brush: brush)
        }
        requestRender()
    }

    func replaceActiveStrokeWithQuickShape(snappedPoints: [StrokePoint]) {
        guard isStrokeInProgress, !snappedPoints.isEmpty, let brush = activeStrokeBrush else { return }
        isQuickShapeLocked = true
        strokeTexture?.clear()
        resetStrokeDirtyBounds()

        var shapeBrush = brush
        shapeBrush.streamLine = 0
        shapeBrush.taperStart = 0
        shapeBrush.taperEnd = 0

        let paths = SymmetryTransform.mirrorPoints(snappedPoints, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
        var allStamps: [BrushStamp] = []
        for path in paths where !path.isEmpty {
            let smoother = StrokeSmoother(brush: shapeBrush)
            allStamps.append(contentsOf: smoother.begin(path[0]))
            for i in 1..<path.count {
                allStamps.append(contentsOf: smoother.addPoint(path[i]))
            }
            allStamps.append(contentsOf: smoother.end(nil))
        }

        if !allStamps.isEmpty {
            renderStampsToStrokeTexture(allStamps, brush: shapeBrush)
        }
        requestRender()
    }

    func endStroke(point: StrokePoint?) {
        guard isStrokeInProgress else { return }
        if !isQuickShapeLocked, let smoother = strokeSmoother, let brush = activeStrokeBrush {
            let snapped = point.map {
                SymmetryTransform.snapPointToGuide($0, anchorPoint: strokeAnchorPoint, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            }
            let tail = smoother.end(snapped)
            if !tail.isEmpty {
                let expanded = SymmetryTransform.mirrorStamps(tail, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
                renderStampsToStrokeTexture(expanded, brush: brush)
            }
        }
        bakeActiveStrokeIntoLayer()
        isStrokeInProgress = false
        isQuickShapeLocked = false
        strokeAnchorPoint = nil
        strokeSmoother = nil
        requestRender()
    }

    func cancelStroke() {
        guard isStrokeInProgress else { return }
        isStrokeInProgress = false
        isQuickShapeLocked = false
        strokeAnchorPoint = nil
        strokeSmoother = nil
        strokeTexture?.clear()
        requestRender()
    }

    // MARK: - Smudge Pipeline

    func beginSmudge(point: StrokePoint, brush: BrushConfig) {
        if isTransformSessionActive || isFilterSessionActive || isLiquifySessionActive { return }
        guard let active = layers.first(where: { $0.id == activeLayerId }),
              active.type != .group,
              !active.isLocked else {
            return
        }

        let clamped = brush.clamped()
        let targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures[activeLayerId] != nil
        guard let targetTex = targetingMask ? layerMaskTextures[activeLayerId] : layerTextures[activeLayerId] else { return }

        isSmudgeInProgress = true
        isSmudgeTargetingMask = targetingMask
        smudgeTargetLayerId = activeLayerId
        activeSmudgeBrush = clamped
        smudgeAnchorPoint = point
        resetStrokeDirtyBounds()

        sessionBackupTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
        sessionBackupTex?.uploadRGBA(targetTex.readAllRGBA())

        smudgeSmoother = StrokeSmoother(brush: clamped)
        let snapped = SymmetryTransform.snapPointToGuide(point, anchorPoint: nil, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
        let initial = smudgeSmoother?.begin(snapped) ?? []
        let mirrored = SymmetryTransform.mirrorStamps(initial, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
        smudgeLastPositions = mirrored.map { ($0.x, $0.y) }
        requestRender()
    }

    func moveSmudge(points: [StrokePoint]) {
        guard isSmudgeInProgress,
              let smoother = smudgeSmoother,
              let brush = activeSmudgeBrush else { return }
        var stamps: [BrushStamp] = []
        for pt in points {
            let snapped = SymmetryTransform.snapPointToGuide(pt, anchorPoint: smudgeAnchorPoint, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            stamps.append(contentsOf: smoother.addPoint(snapped))
        }
        if !stamps.isEmpty {
            let mirrored = SymmetryTransform.mirrorStamps(stamps, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            applySmudgeStamps(mirrored, brush: brush)
        }
        requestRender()
    }

    func endSmudge(point: StrokePoint?) {
        guard isSmudgeInProgress else { return }
        if let smoother = smudgeSmoother, let brush = activeSmudgeBrush {
            let snapped = point.map {
                SymmetryTransform.snapPointToGuide($0, anchorPoint: smudgeAnchorPoint, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
            }
            let tail = smoother.end(snapped)
            if !tail.isEmpty {
                let mirrored = SymmetryTransform.mirrorStamps(tail, config: guideConfig, canvasW: canvasWidth, canvasH: canvasHeight)
                applySmudgeStamps(mirrored, brush: brush)
            }
        }
        commitSmudgeUndo()
        isSmudgeInProgress = false
        smudgeSmoother = nil
        smudgeAnchorPoint = nil
        smudgeLastPositions.removeAll()
        sessionBackupTex = nil
        requestRender()
    }

    func cancelSmudge() {
        guard isSmudgeInProgress else { return }
        if let backup = sessionBackupTex {
            let tex = isSmudgeTargetingMask ? layerMaskTextures[smudgeTargetLayerId] : layerTextures[smudgeTargetLayerId]
            tex?.uploadRGBA(backup.readAllRGBA())
        }
        isSmudgeInProgress = false
        smudgeSmoother = nil
        smudgeAnchorPoint = nil
        smudgeLastPositions.removeAll()
        sessionBackupTex = nil
        requestRender()
    }

    // MARK: - Flood Fill / ColorDrop / Eyedropper

    func applyFloodFill(
        canvasX: Float,
        canvasY: Float,
        fillColorArgb: UInt32,
        tolerance: Float,
        referenceLayerId: String?,
        onResult: (Bool) -> Void = { _ in }
    ) {
        let ix = Int(canvasX.rounded())
        let iy = Int(canvasY.rounded())
        guard ix >= 0, ix < canvasWidth, iy >= 0, iy < canvasHeight else {
            onResult(false)
            return
        }
        guard let active = layers.first(where: { $0.id == activeLayerId }),
              active.type != .group,
              !active.isLocked else {
            onResult(false)
            return
        }

        let targetingMask = editingMaskForLayerId == activeLayerId && layerMaskTextures[activeLayerId] != nil
        guard let targetTex = targetingMask ? layerMaskTextures[activeLayerId] : layerTextures[activeLayerId] else {
            onResult(false)
            return
        }

        let refBytes: [UInt8]? = (!targetingMask && referenceLayerId != nil && referenceLayerId != activeLayerId)
            ? layerTextures[referenceLayerId!]?.readAllRGBA()
            : nil
        let targetBytes = targetTex.readAllRGBA()

        guard let result = FloodFillEngine.floodFill(
            targetRgba: targetBytes,
            referenceRgba: refBytes,
            width: canvasWidth,
            height: canvasHeight,
            startX: ix,
            startY: iy,
            fillColorArgb: fillColorArgb,
            tolerance: tolerance
        ) else {
            onResult(false)
            return
        }

        targetTex.writeSubRegion(
            x: result.x,
            y: result.y,
            regionWidth: result.width,
            regionHeight: result.height,
            rgba: result.patchedRegionRgba
        )
        let historyId = targetingMask ? "\(Self.maskUndoPrefix)\(activeLayerId)" : activeLayerId
        history.pushPixelPatch(
            layerId: historyId,
            x: result.x,
            y: result.y,
            width: result.width,
            height: result.height,
            beforeRaw: result.beforeRegionRgba,
            afterRaw: result.patchedRegionRgba
        )
        onHistoryChanged?(history.canUndo, history.canRedo)
        onCanvasModified?()
        if targetingMask { emitLayerMaskThumbnail(activeLayerId) } else { emitLayerThumbnail(activeLayerId) }
        markCompositePreviewDirty(force: true)
        requestRender()
        onResult(true)
    }

    func applyColorDropAtScreen(
        screenX: Float,
        screenY: Float,
        fillColorArgb: UInt32,
        tolerance: Float,
        referenceLayerId: String?,
        onResult: (Bool) -> Void = { _ in }
    ) {
        let (cx, cy) = transform.screenToCanvas(screenX: screenX, screenY: screenY)
        applyFloodFill(
            canvasX: cx,
            canvasY: cy,
            fillColorArgb: fillColorArgb,
            tolerance: tolerance,
            referenceLayerId: referenceLayerId,
            onResult: onResult
        )
    }

    func sampleColorAt(canvasX: Float, canvasY: Float) -> UInt32? {
        guard let comp = lastComposite ?? compositeLayersOnGpu() else { return nil }
        let ix = min(max(Int(canvasX.rounded()), 0), canvasWidth - 1)
        let iy = min(max(Int(canvasY.rounded()), 0), canvasHeight - 1)
        let px = comp.readSubRegion(x: ix, y: iy, regionWidth: 1, regionHeight: 1)
        guard px.count >= 4 else { return nil }
        let a = Int(px[3])
        if a == 0 {
            return 0xFFFFFFFF
        }
        let r = min(max((Int(px[0]) * 255 + a / 2) / a, 0), 255)
        let g = min(max((Int(px[1]) * 255 + a / 2) / a, 0), 255)
        let b = min(max((Int(px[2]) * 255 + a / 2) / a, 0), 255)
        let argb = (UInt32(0xFF) << 24) | (UInt32(r) << 16) | (UInt32(g) << 8) | UInt32(b)
        onColorSampled?(argb)
        return argb
    }

    // MARK: - Undo / Redo

    func undo() {
        guard let entry = history.popUndo() else { return }
        applyHistoryPatch(entry: entry, useAfter: false)
    }

    func redo() {
        guard let entry = history.popRedo() else { return }
        applyHistoryPatch(entry: entry, useAfter: true)
    }

    private func applyHistoryPatch(entry: UndoHistoryManager.PixelPatchEntry, useAfter: Bool) {
        let isMask = entry.layerId.hasPrefix(Self.maskUndoPrefix)
        let realLayerId = isMask ? String(entry.layerId.dropFirst(Self.maskUndoPrefix.count)) : entry.layerId
        guard let tex = isMask ? layerMaskTextures[realLayerId] : layerTextures[realLayerId] else {
            onHistoryChanged?(history.canUndo, history.canRedo)
            return
        }
        let compressed = useAfter ? entry.afterCompressed : entry.beforeCompressed
        let raw = UndoHistoryManager.decompress(compressed, expectedSize: entry.rawByteCount)
        tex.writeSubRegion(x: entry.x, y: entry.y, regionWidth: entry.width, regionHeight: entry.height, rgba: raw)
        onHistoryChanged?(history.canUndo, history.canRedo)
        onCanvasModified?()
        if isMask { emitLayerMaskThumbnail(realLayerId) } else { emitLayerThumbnail(realLayerId) }
        markCompositePreviewDirty(force: true)
        requestRender()
    }

    // MARK: - Viewport Controls

    func applyViewportGesture(panDx: Float, panDy: Float, zoomFactor: Float, rotDeltaRad: Float, pivotX: Float, pivotY: Float) {
        transform = transform.applyGesture(
            panDx: panDx, panDy: panDy,
            zoomFactor: zoomFactor, rotationDeltaRad: rotDeltaRad,
            pivotX: pivotX, pivotY: pivotY
        )
        onTransformChanged?(transform)
        requestRender()
    }

    func fitToViewport() {
        transform = transform.fitToViewport()
        onTransformChanged?(transform)
        requestRender()
    }

    func toggleFlipHorizontal() {
        transform.flipHorizontal.toggle()
        onTransformChanged?(transform)
        requestRender()
    }

    func toggleFlipVertical() {
        transform.flipVertical.toggle()
        onTransformChanged?(transform)
        requestRender()
    }

    // MARK: - Selection Mask

    func setSelectionMask(_ mask: [UInt8], width: Int, height: Int) {
        guard width > 0, height > 0, mask.count >= width * height else {
            clearSelectionMask()
            return
        }
        selectionMaskTex = createR8Texture(width: width, height: height, data: mask)
        selectionMaskWidth = width
        selectionMaskHeight = height
        hasSelectionMask = selectionMaskTex != nil
        requestRender()
    }

    func clearSelectionMask() {
        hasSelectionMask = false
        selectionMaskTex = nil
        requestRender()
    }

    func fillSelection(colorArgb: UInt32) {
        guard let active = layers.first(where: { $0.id == activeLayerId }),
              active.type != .group, !active.isLocked,
              let tex = layerTextures[activeLayerId] else {
            return
        }
        let before = tex.readAllRGBA()
        var bytes = before

        let a = Int((colorArgb >> 24) & 0xFF)
        let r = Int((colorArgb >> 16) & 0xFF)
        let g = Int((colorArgb >> 8) & 0xFF)
        let b = Int(colorArgb & 0xFF)
        let pr = (r * a + 127) / 255
        let pg = (g * a + 127) / 255
        let pb = (b * a + 127) / 255

        if hasSelectionMask, let selTex = selectionMaskTex,
           selectionMaskWidth == canvasWidth, selectionMaskHeight == canvasHeight {
            var mask = [UInt8](repeating: 0, count: canvasWidth * canvasHeight)
            mask.withUnsafeMutableBytes { ptr in
                if let base = ptr.baseAddress {
                    selTex.getBytes(base, bytesPerRow: canvasWidth, from: MTLRegionMake2D(0, 0, canvasWidth, canvasHeight), mipmapLevel: 0)
                }
            }
            for i in 0..<(canvasWidth * canvasHeight) where mask[i] > 0 {
                let m = Int(mask[i])
                let sa = (a * m + 127) / 255
                let spr = (pr * m + 127) / 255
                let spg = (pg * m + 127) / 255
                let spb = (pb * m + 127) / 255
                let inv = 255 - sa
                let off = i * 4
                bytes[off] = UInt8(min(spr + (Int(bytes[off]) * inv + 127) / 255, 255))
                bytes[off + 1] = UInt8(min(spg + (Int(bytes[off + 1]) * inv + 127) / 255, 255))
                bytes[off + 2] = UInt8(min(spb + (Int(bytes[off + 2]) * inv + 127) / 255, 255))
                bytes[off + 3] = UInt8(min(sa + (Int(bytes[off + 3]) * inv + 127) / 255, 255))
            }
        } else {
            let inv = 255 - a
            var off = 0
            while off < bytes.count {
                bytes[off] = UInt8(min(pr + (Int(bytes[off]) * inv + 127) / 255, 255))
                bytes[off + 1] = UInt8(min(pg + (Int(bytes[off + 1]) * inv + 127) / 255, 255))
                bytes[off + 2] = UInt8(min(pb + (Int(bytes[off + 2]) * inv + 127) / 255, 255))
                bytes[off + 3] = UInt8(min(a + (Int(bytes[off + 3]) * inv + 127) / 255, 255))
                off += 4
            }
        }

        tex.uploadRGBA(bytes)
        history.pushPixelPatch(layerId: activeLayerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: bytes)
        onHistoryChanged?(history.canUndo, history.canRedo)
        emitLayerThumbnail(activeLayerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        requestRender()
    }

    func readLayerRGBA(layerId: String) -> [UInt8]? {
        layerTextures[layerId]?.readAllRGBA()
    }

    func readCompositeRGBA() -> [UInt8]? {
        (lastComposite ?? compositeLayersOnGpu())?.readAllRGBA()
    }

    // MARK: - Filters Session (HSB, Blur, Sharpen, Curves)

    func beginFilterSession(layerId: String) {
        cancelActiveInteractionsInternal()
        guard let tex = layerTextures[layerId] else { return }
        sessionBackupTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
        sessionBackupTex?.uploadRGBA(tex.readAllRGBA())
        isFilterSessionActive = true
        filterTargetLayerId = layerId
        requestRender()
    }

    func updateFilterPreview(params: FilterPreviewParams) {
        guard isFilterSessionActive,
              let targetTex = layerTextures[filterTargetLayerId],
              let backupTex = sessionBackupTex else { return }
        applyFiltersToTexture(src: backupTex, dst: targetTex, params: params)
        markCompositePreviewDirty(force: false)
        requestRender()
    }

    func commitFilterSession(params: FilterPreviewParams) {
        guard isFilterSessionActive,
              let targetTex = layerTextures[filterTargetLayerId],
              let backupTex = sessionBackupTex else {
            cancelFilterSession()
            return
        }
        applyFiltersToTexture(src: backupTex, dst: targetTex, params: params)
        if !params.isIdentity {
            let before = backupTex.readAllRGBA()
            let after = targetTex.readAllRGBA()
            history.pushPixelPatch(layerId: filterTargetLayerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
            onHistoryChanged?(history.canUndo, history.canRedo)
            emitLayerThumbnail(filterTargetLayerId)
            markCompositePreviewDirty(force: true)
            onCanvasModified?()
        }
        isFilterSessionActive = false
        filterTargetLayerId = ""
        sessionBackupTex = nil
        requestRender()
    }

    func cancelFilterSession() {
        if isFilterSessionActive, let backupTex = sessionBackupTex, let targetTex = layerTextures[filterTargetLayerId] {
            targetTex.uploadRGBA(backupTex.readAllRGBA())
        }
        isFilterSessionActive = false
        filterTargetLayerId = ""
        sessionBackupTex = nil
        requestRender()
    }

    // MARK: - Liquify Session

    func beginLiquifySession(layerId: String) {
        cancelActiveInteractionsInternal()
        guard let tex = layerTextures[layerId] else { return }
        sessionBackupTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
        sessionBackupTex?.uploadRGBA(tex.readAllRGBA())
        isLiquifySessionActive = true
        liquifyTargetLayerId = layerId
        requestRender()
    }

    func applyLiquifyStep(centerX: Float, centerY: Float, dx: Float, dy: Float, radius: Float, strength: Float, mode: LiquifyMode) {
        guard isLiquifySessionActive,
              let targetTex = layerTextures[liquifyTargetLayerId],
              let tempTex = bakeTempTexture,
              let pipeline = liquifyPipeline else { return }

        guard let cmd = commandQueue.makeCommandBuffer() else { return }
        let desc = MTLRenderPassDescriptor()
        desc.colorAttachments[0].texture = tempTex.texture
        desc.colorAttachments[0].loadAction = .dontCare
        desc.colorAttachments[0].storeAction = .store

        if let enc = cmd.makeRenderCommandEncoder(descriptor: desc) {
            enc.setRenderPipelineState(pipeline)
            var uniforms = LiquifyUniforms(
                canvasSize: SIMD2<Float>(Float(canvasWidth), Float(canvasHeight)),
                center: SIMD2<Float>(centerX, centerY),
                delta: SIMD2<Float>(dx, dy),
                radius: radius,
                strength: strength,
                mode: mode.shaderId,
                hasSelectionMask: hasSelectionMask ? 1 : 0
            )
            enc.setFragmentBytes(&uniforms, length: MemoryLayout<LiquifyUniforms>.stride, index: 0)
            enc.setFragmentTexture(targetTex.texture, index: 0)
            enc.setFragmentTexture(activeSelectionTex(), index: 1)
            enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            enc.endEncoding()
        }
        cmd.commit()
        cmd.waitUntilCompleted()

        targetTex.uploadRGBA(tempTex.readAllRGBA())
        markCompositePreviewDirty(force: false)
        requestRender()
    }

    func commitLiquifySession() {
        guard isLiquifySessionActive,
              let targetTex = layerTextures[liquifyTargetLayerId],
              let backupTex = sessionBackupTex else {
            cancelLiquifySession()
            return
        }
        let before = backupTex.readAllRGBA()
        let after = targetTex.readAllRGBA()
        history.pushPixelPatch(layerId: liquifyTargetLayerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        emitLayerThumbnail(liquifyTargetLayerId)
        markCompositePreviewDirty(force: true)
        onCanvasModified?()
        isLiquifySessionActive = false
        liquifyTargetLayerId = ""
        sessionBackupTex = nil
        requestRender()
    }

    func cancelLiquifySession() {
        if isLiquifySessionActive, let backupTex = sessionBackupTex, let targetTex = layerTextures[liquifyTargetLayerId] {
            targetTex.uploadRGBA(backupTex.readAllRGBA())
        }
        isLiquifySessionActive = false
        liquifyTargetLayerId = ""
        sessionBackupTex = nil
        requestRender()
    }

    // MARK: - Free Transform Session

    func beginTransformSession(layerId: String, state: LayerTransformState, useSelection: Bool) {
        cancelActiveInteractionsInternal()
        guard let targetTex = layerTextures[layerId] else { return }
        sessionBackupTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
        sessionBackupTex?.uploadRGBA(targetTex.readAllRGBA())

        transformBgTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)
        transformCutoutTex = MetalLayerTexture(device: device, width: canvasWidth, height: canvasHeight)

        if useSelection && hasSelectionMask,
           let bgTex = transformBgTex, let cutTex = transformCutoutTex,
           let extractPipe = maskExtractPipeline {
            runMaskExtractPass(src: targetTex.texture, mask: activeSelectionTex(), dst: cutTex.texture, invert: false, pipeline: extractPipe)
            runMaskExtractPass(src: targetTex.texture, mask: activeSelectionTex(), dst: bgTex.texture, invert: true, pipeline: extractPipe)
        } else {
            transformBgTex?.clear()
            transformCutoutTex?.uploadRGBA(targetTex.readAllRGBA())
        }

        isTransformSessionActive = true
        transformTargetLayerId = layerId
        transformUsedSelection = useSelection && hasSelectionMask
        updateTransformPreview(state)
    }

    func updateTransformPreview(_ state: LayerTransformState) {
        guard isTransformSessionActive,
              let targetTex = layerTextures[transformTargetLayerId],
              let bgTex = transformBgTex,
              let cutTex = transformCutoutTex,
              let quadPipe = transformQuadPipeline,
              let gridBuf = transformGridBuffer else { return }

        guard let cmd = commandQueue.makeCommandBuffer() else { return }
        targetTex.uploadRGBA(bgTex.readAllRGBA())

        let desc = MTLRenderPassDescriptor()
        desc.colorAttachments[0].texture = targetTex.texture
        desc.colorAttachments[0].loadAction = .load
        desc.colorAttachments[0].storeAction = .store

        let corners = state.computeQuadCorners()
        let uMin = state.srcLeft / Float(max(canvasWidth, 1))
        let vMin = state.srcTop / Float(max(canvasHeight, 1))
        let uMax = state.srcRight / Float(max(canvasWidth, 1))
        let vMax = state.srcBottom / Float(max(canvasHeight, 1))

        if let enc = cmd.makeRenderCommandEncoder(descriptor: desc) {
            enc.setRenderPipelineState(quadPipe)
            var uniforms = TransformQuadUniforms(
                canvasSize: SIMD2<Float>(Float(canvasWidth), Float(canvasHeight)),
                cornerTL: SIMD2<Float>(corners[0], corners[1]),
                cornerTR: SIMD2<Float>(corners[2], corners[3]),
                cornerBR: SIMD2<Float>(corners[4], corners[5]),
                cornerBL: SIMD2<Float>(corners[6], corners[7]),
                srcUvRect: SIMD4<Float>(uMin, vMin, uMax, vMax)
            )
            enc.setVertexBuffer(gridBuf, offset: 0, index: 0)
            enc.setVertexBytes(&uniforms, length: MemoryLayout<TransformQuadUniforms>.stride, index: 1)
            enc.setFragmentTexture(cutTex.texture, index: 0)
            enc.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: transformGridVertexCount)
            enc.endEncoding()
        }
        cmd.commit()
        cmd.waitUntilCompleted()
        markCompositePreviewDirty(force: false)
        requestRender()
    }

    func commitTransformSession(_ state: LayerTransformState) {
        guard isTransformSessionActive else { return }
        updateTransformPreview(state)
        if let targetTex = layerTextures[transformTargetLayerId],
           let backupTex = sessionBackupTex {
            let before = backupTex.readAllRGBA()
            let after = targetTex.readAllRGBA()
            history.pushPixelPatch(layerId: transformTargetLayerId, x: 0, y: 0, width: canvasWidth, height: canvasHeight, beforeRaw: before, afterRaw: after)
            onHistoryChanged?(history.canUndo, history.canRedo)
            emitLayerThumbnail(transformTargetLayerId)
            markCompositePreviewDirty(force: true)
            onCanvasModified?()
        }
        isTransformSessionActive = false
        transformTargetLayerId = ""
        transformUsedSelection = false
        sessionBackupTex = nil
        transformBgTex = nil
        transformCutoutTex = nil
        requestRender()
    }

    func cancelTransformSession() {
        if isTransformSessionActive, let backupTex = sessionBackupTex, let targetTex = layerTextures[transformTargetLayerId] {
            targetTex.uploadRGBA(backupTex.readAllRGBA())
        }
        isTransformSessionActive = false
        transformTargetLayerId = ""
        transformUsedSelection = false
        sessionBackupTex = nil
        transformBgTex = nil
        transformCutoutTex = nil
        requestRender()
    }

    // MARK: - Snapshot Capture

    func captureSnapshots(
        includeLayers: Bool,
        includeBackground: Bool,
        onDone: (UIImage?, [String: UIImage], [String: UIImage]) -> Void
    ) {
        let compImg = compositeLayersOnGpu(includeBackground: includeBackground)?.toUIImage()
        var layerImgs: [String: UIImage] = [:]
        var maskImgs: [String: UIImage] = [:]
        if includeLayers {
            for (id, tex) in layerTextures {
                if let img = tex.toUIImage() {
                    layerImgs[id] = img
                }
            }
            for (id, mTex) in layerMaskTextures {
                if let img = mTex.toUIImage() {
                    maskImgs[id] = img
                }
            }
        }
        onDone(compImg, layerImgs, maskImgs)
    }

    // MARK: - Internal Rendering Helpers

    private func renderStampsToStrokeTexture(_ stamps: [BrushStamp], brush: BrushConfig) {
        guard !stamps.isEmpty,
              let strokeTex = strokeTexture,
              let pipeline = brushPipeline,
              let cmd = commandQueue.makeCommandBuffer() else { return }

        var instances: [StampInstanceData] = []
        instances.reserveCapacity(stamps.count)
        for st in stamps {
            let pad = st.radiusPx + 3
            strokeDirtyMinX = min(strokeDirtyMinX, st.x - pad)
            strokeDirtyMinY = min(strokeDirtyMinY, st.y - pad)
            strokeDirtyMaxX = max(strokeDirtyMaxX, st.x + pad)
            strokeDirtyMaxY = max(strokeDirtyMaxY, st.y + pad)
            instances.append(StampInstanceData(
                geom: SIMD4<Float>(st.x, st.y, st.radiusPx, st.angleRad),
                attr: SIMD4<Float>(st.alpha, st.aspectRatio, st.seed, 0),
                smudgeDelta: .zero
            ))
        }

        let pass = MTLRenderPassDescriptor()
        pass.colorAttachments[0].texture = strokeTex.texture
        pass.colorAttachments[0].loadAction = .load
        pass.colorAttachments[0].storeAction = .store

        if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
            enc.setRenderPipelineState(pipeline)
            var uniforms = BrushStampUniforms(
                colorAndTip: SIMD4<Float>(activeStrokeColorRgb.x, activeStrokeColorRgb.y, activeStrokeColorRgb.z, Float(brush.tipType.shaderTipId)),
                canvasSize: SIMD2<Float>(Float(canvasWidth), Float(canvasHeight)),
                hardness: brush.hardness,
                grainStrength: brush.grainStrength,
                grainScale: brush.grainScale
            )
            let byteLen = instances.count * MemoryLayout<StampInstanceData>.stride
            instances.withUnsafeBytes { ptr in
                if let base = ptr.baseAddress, let buf = device.makeBuffer(bytes: base, length: byteLen, options: .storageModeShared) {
                    enc.setVertexBuffer(buf, offset: 0, index: 0)
                    enc.setVertexBytes(&uniforms, length: MemoryLayout<BrushStampUniforms>.stride, index: 1)
                    enc.setFragmentBytes(&uniforms, length: MemoryLayout<BrushStampUniforms>.stride, index: 1)
                    enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4, instanceCount: instances.count)
                }
            }
            enc.endEncoding()
        }
        cmd.commit()
    }

    private func bakeActiveStrokeIntoLayer() {
        guard let brush = activeStrokeBrush,
              let strokeTex = strokeTexture,
              let bakeTex = bakeTempTexture,
              let bakePipe = strokeBakePipeline,
              let targetTex = isStrokeTargetingMask ? layerMaskTextures[activeLayerId] : layerTextures[activeLayerId],
              strokeDirtyMaxX >= strokeDirtyMinX,
              strokeDirtyMaxY >= strokeDirtyMinY else {
            strokeTexture?.clear()
            return
        }

        let rx = min(max(Int(floor(strokeDirtyMinX)), 0), canvasWidth - 1)
        let ry = min(max(Int(floor(strokeDirtyMinY)), 0), canvasHeight - 1)
        let rMaxX = min(max(Int(ceil(strokeDirtyMaxX)), rx), canvasWidth - 1)
        let rMaxY = min(max(Int(ceil(strokeDirtyMaxY)), ry), canvasHeight - 1)
        let rw = rMaxX - rx + 1
        let rh = rMaxY - ry + 1

        let before = targetTex.readSubRegion(x: rx, y: ry, regionWidth: rw, regionHeight: rh)
        let activeLayer = layers.first { $0.id == activeLayerId }
        let useAlphaLock = !isStrokeTargetingMask && (activeLayer?.alphaLock == true)

        if let cmd = commandQueue.makeCommandBuffer() {
            let pass = MTLRenderPassDescriptor()
            pass.colorAttachments[0].texture = bakeTex.texture
            pass.colorAttachments[0].loadAction = .dontCare
            pass.colorAttachments[0].storeAction = .store
            if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
                enc.setRenderPipelineState(bakePipe)
                var uniforms = StrokeBakeUniforms(
                    strokeOpacity: brush.opacity,
                    isEraser: brush.isEraser ? 1 : 0,
                    alphaLock: useAlphaLock ? 1 : 0,
                    hasSelectionMask: hasSelectionMask ? 1 : 0
                )
                enc.setFragmentBytes(&uniforms, length: MemoryLayout<StrokeBakeUniforms>.stride, index: 0)
                enc.setFragmentTexture(targetTex.texture, index: 0)
                enc.setFragmentTexture(strokeTex.texture, index: 1)
                enc.setFragmentTexture(activeSelectionTex(), index: 2)
                enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
                enc.endEncoding()
            }
            cmd.commit()
            cmd.waitUntilCompleted()
        }

        let after = bakeTex.readSubRegion(x: rx, y: ry, regionWidth: rw, regionHeight: rh)
        targetTex.writeSubRegion(x: rx, y: ry, regionWidth: rw, regionHeight: rh, rgba: after)
        strokeTex.clear()

        let historyId = isStrokeTargetingMask ? "\(Self.maskUndoPrefix)\(activeLayerId)" : activeLayerId
        history.pushPixelPatch(layerId: historyId, x: rx, y: ry, width: rw, height: rh, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        onCanvasModified?()
        if isStrokeTargetingMask { emitLayerMaskThumbnail(activeLayerId) } else { emitLayerThumbnail(activeLayerId) }
        markCompositePreviewDirty(force: true)
    }

    private func applySmudgeStamps(_ stamps: [BrushStamp], brush: BrushConfig) {
        guard !stamps.isEmpty,
              let targetTex = isSmudgeTargetingMask ? layerMaskTextures[smudgeTargetLayerId] : layerTextures[smudgeTargetLayerId],
              let tempTex = bakeTempTexture,
              let pipeline = smudgePipeline else { return }

        if smudgeLastPositions.count != stamps.count && !smudgeLastPositions.isEmpty {
            let base = smudgeLastPositions[0]
            smudgeLastPositions = Array(repeating: base, count: stamps.count)
        }

        let activeLayer = layers.first { $0.id == smudgeTargetLayerId }
        let useAlphaLock = !isSmudgeTargetingMask && (activeLayer?.alphaLock == true)

        // Sequential ping-pong per stamp batch
        for (i, st) in stamps.enumerated() {
            let prev = smudgeLastPositions.indices.contains(i) ? smudgeLastPositions[i] : (st.x, st.y)
            let dx = (st.x - prev.0) * brush.smudgePull
            let dy = (st.y - prev.1) * brush.smudgePull
            if smudgeLastPositions.indices.contains(i) {
                smudgeLastPositions[i] = (st.x, st.y)
            } else {
                smudgeLastPositions.append((st.x, st.y))
            }

            let pad = st.radiusPx + hypot(dx, dy) + 3
            strokeDirtyMinX = min(strokeDirtyMinX, st.x - pad)
            strokeDirtyMinY = min(strokeDirtyMinY, st.y - pad)
            strokeDirtyMaxX = max(strokeDirtyMaxX, st.x + pad)
            strokeDirtyMaxY = max(strokeDirtyMaxY, st.y + pad)

            tempTex.uploadRGBA(targetTex.readAllRGBA())
            guard let cmd = commandQueue.makeCommandBuffer() else { continue }
            let pass = MTLRenderPassDescriptor()
            pass.colorAttachments[0].texture = targetTex.texture
            pass.colorAttachments[0].loadAction = .load
            pass.colorAttachments[0].storeAction = .store
            if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
                enc.setRenderPipelineState(pipeline)
                var inst = StampInstanceData(
                    geom: SIMD4<Float>(st.x, st.y, st.radiusPx, st.angleRad),
                    attr: SIMD4<Float>(st.alpha, st.aspectRatio, st.seed, 0),
                    smudgeDelta: SIMD2<Float>(dx, dy)
                )
                var uniforms = SmudgeStampUniforms(
                    canvasSize: SIMD2<Float>(Float(canvasWidth), Float(canvasHeight)),
                    hardness: brush.hardness,
                    grainStrength: brush.grainStrength,
                    grainScale: brush.grainScale,
                    smudgeStrength: brush.smudgeStrength,
                    tipType: brush.tipType.shaderTipId,
                    alphaLock: useAlphaLock ? 1 : 0,
                    hasSelectionMask: hasSelectionMask ? 1 : 0
                )
                enc.setVertexBytes(&inst, length: MemoryLayout<StampInstanceData>.stride, index: 0)
                enc.setVertexBytes(&uniforms, length: MemoryLayout<SmudgeStampUniforms>.stride, index: 1)
                enc.setFragmentBytes(&uniforms, length: MemoryLayout<SmudgeStampUniforms>.stride, index: 1)
                enc.setFragmentTexture(tempTex.texture, index: 0)
                enc.setFragmentTexture(activeSelectionTex(), index: 1)
                enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4, instanceCount: 1)
                enc.endEncoding()
            }
            cmd.commit()
            cmd.waitUntilCompleted()
        }
    }

    private func commitSmudgeUndo() {
        guard let backup = sessionBackupTex,
              let targetTex = isSmudgeTargetingMask ? layerMaskTextures[smudgeTargetLayerId] : layerTextures[smudgeTargetLayerId],
              strokeDirtyMaxX >= strokeDirtyMinX,
              strokeDirtyMaxY >= strokeDirtyMinY else { return }

        let rx = min(max(Int(floor(strokeDirtyMinX)), 0), canvasWidth - 1)
        let ry = min(max(Int(floor(strokeDirtyMinY)), 0), canvasHeight - 1)
        let rMaxX = min(max(Int(ceil(strokeDirtyMaxX)), rx), canvasWidth - 1)
        let rMaxY = min(max(Int(ceil(strokeDirtyMaxY)), ry), canvasHeight - 1)
        let rw = rMaxX - rx + 1
        let rh = rMaxY - ry + 1

        let before = backup.readSubRegion(x: rx, y: ry, regionWidth: rw, regionHeight: rh)
        let after = targetTex.readSubRegion(x: rx, y: ry, regionWidth: rw, regionHeight: rh)
        let historyId = isSmudgeTargetingMask ? "\(Self.maskUndoPrefix)\(smudgeTargetLayerId)" : smudgeTargetLayerId
        history.pushPixelPatch(layerId: historyId, x: rx, y: ry, width: rw, height: rh, beforeRaw: before, afterRaw: after)
        onHistoryChanged?(history.canUndo, history.canRedo)
        onCanvasModified?()
        if isSmudgeTargetingMask { emitLayerMaskThumbnail(smudgeTargetLayerId) } else { emitLayerThumbnail(smudgeTargetLayerId) }
        markCompositePreviewDirty(force: true)
    }

    private func applyFiltersToTexture(src: MetalLayerTexture, dst: MetalLayerTexture, params: FilterPreviewParams) {
        if params.isIdentity {
            dst.uploadRGBA(src.readAllRGBA())
            return
        }
        guard let tempA = bakeTempTexture else { return }
        var currentSrc = src

        let needsHsbOrCurve = abs(params.hueDegrees) >= 0.01 || abs(params.saturation) >= 0.01 || abs(params.brightness) >= 0.01 || params.toneCurve != .linear
        if needsHsbOrCurve, let pipe = filterHsbCurvesPipeline {
            let lutData = params.buildToneCurveLut256()
            curveLutTex = createR8Texture(width: 256, height: 1, data: lutData)
            if let cmd = commandQueue.makeCommandBuffer() {
                let pass = MTLRenderPassDescriptor()
                pass.colorAttachments[0].texture = tempA.texture
                pass.colorAttachments[0].loadAction = .dontCare
                pass.colorAttachments[0].storeAction = .store
                if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
                    enc.setRenderPipelineState(pipe)
                    var u = FilterHsbCurvesUniforms(
                        hueShift: params.hueDegrees,
                        saturation: params.saturation,
                        brightness: params.brightness,
                        hasCurve: params.toneCurve == .linear ? 0 : 1,
                        hasSelectionMask: hasSelectionMask ? 1 : 0
                    )
                    enc.setFragmentBytes(&u, length: MemoryLayout<FilterHsbCurvesUniforms>.stride, index: 0)
                    enc.setFragmentTexture(currentSrc.texture, index: 0)
                    enc.setFragmentTexture(curveLutTex ?? activeSelectionTex(), index: 1)
                    enc.setFragmentTexture(activeSelectionTex(), index: 2)
                    enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
                    enc.endEncoding()
                }
                cmd.commit()
                cmd.waitUntilCompleted()
                dst.uploadRGBA(tempA.readAllRGBA())
                currentSrc = dst
            }
        } else {
            dst.uploadRGBA(src.readAllRGBA())
            currentSrc = dst
        }

        if params.blurRadiusPx > 0.05, let blurPipe = filterBlurPipeline {
            let texel = SIMD2<Float>(1.0 / Float(max(canvasWidth, 1)), 1.0 / Float(max(canvasHeight, 1)))
            runBlurPass(src: currentSrc.texture, dst: tempA.texture, dir: SIMD2<Float>(1, 0), texel: texel, radius: params.blurRadiusPx, pipeline: blurPipe)
            runBlurPass(src: tempA.texture, dst: dst.texture, dir: SIMD2<Float>(0, 1), texel: texel, radius: params.blurRadiusPx, pipeline: blurPipe)
            currentSrc = dst
        }

        if params.sharpenStrength > 0.001, let sharpPipe = filterSharpenPipeline {
            tempA.uploadRGBA(currentSrc.readAllRGBA())
            if let cmd = commandQueue.makeCommandBuffer() {
                let pass = MTLRenderPassDescriptor()
                pass.colorAttachments[0].texture = dst.texture
                pass.colorAttachments[0].loadAction = .dontCare
                pass.colorAttachments[0].storeAction = .store
                if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
                    enc.setRenderPipelineState(sharpPipe)
                    var u = FilterSharpenUniforms(
                        texelSize: SIMD2<Float>(1.0 / Float(max(canvasWidth, 1)), 1.0 / Float(max(canvasHeight, 1))),
                        strength: params.sharpenStrength,
                        hasSelectionMask: hasSelectionMask ? 1 : 0
                    )
                    enc.setFragmentBytes(&u, length: MemoryLayout<FilterSharpenUniforms>.stride, index: 0)
                    enc.setFragmentTexture(tempA.texture, index: 0)
                    enc.setFragmentTexture(activeSelectionTex(), index: 1)
                    enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
                    enc.endEncoding()
                }
                cmd.commit()
                cmd.waitUntilCompleted()
            }
        }
    }

    private func runBlurPass(src: MTLTexture, dst: MTLTexture, dir: SIMD2<Float>, texel: SIMD2<Float>, radius: Float, pipeline: MTLRenderPipelineState) {
        guard let cmd = commandQueue.makeCommandBuffer() else { return }
        let pass = MTLRenderPassDescriptor()
        pass.colorAttachments[0].texture = dst
        pass.colorAttachments[0].loadAction = .dontCare
        pass.colorAttachments[0].storeAction = .store
        if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
            enc.setRenderPipelineState(pipeline)
            var u = FilterBlurUniforms(texelSize: texel, direction: dir, radius: radius, hasSelectionMask: hasSelectionMask ? 1 : 0)
            enc.setFragmentBytes(&u, length: MemoryLayout<FilterBlurUniforms>.stride, index: 0)
            enc.setFragmentTexture(src, index: 0)
            enc.setFragmentTexture(activeSelectionTex(), index: 1)
            enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            enc.endEncoding()
        }
        cmd.commit()
        cmd.waitUntilCompleted()
    }

    private func runMaskExtractPass(src: MTLTexture, mask: MTLTexture, dst: MTLTexture, invert: Bool, pipeline: MTLRenderPipelineState) {
        guard let cmd = commandQueue.makeCommandBuffer() else { return }
        let pass = MTLRenderPassDescriptor()
        pass.colorAttachments[0].texture = dst
        pass.colorAttachments[0].loadAction = .dontCare
        pass.colorAttachments[0].storeAction = .store
        if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
            enc.setRenderPipelineState(pipeline)
            var u = MaskExtractUniforms(invertMask: invert ? 1 : 0)
            enc.setFragmentBytes(&u, length: MemoryLayout<MaskExtractUniforms>.stride, index: 0)
            enc.setFragmentTexture(src, index: 0)
            enc.setFragmentTexture(mask, index: 1)
            enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            enc.endEncoding()
        }
        cmd.commit()
        cmd.waitUntilCompleted()
    }

    private func compositeLayersOnGpu(includeBackground: Bool = true) -> MetalLayerTexture? {
        guard let compA = compositeA, let compB = compositeB, !layers.isEmpty else {
            return nil
        }

        if includeBackground && backgroundVisible {
            let a = UInt8((UInt32(bitPattern: backgroundColorArgb) >> 24) & 0xFF)
            let r = UInt8((UInt32(bitPattern: backgroundColorArgb) >> 16) & 0xFF)
            let g = UInt8((UInt32(bitPattern: backgroundColorArgb) >> 8) & 0xFF)
            let b = UInt8(UInt32(bitPattern: backgroundColorArgb) & 0xFF)
            compA.fill(r: r, g: g, b: b, a: a)
        } else {
            compA.clear()
        }

        let groupMap = buildGroupMap()
        var readTex = compA
        var writeTex = compB
        var lastClipBaseLayer: LayerModel? = nil
        var lastClipBaseEffectiveOpacity: Float = 1

        for layer in layers {
            if layer.type == .group { continue }
            guard let layerTex = layerTextures[layer.id] else { continue }
            let visible = isEffectivelyVisible(layer, groupMap: groupMap)
            let effOpacity = min(max(layer.opacity * resolveGroupOpacity(layer, groupMap: groupMap), 0), 1)
            if !layer.clippingMask {
                lastClipBaseLayer = layer
                lastClipBaseEffectiveOpacity = effOpacity
            }
            if !visible || effOpacity <= 0.001 { continue }

            let layerMaskTex = layerMaskTextures[layer.id]
            let isActiveTarget = layer.id == activeLayerId && isStrokeInProgress && activeStrokeBrush != nil
            let clipBase = layer.clippingMask ? lastClipBaseLayer : nil
            let clipBaseTex = clipBase.flatMap { layerTextures[$0.id] }
            let clipBaseMaskTex = clipBase.flatMap { layerMaskTextures[$0.id] }

            let uniforms = LayerCompositeUniforms(
                layerOpacity: effOpacity,
                blendMode: layer.blendMode.shaderId,
                hasActiveStroke: isActiveTarget ? 1 : 0,
                strokeOnMask: (isActiveTarget && isStrokeTargetingMask) ? 1 : 0,
                strokeOpacity: activeStrokeBrush?.opacity ?? 1,
                strokeIsEraser: (activeStrokeBrush?.isEraser == true) ? 1 : 0,
                alphaLock: layer.alphaLock ? 1 : 0,
                hasLayerMask: layerMaskTex != nil ? 1 : 0,
                hasClippingMask: (layer.clippingMask && clipBaseTex != nil) ? 1 : 0,
                clipBaseAlphaScale: clipBase != nil ? lastClipBaseEffectiveOpacity : 1,
                hasClipBaseMask: clipBaseMaskTex != nil ? 1 : 0,
                hasSelectionMask: hasSelectionMask ? 1 : 0
            )

            runLayerCompositePass(
                dst: writeTex,
                backdrop: readTex.texture,
                layer: layerTex.texture,
                activeStroke: (strokeTexture ?? layerTex).texture,
                layerMask: (layerMaskTex ?? layerTex).texture,
                clipBase: (clipBaseTex ?? layerTex).texture,
                clipBaseMask: (clipBaseMaskTex ?? layerTex).texture,
                uniforms: uniforms
            )
            swap(&readTex, &writeTex)
        }
        return readTex
    }

    private func runLayerCompositePass(
        dst: MetalLayerTexture,
        backdrop: MTLTexture,
        layer: MTLTexture,
        activeStroke: MTLTexture,
        layerMask: MTLTexture,
        clipBase: MTLTexture,
        clipBaseMask: MTLTexture,
        uniforms: LayerCompositeUniforms
    ) {
        guard let pipeline = layerCompositePipeline,
              let cmd = commandQueue.makeCommandBuffer() else { return }
        let pass = MTLRenderPassDescriptor()
        pass.colorAttachments[0].texture = dst.texture
        pass.colorAttachments[0].loadAction = .dontCare
        pass.colorAttachments[0].storeAction = .store
        if let enc = cmd.makeRenderCommandEncoder(descriptor: pass) {
            enc.setRenderPipelineState(pipeline)
            var u = uniforms
            enc.setFragmentBytes(&u, length: MemoryLayout<LayerCompositeUniforms>.stride, index: 0)
            enc.setFragmentTexture(backdrop, index: 0)
            enc.setFragmentTexture(layer, index: 1)
            enc.setFragmentTexture(activeStroke, index: 2)
            enc.setFragmentTexture(layerMask, index: 3)
            enc.setFragmentTexture(clipBase, index: 4)
            enc.setFragmentTexture(clipBaseMask, index: 5)
            enc.setFragmentTexture(activeSelectionTex(), index: 6)
            enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            enc.endEncoding()
        }
        cmd.commit()
        cmd.waitUntilCompleted()
    }

    // MARK: - Utilities

    private func cancelActiveInteractionsInternal() {
        cancelStroke()
        cancelSmudge()
        cancelFilterSession()
        cancelLiquifySession()
        cancelTransformSession()
    }

    private func releaseAllBuffers() {
        layerTextures.removeAll()
        layerMaskTextures.removeAll()
        strokeTexture = nil
        bakeTempTexture = nil
        compositeA = nil
        compositeB = nil
        lastComposite = nil
        sessionBackupTex = nil
        transformBgTex = nil
        transformCutoutTex = nil
    }

    private func resetStrokeDirtyBounds() {
        strokeDirtyMinX = .infinity
        strokeDirtyMinY = .infinity
        strokeDirtyMaxX = -.infinity
        strokeDirtyMaxY = -.infinity
    }

    private func buildGroupMap() -> [String: LayerModel] {
        var map: [String: LayerModel] = [:]
        for l in layers where l.type == .group {
            map[l.id] = l
        }
        return map
    }

    private func isEffectivelyVisible(_ layer: LayerModel, groupMap: [String: LayerModel]) -> Bool {
        if !layer.isVisible { return false }
        var curGroupId = layer.parentGroupId
        var depth = 0
        while let gid = curGroupId, depth < 8 {
            guard let g = groupMap[gid] else { break }
            if !g.isVisible { return false }
            curGroupId = g.parentGroupId
            depth += 1
        }
        return true
    }

    private func resolveGroupOpacity(_ layer: LayerModel, groupMap: [String: LayerModel]) -> Float {
        var mult: Float = 1
        var curGroupId = layer.parentGroupId
        var depth = 0
        while let gid = curGroupId, depth < 8 {
            guard let g = groupMap[gid] else { break }
            mult *= g.opacity
            curGroupId = g.parentGroupId
            depth += 1
        }
        return mult
    }

    private func activeSelectionTex() -> MTLTexture {
        if hasSelectionMask, let sel = selectionMaskTex {
            return sel
        }
        if let fb = fallbackWhiteMaskTex {
            return fb
        }
        let created = createR8Texture(width: 1, height: 1, data: [0xFF])!
        fallbackWhiteMaskTex = created
        return created
    }

    private func createR8Texture(width: Int, height: Int, data: [UInt8]) -> MTLTexture? {
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .r8Unorm, width: width, height: height, mipmapped: false)
        desc.usage = [.shaderRead]
        desc.storageMode = .shared
        guard let tex = device.makeTexture(descriptor: desc) else { return nil }
        data.withUnsafeBytes { ptr in
            if let base = ptr.baseAddress {
                tex.replace(region: MTLRegionMake2D(0, 0, width, height), mipmapLevel: 0, withBytes: base, bytesPerRow: width)
            }
        }
        return tex
    }

    private func emitLayerThumbnail(_ layerId: String) {
        guard let cb = onLayerThumbnailUpdated, let tex = layerTextures[layerId] else { return }
        if let thumb = downsampleImage(from: tex, maxEdge: Self.maxLayerThumbEdge) {
            cb(layerId, thumb)
        }
    }

    private func emitLayerMaskThumbnail(_ layerId: String) {
        guard let cb = onLayerMaskThumbnailUpdated, let tex = layerMaskTextures[layerId] else { return }
        cb(layerId, downsampleImage(from: tex, maxEdge: Self.maxLayerThumbEdge))
    }

    private func markCompositePreviewDirty(force: Bool) {
        compositePreviewDirty = true
        if force { compositePreviewForce = true }
    }

    private func downsampleImage(from tex: MetalLayerTexture, maxEdge: Int) -> UIImage? {
        guard let cg = tex.toCGImage() else { return nil }
        let srcW = CGFloat(cg.width)
        let srcH = CGFloat(cg.height)
        let scale = min(1.0, CGFloat(maxEdge) / max(srcW, srcH))
        let dstW = max(Int((srcW * scale).rounded()), 1)
        let dstH = max(Int((srcH * scale).rounded()), 1)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: dstW, height: dstH), format: format).image { _ in
            UIImage(cgImage: cg).draw(in: CGRect(x: 0, y: 0, width: dstW, height: dstH))
        }
    }

    private func buildTransformGridData(subdivisions: Int) -> [SIMD2<Float>] {
        var out: [SIMD2<Float>] = []
        out.reserveCapacity(subdivisions * subdivisions * 6)
        for row in 0..<subdivisions {
            let v0 = Float(row) / Float(subdivisions)
            let v1 = Float(row + 1) / Float(subdivisions)
            for col in 0..<subdivisions {
                let u0 = Float(col) / Float(subdivisions)
                let u1 = Float(col + 1) / Float(subdivisions)
                out.append(SIMD2<Float>(u0, v0))
                out.append(SIMD2<Float>(u1, v0))
                out.append(SIMD2<Float>(u0, v1))
                out.append(SIMD2<Float>(u1, v0))
                out.append(SIMD2<Float>(u1, v1))
                out.append(SIMD2<Float>(u0, v1))
            }
        }
        return out
    }
}
