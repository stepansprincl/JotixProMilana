import Foundation
import SwiftUI
import UIKit

enum StudioPopover: Equatable {
    case none
    case brushes
    case layers
    case color
    case guides
}

struct ColorDropState: Equatable {
    var isDragging: Bool = false
    var screenX: Float = 0
    var screenY: Float = 0
    var targetScreenX: Float = 0
    var targetScreenY: Float = 0
    var isAdjustingTolerance: Bool = false
    var tolerance: Float = 0.15
}

@MainActor
final class StudioViewModel: ObservableObject {
    private let projectRepo = ProjectRepository()
    private let settingsRepo = SettingsRepository()
    private let brushRepo = BrushRepository()
    private let timelapseRecorder = TimelapseRecorder()

    let renderer = JottixMetalRenderer()

    @Published var projects: [ProjectSummary] = []
    @Published var isLoadingProjects: Bool = true
    @Published var activeProject: ProjectMetadata? = nil
    @Published var settings: StudioSettings
    @Published var activeTool: ActiveTool = .brush
    @Published var brushes: [BrushConfig]
    @Published var activeBrushId: String = DefaultBrushes.studioInk.id
    @Published var activeEraserId: String = DefaultBrushes.hardEraser.id
    @Published var activeSmudgeId: String = DefaultBrushes.softBlender.id
    @Published var selectedColorArgb: UInt32 = 0xFF1A1C20
    @Published var previousColorArgb: UInt32 = 0xFF1A1C20
    @Published var transform: CanvasTransform = CanvasTransform()
    @Published var canUndo: Bool = false
    @Published var canRedo: Bool = false
    @Published var activePopover: StudioPopover = .none
    @Published var guideConfig: DrawingGuideConfig
    @Published var isEditingGuides: Bool = false
    @Published var collapsedGroupIds: Set<String> = []
    @Published var editingMaskLayerId: String? = nil
    @Published var layerThumbnails: [String: UIImage] = [:]
    @Published var maskThumbnails: [String: UIImage] = [:]
    @Published var canvasPreviewImage: UIImage? = nil
    @Published var referenceImage: UIImage? = nil
    @Published var isZenMode: Bool = false
    @Published var quickMenuPosition: CGPoint? = nil
    @Published var hoverCursor: HoverCursorState = HoverCursorState()
    @Published var eyedropperLoupe: EyedropperLoupeState = EyedropperLoupeState()
    @Published var colorDropState: ColorDropState = ColorDropState()

    // Pro tools state
    @Published var selectionState: SelectionState = .empty
    @Published var liveSelectionDragPoints: [SelectionPoint] = []
    @Published var liveSelectionDragStart: SelectionPoint? = nil
    @Published var liveSelectionDragCurrent: SelectionPoint? = nil
    @Published var transformState: LayerTransformState = .inactive
    @Published var isFiltersSheetOpen: Bool = false
    @Published var filterTab: FilterTab = .hsb
    @Published var filterParams: FilterPreviewParams = FilterPreviewParams()
    @Published var liquifyParams: LiquifyParams = LiquifyParams()
    @Published var pendingTextConfig: TextLayerConfig? = nil

    // Import / Export / Status
    @Published var isImportingPsd: Bool = false
    @Published var timelapseFrameCount: Int = 0
    @Published var isExportingTimelapse: Bool = false
    @Published var timelapseExportProgress: Float = 0
    @Published var showExportDialog: Bool = false
    @Published var showSettingsDialog: Bool = false
    @Published var isSaving: Bool = false
    @Published var isExporting: Bool = false
    @Published var hasUnsavedChanges: Bool = false
    @Published var statusMessage: String? = nil
    @Published var shareFileURL: URL? = nil

    private var activeSelectionMask: [UInt8]? = nil
    private var autoSaveTask: Task<Void, Never>?
    private var brushSaveTask: Task<Void, Never>?
    private var statusTask: Task<Void, Never>?
    private var colorDropHoldTask: Task<Void, Never>?
    private var colorDropHoldAnchor = CGPoint.zero
    private var colorDropTolAnchorX: Float = 0
    private var colorDropTolAnchorValue: Float = 0.15
    private var eyedropperSessionPrevColor: UInt32? = nil
    private var pendingLoadedProject: LoadedProject? = nil

    var activeBrush: BrushConfig {
        brushes.first { $0.id == activeBrushId } ?? DefaultBrushes.studioInk
    }

    var activeEraser: BrushConfig {
        brushes.first { $0.id == activeEraserId } ?? DefaultBrushes.hardEraser
    }

    var activeSmudge: BrushConfig {
        brushes.first { $0.id == activeSmudgeId } ?? DefaultBrushes.softBlender
    }

    var currentToolBrush: BrushConfig {
        switch activeTool {
        case .eraser: return activeEraser
        case .smudge: return activeSmudge
        default: return activeBrush
        }
    }

    var activeLayer: LayerModel? {
        guard let project = activeProject else { return nil }
        return project.layers.first { $0.id == project.activeLayerId }
    }

    var referenceLayerId: String? {
        activeProject?.layers.first { $0.isReference && $0.isVisible && $0.type != .group }?.id
    }

    var canMergeActiveLayerDown: Bool {
        guard let project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == project.activeLayerId }),
              idx > 0 else { return false }
        if project.layers[idx].type == .group { return false }
        return (0..<idx).contains { project.layers[$0].type != .group }
    }

    init() {
        let loadedSettings = settingsRepo.load()
        let loadedBrushes = brushRepo.load()
        self.settings = loadedSettings
        self.brushes = loadedBrushes
        self.guideConfig = DrawingGuideConfig(quickShapeEnabled: loadedSettings.quickShapeEnabled)
        wireRendererCallbacks()
        refreshProjects()
    }

    private func wireRendererCallbacks() {
        renderer.onTransformChanged = { [weak self] tf in
            self?.transform = tf
        }
        renderer.onHistoryChanged = { [weak self] u, r in
            self?.canUndo = u
            self?.canRedo = r
        }
        renderer.onColorSampled = { [weak self] argb in
            self?.selectColor(argb, recordRecent: false)
        }
        renderer.onCanvasModified = { [weak self] in
            self?.markCanvasModified()
        }
        renderer.onSurfaceReady = { [weak self] in
            self?.loadPendingProjectIfReady()
        }
        renderer.onLayerThumbnailUpdated = { [weak self] id, img in
            self?.layerThumbnails[id] = img
        }
        renderer.onLayerMaskThumbnailUpdated = { [weak self] id, img in
            if let img { self?.maskThumbnails[id] = img }
            else { self?.maskThumbnails.removeValue(forKey: id) }
        }
        renderer.onCompositePreviewUpdated = { [weak self] img in
            self?.canvasPreviewImage = img
        }
    }

    // MARK: - Gallery Actions

    func refreshProjects() {
        isLoadingProjects = true
        projects = projectRepo.listProjects()
        isLoadingProjects = false
    }

    func createAndOpenProject(
        title: String,
        width: Int,
        height: Int,
        dpi: Int,
        bgColorArgb: Int32,
        bgVisible: Bool
    ) {
        let layerName = L10n.fmt("default_layer_name", 1)
        let created = projectRepo.createProject(
            title: title,
            width: width,
            height: height,
            dpi: dpi,
            backgroundColorArgb: bgColorArgb,
            backgroundVisible: bgVisible,
            defaultLayerName: layerName
        )
        openProject(projectId: created.id)
    }

    func openProject(projectId: String) {
        guard let loaded = projectRepo.loadProject(projectId: projectId) else { return }
        pendingLoadedProject = loaded
        activeProject = loaded.metadata
        activeTool = .brush
        activePopover = .none
        isZenMode = false
        isEditingGuides = false
        editingMaskLayerId = nil
        collapsedGroupIds = []
        layerThumbnails = [:]
        maskThumbnails = [:]
        canvasPreviewImage = nil
        activeSelectionMask = nil
        selectionState = .empty
        transformState = .inactive
        isFiltersSheetOpen = false
        filterParams = FilterPreviewParams()
        pendingTextConfig = nil
        hasUnsavedChanges = false
        timelapseFrameCount = timelapseRecorder.getFrameCount(projectId: projectId)
        loadPendingProjectIfReady()
    }

    func loadPendingProjectIfReady() {
        guard renderer.isReady, let loaded = pendingLoadedProject else { return }
        pendingLoadedProject = nil
        let meta = loaded.metadata
        renderer.setDrawingGuide(guideConfig)
        renderer.setWorkspaceBackdrop(isDarkTheme: isDarkActive)
        renderer.loadDocument(
            width: meta.width,
            height: meta.height,
            backgroundColor: meta.backgroundColorArgb,
            backgroundVisible: meta.backgroundVisible,
            layerModels: meta.layers,
            activeId: meta.activeLayerId,
            layerImages: loaded.layerImages,
            maskImages: loaded.maskImages
        )
    }

    func renameProject(projectId: String, newTitle: String) {
        projectRepo.renameProject(projectId: projectId, newTitle: newTitle)
        if activeProject?.id == projectId {
            activeProject?.title = newTitle
        }
        refreshProjects()
    }

    func duplicateProject(projectId: String) {
        _ = projectRepo.duplicateProject(projectId: projectId, copySuffix: L10n.str("copy_suffix"))
        refreshProjects()
    }

    func deleteProject(projectId: String) {
        projectRepo.deleteProject(projectId: projectId)
        timelapseRecorder.clearTimelapse(projectId: projectId)
        refreshProjects()
    }

    func closeProjectAndSave() {
        autoSaveTask?.cancel()
        saveActiveProjectNow { [weak self] in
            self?.activeProject = nil
            self?.pendingLoadedProject = nil
            self?.activePopover = .none
            self?.isZenMode = false
            self?.refreshProjects()
        }
    }

    func saveActiveProjectNow(onDone: (() -> Void)? = nil) {
        guard let project = activeProject else {
            onDone?()
            return
        }
        isSaving = true
        renderer.captureSnapshots(includeLayers: true, includeBackground: true) { [weak self] compImg, layerImgs, maskImgs in
            guard let self else { return }
            let saved = self.projectRepo.saveProject(
                metadata: project,
                compositeImage: compImg,
                layerImages: layerImgs,
                maskImages: maskImgs
            )
            self.activeProject = saved
            self.isSaving = false
            self.hasUnsavedChanges = false
            onDone?()
        }
    }

    func markCanvasModified() {
        hasUnsavedChanges = true
        autoSaveTask?.cancel()
        autoSaveTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self?.captureTimelapseFrameIfEnabled()
                self?.saveActiveProjectNow()
            }
        }
    }

    private func captureTimelapseFrameIfEnabled() {
        guard settings.timelapseEnabled, let project = activeProject else { return }
        renderer.captureSnapshots(includeLayers: false, includeBackground: true) { [weak self] compImg, _, _ in
            guard let self, let compImg else { return }
            self.timelapseRecorder.appendFrame(projectId: project.id, compositeImage: compImg)
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 450_000_000)
                self.timelapseFrameCount = self.timelapseRecorder.getFrameCount(projectId: project.id)
            }
        }
    }

    // MARK: - Tools & Brushes

    func setActiveTool(_ tool: ActiveTool) {
        if activeTool == .transform && tool != .transform && transformState.isActive {
            cancelTransform()
        }
        if activeTool == .liquify && tool != .liquify {
            renderer.cancelLiquifySession()
        }
        activeTool = tool
        if tool == .transform {
            beginTransform()
        } else if tool == .liquify {
            beginLiquify()
        } else if tool == .text {
            showStatus(L10n.str("status_text_tap_hint"))
        }
    }

    func togglePencilDoubleTap() {
        if activeTool == .eraser {
            setActiveTool(.brush)
            showStatus(L10n.str("tool_brush"))
        } else {
            setActiveTool(.eraser)
            showStatus(L10n.str("tool_eraser"))
        }
    }

    func selectBrush(_ brush: BrushConfig) {
        if brush.isEraser {
            activeEraserId = brush.id
            activeTool = .eraser
        } else if brush.isSmudge {
            activeSmudgeId = brush.id
            activeTool = .smudge
        } else {
            activeBrushId = brush.id
            activeTool = .brush
        }
    }

    func updateCurrentBrush(_ transformBlock: (inout BrushConfig) -> Void) {
        let targetId = currentToolBrush.id
        guard let idx = brushes.firstIndex(where: { $0.id == targetId }) else { return }
        var copy = brushes[idx]
        transformBlock(&copy)
        brushes[idx] = copy.clamped()
        scheduleBrushSave()
    }

    func duplicateCurrentBrush() {
        let src = currentToolBrush
        var copy = src
        copy.id = "custom_\(UUID().uuidString.prefix(8))"
        copy.name = "\(src.name) (\(L10n.str("copy_suffix")))"
        copy.isCustom = true
        brushes.append(copy)
        selectBrush(copy)
        scheduleBrushSave()
        showStatus(L10n.str("status_brush_duplicated"))
    }

    func resetCurrentBrush() {
        let cur = currentToolBrush
        guard let def = DefaultBrushes.all.first(where: { $0.id == cur.id }),
              let idx = brushes.firstIndex(where: { $0.id == cur.id }) else { return }
        brushes[idx] = def
        scheduleBrushSave()
        showStatus(L10n.str("status_brush_reset"))
    }

    func deleteCustomBrush(_ id: String) {
        guard let b = brushes.first(where: { $0.id == id }), b.isCustom else { return }
        brushes.removeAll { $0.id == id }
        if activeBrushId == id { activeBrushId = DefaultBrushes.studioInk.id }
        if activeEraserId == id { activeEraserId = DefaultBrushes.hardEraser.id }
        if activeSmudgeId == id { activeSmudgeId = DefaultBrushes.softBlender.id }
        scheduleBrushSave()
        showStatus(L10n.str("status_brush_deleted"))
    }

    private func scheduleBrushSave() {
        brushSaveTask?.cancel()
        brushSaveTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 500_000_000)
            guard !Task.isCancelled, let self else { return }
            self.brushRepo.save(self.brushes)
        }
    }

    // MARK: - Stroke / Input Bridges

    func handleStrokeBegin(point: StrokePoint, hardwareEraser: Bool) {
        let tool = hardwareEraser ? ActiveTool.eraser : activeTool
        if tool == .smudge {
            renderer.beginSmudge(point: point, brush: activeSmudge)
        } else {
            let brush = (tool == .eraser) ? activeEraser : activeBrush
            renderer.beginStroke(point: point, brush: brush, colorArgb: selectedColorArgb)
        }
    }

    func handleStrokeMove(points: [StrokePoint]) {
        if activeTool == .smudge {
            renderer.moveSmudge(points: points)
        } else {
            renderer.moveStroke(points: points)
        }
    }

    func handleStrokeEnd(point: StrokePoint?) {
        if activeTool == .smudge {
            renderer.endSmudge(point: point)
        } else {
            renderer.endStroke(point: point)
        }
    }

    func handleStrokeCancel() {
        if activeTool == .smudge {
            renderer.cancelSmudge()
        } else {
            renderer.cancelStroke()
        }
    }

    func handleQuickShapeHold(rawPoints: [StrokePoint]) {
        guard guideConfig.quickShapeEnabled, activeTool == .brush || activeTool == .eraser else { return }
        let spacing = max(currentToolBrush.sizePx * 0.12, 2.0)
        guard let result = QuickShapeRecognizer.recognize(rawPoints: rawPoints, sampleSpacingPx: spacing) else {
            return
        }
        renderer.replaceActiveStrokeWithQuickShape(snappedPoints: result.snappedPoints)
        let shapeKey: String
        switch result.shapeType {
        case .line: shapeKey = "shape_line"
        case .circle: shapeKey = "shape_circle"
        case .ellipse: shapeKey = "shape_ellipse"
        case .rectangle: shapeKey = "shape_rectangle"
        case .triangle: shapeKey = "shape_triangle"
        }
        showStatus(L10n.fmt("status_quick_shape", L10n.str(shapeKey)))
    }

    // MARK: - Color & ColorDrop

    func selectColor(_ argb: UInt32, recordRecent: Bool = true) {
        if selectedColorArgb != argb {
            previousColorArgb = selectedColorArgb
        }
        selectedColorArgb = argb
        if recordRecent {
            var recent = settings.recentColors.filter { $0 != argb }
            recent.insert(argb, at: 0)
            if recent.count > 12 { recent = Array(recent.prefix(12)) }
            settings.recentColors = recent
            settingsRepo.save(settings)
        }
    }

    func startColorDrop(at screenPoint: CGPoint) {
        colorDropHoldTask?.cancel()
        colorDropHoldAnchor = screenPoint
        colorDropState = ColorDropState(
            isDragging: true,
            screenX: Float(screenPoint.x),
            screenY: Float(screenPoint.y),
            targetScreenX: Float(screenPoint.x),
            targetScreenY: Float(screenPoint.y),
            isAdjustingTolerance: false,
            tolerance: settings.fillTolerance
        )
    }

    func updateColorDrop(to screenPoint: CGPoint) {
        guard colorDropState.isDragging else { return }
        if colorDropState.isAdjustingTolerance {
            let delta = (Float(screenPoint.x) - colorDropTolAnchorX) / 260.0
            let nextTol = min(max(colorDropTolAnchorValue + delta, 0.02), 0.75)
            colorDropState.tolerance = nextTol
            colorDropState.screenX = Float(screenPoint.x)
            colorDropState.screenY = Float(screenPoint.y)
            return
        }

        colorDropState.screenX = Float(screenPoint.x)
        colorDropState.screenY = Float(screenPoint.y)
        colorDropState.targetScreenX = Float(screenPoint.x)
        colorDropState.targetScreenY = Float(screenPoint.y)

        if hypot(screenPoint.x - colorDropHoldAnchor.x, screenPoint.y - colorDropHoldAnchor.y) > 18 {
            colorDropHoldAnchor = screenPoint
            colorDropHoldTask?.cancel()
            colorDropHoldTask = Task { [weak self] in
                try? await Task.sleep(nanoseconds: 500_000_000)
                guard !Task.isCancelled, let self, self.colorDropState.isDragging else { return }
                self.colorDropTolAnchorX = self.colorDropState.screenX
                self.colorDropTolAnchorValue = self.colorDropState.tolerance
                self.colorDropState.isAdjustingTolerance = true
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
        }
    }

    func commitColorDrop() {
        colorDropHoldTask?.cancel()
        guard colorDropState.isDragging else { return }
        let targetX = colorDropState.targetScreenX
        let targetY = colorDropState.targetScreenY
        let tol = colorDropState.tolerance
        colorDropState = ColorDropState()

        if tol != settings.fillTolerance {
            settings.fillTolerance = tol
            settingsRepo.save(settings)
        }
        selectColor(selectedColorArgb, recordRecent: true)
        renderer.applyColorDropAtScreen(
            screenX: targetX,
            screenY: targetY,
            fillColorArgb: selectedColorArgb,
            tolerance: tol,
            referenceLayerId: referenceLayerId
        ) { [weak self] filled in
            if filled {
                self?.showStatus(L10n.str("status_filled"))
            }
        }
    }

    func cancelColorDrop() {
        colorDropHoldTask?.cancel()
        colorDropState = ColorDropState()
    }

    func handleFillTap(canvasX: Float, canvasY: Float) {
        if let active = activeLayer, active.isLocked {
            showStatus(L10n.str("status_fill_locked"))
            return
        }
        selectColor(selectedColorArgb, recordRecent: true)
        renderer.applyFloodFill(
            canvasX: canvasX,
            canvasY: canvasY,
            fillColorArgb: selectedColorArgb,
            tolerance: settings.fillTolerance,
            referenceLayerId: referenceLayerId
        ) { [weak self] filled in
            if filled { self?.showStatus(L10n.str("status_filled")) }
        }
    }

    // MARK: - Eyedropper

    func handleEyedropperPick(canvasX: Float, canvasY: Float) {
        if eyedropperSessionPrevColor == nil {
            eyedropperSessionPrevColor = selectedColorArgb
        }
        _ = renderer.sampleColorAt(canvasX: canvasX, canvasY: canvasY)
    }

    func handleEyedropperLoupeChanged(_ state: EyedropperLoupeState) {
        eyedropperLoupe = state
        if !state.visible {
            if let prev = eyedropperSessionPrevColor, prev != selectedColorArgb {
                previousColorArgb = prev
                selectColor(selectedColorArgb, recordRecent: true)
            }
            eyedropperSessionPrevColor = nil
        }
    }

    // MARK: - Layers & Groups

    func addLayer() {
        guard var project = activeProject else { return }
        let count = project.layers.filter { $0.type != .group }.count + 1
        let newLayer = LayerModel(name: L10n.fmt("default_layer_name", count))
        let activeIdx = project.layers.firstIndex { $0.id == project.activeLayerId } ?? (project.layers.count - 1)
        let insertIdx = min(activeIdx + 1, project.layers.count)
        project.layers.insert(newLayer, at: insertIdx)
        project.activeLayerId = newLayer.id
        editingMaskLayerId = nil
        updateProjectLayers(project)
    }

    func addGroup() {
        guard var project = activeProject else { return }
        let count = project.layers.filter { $0.type == .group }.count + 1
        let group = LayerModel(name: L10n.fmt("default_group_name", count), type: .group)
        project.layers.append(group)
        project.activeLayerId = group.id
        editingMaskLayerId = nil
        updateProjectLayers(project)
    }

    func selectLayer(_ layerId: String) {
        guard var project = activeProject else { return }
        project.activeLayerId = layerId
        editingMaskLayerId = nil
        renderer.setEditingMask(forLayerId: nil)
        updateProjectLayers(project, syncRenderer: true)
    }

    func toggleLayerVisibility(_ layerId: String) {
        mutateLayer(layerId) { $0.isVisible.toggle() }
    }

    func toggleLayerLock(_ layerId: String) {
        mutateLayer(layerId) { $0.isLocked.toggle() }
    }

    func toggleLayerAlphaLock(_ layerId: String) {
        mutateLayer(layerId) { $0.alphaLock.toggle() }
    }

    func toggleClippingMask(_ layerId: String) {
        mutateLayer(layerId) { $0.clippingMask.toggle() }
    }

    func toggleReferenceLayer(_ layerId: String) {
        guard var project = activeProject else { return }
        let wasRef = project.layers.first { $0.id == layerId }?.isReference ?? false
        project.layers = project.layers.map { l in
            var copy = l
            copy.isReference = (l.id == layerId) ? !wasRef : false
            return copy
        }
        updateProjectLayers(project)
    }

    func setLayerOpacity(_ layerId: String, opacity: Float) {
        mutateLayer(layerId) { $0.opacity = min(max(opacity, 0), 1) }
    }

    func setLayerBlendMode(_ layerId: String, blendMode: JottixBlendMode) {
        mutateLayer(layerId) { $0.blendMode = blendMode }
    }

    func renameLayer(_ layerId: String, newName: String) {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        mutateLayer(layerId) { $0.name = trimmed }
    }

    func assignLayerToGroup(_ layerId: String, groupId: String?) {
        mutateLayer(layerId) { $0.parentGroupId = groupId }
    }

    func toggleGroupCollapsed(_ groupId: String) {
        if collapsedGroupIds.contains(groupId) {
            collapsedGroupIds.remove(groupId)
        } else {
            collapsedGroupIds.insert(groupId)
        }
    }

    func addLayerMask(_ layerId: String) {
        mutateLayer(layerId) { $0.hasLayerMask = true }
        renderer.addLayerMask(layerId: layerId)
        editingMaskLayerId = layerId
        renderer.setEditingMask(forLayerId: layerId)
        showStatus(L10n.str("status_editing_mask"))
    }

    func removeLayerMask(_ layerId: String) {
        mutateLayer(layerId) { $0.hasLayerMask = false }
        if editingMaskLayerId == layerId {
            editingMaskLayerId = nil
            renderer.setEditingMask(forLayerId: nil)
        }
        renderer.removeLayerMask(layerId: layerId)
    }

    func toggleEditLayerMask(_ layerId: String) {
        if editingMaskLayerId == layerId {
            editingMaskLayerId = nil
            renderer.setEditingMask(forLayerId: nil)
            showStatus(L10n.str("status_editing_layer"))
        } else {
            editingMaskLayerId = layerId
            renderer.setEditingMask(forLayerId: layerId)
            showStatus(L10n.str("status_editing_mask"))
        }
    }

    func duplicateLayer(_ layerId: String) {
        guard var project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == layerId }) else { return }
        var copy = project.layers[idx]
        copy.id = UUID().uuidString
        copy.name = "\(copy.name) (\(L10n.str("copy_suffix")))"
        copy.isReference = false
        project.layers.insert(copy, at: idx + 1)
        project.activeLayerId = copy.id
        updateProjectLayers(project)
        if copy.type != .group {
            renderer.duplicateLayerPixels(sourceLayerId: layerId, newLayerId: copy.id)
        }
    }

    func clearActiveLayer() {
        guard let project = activeProject else { return }
        renderer.clearLayer(layerId: project.activeLayerId)
        showStatus(L10n.str("status_layer_cleared"))
    }

    func deleteLayer(_ layerId: String) {
        guard var project = activeProject else { return }
        let rasterCount = project.layers.filter { $0.type != .group }.count
        if let target = project.layers.first(where: { $0.id == layerId }), target.type != .group && rasterCount <= 1 {
            renderer.clearLayer(layerId: layerId)
            return
        }
        project.layers.removeAll { $0.id == layerId }
        for i in project.layers.indices where project.layers[i].parentGroupId == layerId {
            project.layers[i].parentGroupId = nil
        }
        if project.activeLayerId == layerId {
            project.activeLayerId = project.layers.last?.id ?? ""
        }
        updateProjectLayers(project)
    }

    func moveLayerUp(_ layerId: String) {
        guard var project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == layerId }),
              idx < project.layers.count - 1 else { return }
        project.layers.swapAt(idx, idx + 1)
        updateProjectLayers(project)
    }

    func moveLayerDown(_ layerId: String) {
        guard var project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == layerId }),
              idx > 0 else { return }
        project.layers.swapAt(idx, idx - 1)
        updateProjectLayers(project)
    }

    func mergeActiveLayerDown() {
        guard var project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == project.activeLayerId }),
              idx > 0 else { return }
        let top = project.layers[idx]
        guard top.type != .group,
              let bottomIdx = (0..<idx).reversed().first(where: { project.layers[$0].type != .group }) else { return }
        let bottom = project.layers[bottomIdx]
        renderer.mergeLayerDown(topLayerId: top.id, bottomLayerId: bottom.id) { [weak self] in
            guard let self else { return }
            project.layers.remove(at: idx)
            project.activeLayerId = bottom.id
            self.updateProjectLayers(project)
            self.showStatus(L10n.str("status_merged_down"))
        }
    }

    func flattenAllLayers() {
        guard var project = activeProject,
              let base = project.layers.first(where: { $0.type != .group }) else { return }
        renderer.flattenLayers(targetLayerId: base.id) { [weak self] in
            guard let self else { return }
            var flat = base
            flat.opacity = 1
            flat.blendMode = .normal
            flat.isVisible = true
            flat.clippingMask = false
            flat.hasLayerMask = false
            flat.parentGroupId = nil
            project.layers = [flat]
            project.activeLayerId = flat.id
            self.editingMaskLayerId = nil
            self.updateProjectLayers(project)
            self.showStatus(L10n.str("status_flattened"))
        }
    }

    func importPhotoAsLayer(_ image: UIImage) {
        guard var project = activeProject else { return }
        let count = project.layers.filter { $0.type != .group }.count + 1
        let newLayer = LayerModel(name: L10n.fmt("default_layer_name", count))
        let activeIdx = project.layers.firstIndex { $0.id == project.activeLayerId } ?? (project.layers.count - 1)
        project.layers.insert(newLayer, at: min(activeIdx + 1, project.layers.count))
        project.activeLayerId = newLayer.id
        updateProjectLayers(project)
        renderer.importImageToLayer(layerId: newLayer.id, image: image) { [weak self] in
            self?.showStatus(L10n.str("status_photo_imported"))
        }
    }

    private func mutateLayer(_ layerId: String, _ mutation: (inout LayerModel) -> Void) {
        guard var project = activeProject,
              let idx = project.layers.firstIndex(where: { $0.id == layerId }) else { return }
        mutation(&project.layers[idx])
        updateProjectLayers(project)
    }

    private func updateProjectLayers(_ project: ProjectMetadata, syncRenderer: Bool = true) {
        activeProject = project
        if syncRenderer {
            renderer.syncLayersState(
                layerModels: project.layers,
                activeId: project.activeLayerId,
                backgroundColor: project.backgroundColorArgb,
                backgroundVisible: project.backgroundVisible
            )
        }
        markCanvasModified()
    }

    // MARK: - Guides

    func updateGuideConfig(_ mutation: (inout DrawingGuideConfig) -> Void) {
        var copy = guideConfig
        mutation(&copy)
        guideConfig = copy.clamped()
        renderer.setDrawingGuide(guideConfig)
    }

    // MARK: - Selection

    func setSelectionMode(_ mode: SelectionMode) {
        selectionState.mode = mode
    }

    func handleSelectionBegin(canvasX: Float, canvasY: Float) {
        guard let project = activeProject else { return }
        let pt = SelectionPoint(x: canvasX, y: canvasY)
        if selectionState.mode == .magicWand {
            let rgba = renderer.readLayerRGBA(layerId: project.activeLayerId) ?? []
            let mask = SelectionEngine.rasterizeMagicWand(
                rgba: rgba,
                width: project.width,
                height: project.height,
                startX: Int(canvasX.rounded()),
                startY: Int(canvasY.rounded()),
                tolerance: selectionState.magicWandTolerance
            )
            applyNewSelectionMask(mask, width: project.width, height: project.height, mode: .magicWand)
        } else if selectionState.mode == .lasso {
            liveSelectionDragPoints = [pt]
        } else {
            liveSelectionDragStart = pt
            liveSelectionDragCurrent = pt
        }
    }

    func handleSelectionMove(canvasX: Float, canvasY: Float) {
        let pt = SelectionPoint(x: canvasX, y: canvasY)
        if selectionState.mode == .lasso {
            if let last = liveSelectionDragPoints.last {
                if hypot(pt.x - last.x, pt.y - last.y) >= 3 {
                    liveSelectionDragPoints.append(pt)
                }
            } else {
                liveSelectionDragPoints.append(pt)
            }
        } else if liveSelectionDragStart != nil {
            liveSelectionDragCurrent = pt
        }
    }

    func handleSelectionEnd(canvasX: Float, canvasY: Float) {
        guard let project = activeProject else { return }
        let mode = selectionState.mode
        if mode == .lasso {
            let pts = liveSelectionDragPoints
            liveSelectionDragPoints = []
            guard pts.count >= 3 else { return }
            let mask = SelectionEngine.rasterizeLasso(width: project.width, height: project.height, points: pts)
            applyNewSelectionMask(mask, width: project.width, height: project.height, mode: .lasso)
        } else if let s = liveSelectionDragStart {
            let e = SelectionPoint(x: canvasX, y: canvasY)
            liveSelectionDragStart = nil
            liveSelectionDragCurrent = nil
            let mask: [UInt8]
            if mode == .rectangle {
                mask = SelectionEngine.rasterizeRectangle(width: project.width, height: project.height, left: s.x, top: s.y, right: e.x, bottom: e.y)
            } else {
                mask = SelectionEngine.rasterizeEllipse(width: project.width, height: project.height, left: s.x, top: s.y, right: e.x, bottom: e.y)
            }
            applyNewSelectionMask(mask, width: project.width, height: project.height, mode: mode)
        }
    }

    func handleSelectionCancel() {
        liveSelectionDragPoints = []
        liveSelectionDragStart = nil
        liveSelectionDragCurrent = nil
    }

    private func applyNewSelectionMask(_ mask: [UInt8], width: Int, height: Int, mode: SelectionMode) {
        let state = SelectionEngine.buildSelectionState(mask: mask, width: width, height: height, mode: mode)
        if state.isActive {
            activeSelectionMask = mask
            selectionState = state
            renderer.setSelectionMask(mask, width: width, height: height)
            showStatus(L10n.str("status_selection_active"))
        } else {
            clearSelection()
        }
    }

    func invertSelection() {
        guard let project = activeProject, let mask = activeSelectionMask else { return }
        let inv = SelectionEngine.invertMask(mask)
        let state = SelectionEngine.buildSelectionState(mask: inv, width: project.width, height: project.height, mode: selectionState.mode, isInverted: !selectionState.isInverted)
        if state.isActive {
            activeSelectionMask = inv
            selectionState = state
            renderer.setSelectionMask(inv, width: project.width, height: project.height)
            showStatus(L10n.str("status_selection_inverted"))
        } else {
            clearSelection()
        }
    }

    func fillSelection() {
        renderer.fillSelection(colorArgb: selectedColorArgb)
        showStatus(L10n.str("status_selection_filled"))
    }

    func clearSelection() {
        activeSelectionMask = nil
        selectionState = SelectionState(mode: selectionState.mode)
        renderer.clearSelectionMask()
        showStatus(L10n.str("status_selection_cleared"))
    }

    // MARK: - Free Transform

    func beginTransform() {
        guard let project = activeProject,
              let layer = activeLayer, layer.type != .group, !layer.isLocked else { return }
        let useSel = selectionState.hasValidBounds
        let left = useSel ? Float(selectionState.boundsLeft) : 0
        let top = useSel ? Float(selectionState.boundsTop) : 0
        let right = useSel ? Float(selectionState.boundsRight) : Float(project.width)
        let bottom = useSel ? Float(selectionState.boundsBottom) : Float(project.height)
        let state = LayerTransformState.forBounds(left: left, top: top, right: right, bottom: bottom)
        transformState = state
        renderer.beginTransformSession(layerId: layer.id, state: state, useSelection: useSel)
    }

    func updateTransformState(_ next: LayerTransformState) {
        transformState = next
        renderer.updateTransformPreview(next)
    }

    func applyTransform() {
        guard transformState.isActive else { return }
        renderer.commitTransformSession(transformState)
        transformState = .inactive
        activeTool = .brush
        showStatus(L10n.str("status_transform_applied"))
    }

    func cancelTransform() {
        renderer.cancelTransformSession()
        transformState = .inactive
        if activeTool == .transform { activeTool = .brush }
    }

    // MARK: - Filters & Liquify

    func openFiltersSheet() {
        guard let layer = activeLayer, layer.type != .group, !layer.isLocked else { return }
        filterParams = FilterPreviewParams()
        filterTab = .hsb
        isFiltersSheetOpen = true
        renderer.beginFilterSession(layerId: layer.id)
    }

    func updateFilterParams(_ next: FilterPreviewParams) {
        filterParams = next
        renderer.updateFilterPreview(params: next)
    }

    func applyFilters() {
        renderer.commitFilterSession(params: filterParams)
        isFiltersSheetOpen = false
        filterParams = FilterPreviewParams()
        showStatus(L10n.str("status_filter_applied"))
    }

    func cancelFilters() {
        renderer.cancelFilterSession()
        isFiltersSheetOpen = false
        filterParams = FilterPreviewParams()
    }

    func beginLiquify() {
        guard let layer = activeLayer, layer.type != .group, !layer.isLocked else { return }
        renderer.beginLiquifySession(layerId: layer.id)
    }

    func handleLiquifyMove(canvasX: Float, canvasY: Float, dx: Float, dy: Float) {
        renderer.applyLiquifyStep(
            centerX: canvasX,
            centerY: canvasY,
            dx: dx,
            dy: dy,
            radius: liquifyParams.radiusPx,
            strength: liquifyParams.strength,
            mode: liquifyParams.mode
        )
    }

    func applyLiquify() {
        renderer.commitLiquifySession()
        activeTool = .brush
        showStatus(L10n.str("status_liquify_applied"))
    }

    func cancelLiquify() {
        renderer.cancelLiquifySession()
        activeTool = .brush
    }

    // MARK: - Text Layer

    func handleTextTap(canvasX: Float, canvasY: Float) {
        pendingTextConfig = TextLayerConfig(
            colorArgb: selectedColorArgb,
            canvasX: canvasX,
            canvasY: canvasY
        )
    }

    func commitTextLayer(_ config: TextLayerConfig) {
        guard var project = activeProject,
              !config.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            pendingTextConfig = nil
            return
        }
        let title = String(config.text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(24))
        let layer = LayerModel(name: title, type: .text, textContent: config.text)
        let activeIdx = project.layers.firstIndex { $0.id == project.activeLayerId } ?? (project.layers.count - 1)
        project.layers.insert(layer, at: min(activeIdx + 1, project.layers.count))
        project.activeLayerId = layer.id
        updateProjectLayers(project)
        let rgba = TextLayerRenderer.renderToRGBA(config: config, canvasWidth: project.width, canvasHeight: project.height)
        renderer.uploadRGBA(toLayerId: layer.id, rgba: rgba)
        pendingTextConfig = nil
        activeTool = .brush
        showStatus(L10n.str("status_text_added"))
    }

    // MARK: - PSD Import / Export & Image Export

    func importPsd(from url: URL) {
        isImportingPsd = true
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }

        guard let data = try? Data(contentsOf: url),
              let psd = try? PsdCodec.readPsd(data: data) else {
            isImportingPsd = false
            showStatus(L10n.str("psd_import_failed"))
            return
        }

        let title = url.deletingPathExtension().lastPathComponent
        var layerModels: [LayerModel] = []
        var layerImages: [String: UIImage] = [:]

        for (idx, l) in psd.layers.enumerated() {
            let id = UUID().uuidString
            let model = LayerModel(
                id: id,
                name: l.name.isEmpty ? L10n.fmt("default_layer_name", idx + 1) : l.name,
                type: .raster,
                opacity: l.opacity,
                blendMode: l.blendMode,
                isVisible: l.isVisible
            )
            layerModels.append(model)
            layerImages[id] = l.image
        }

        if layerModels.isEmpty {
            let base = LayerModel(name: L10n.fmt("default_layer_name", 1))
            layerModels = [base]
            if let comp = psd.compositeImage {
                layerImages[base.id] = comp
            }
        }

        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let meta = ProjectMetadata(
            id: UUID().uuidString,
            title: title.isEmpty ? L10n.str("untitled_artwork") : title,
            width: psd.width,
            height: psd.height,
            dpi: psd.dpi,
            backgroundColorArgb: Int32(bitPattern: 0xFFFFFFFF),
            backgroundVisible: true,
            createdAtEpochMs: now,
            updatedAtEpochMs: now,
            layers: layerModels,
            activeLayerId: layerModels.last!.id
        )

        _ = projectRepo.saveProject(
            metadata: meta,
            compositeImage: psd.compositeImage ?? layerImages.values.first,
            layerImages: layerImages
        )
        isImportingPsd = false
        refreshProjects()
        showStatus(L10n.fmt("psd_import_success", meta.title))
    }

    func exportPsdShareURL(onDone: @escaping (URL?) -> Void) {
        guard let project = activeProject else { onDone(nil); return }
        isExporting = true
        renderer.captureSnapshots(includeLayers: true, includeBackground: true) { [weak self] compImg, layerImgs, _ in
            guard let self, let compImg else {
                self?.isExporting = false
                onDone(nil)
                return
            }
            let data = PsdCodec.writePsd(metadata: project, layerImages: layerImgs, compositeImage: compImg)
            let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(project.title).psd")
            do {
                try data.write(to: url, options: .atomic)
                self.isExporting = false
                onDone(url)
            } catch {
                self.isExporting = false
                onDone(nil)
            }
        }
    }

    func exportImageToPhotos(format: ExportFormat, includeBackground: Bool, quality: Float) {
        isExporting = true
        renderer.captureSnapshots(includeLayers: false, includeBackground: includeBackground) { [weak self] compImg, _, _ in
            guard let self, let compImg else {
                self?.isExporting = false
                self?.showStatus(L10n.str("export_failed"))
                return
            }
            self.projectRepo.saveImageToPhotos(image: compImg, format: format, quality: quality) { success in
                self.isExporting = false
                self.showExportDialog = false
                self.showStatus(success ? L10n.str("export_photos_success") : L10n.str("export_failed"))
            }
        }
    }

    func exportImageShareURL(format: ExportFormat, includeBackground: Bool, quality: Float, onDone: @escaping (URL?) -> Void) {
        guard let project = activeProject else { onDone(nil); return }
        isExporting = true
        renderer.captureSnapshots(includeLayers: false, includeBackground: includeBackground) { [weak self] compImg, _, _ in
            guard let self, let compImg else {
                self?.isExporting = false
                onDone(nil)
                return
            }
            let url = self.projectRepo.exportImageToTemporaryFile(image: compImg, title: project.title, format: format, quality: quality)
            self.isExporting = false
            onDone(url)
        }
    }

    // MARK: - Timelapse

    func exportTimelapseToPhotos() {
        guard let project = activeProject else { return }
        isExportingTimelapse = true
        timelapseExportProgress = 0
        timelapseRecorder.exportMp4ToPhotos(
            projectId: project.id,
            title: project.title,
            onProgress: { [weak self] p in
                self?.timelapseExportProgress = p
            },
            completion: { [weak self] ok in
                self?.isExportingTimelapse = false
                self?.showStatus(ok ? L10n.str("timelapse_export_success") : L10n.str("timelapse_export_failed"))
            }
        )
    }

    func clearTimelapse() {
        guard let project = activeProject else { return }
        timelapseRecorder.clearTimelapse(projectId: project.id)
        timelapseFrameCount = 0
        showStatus(L10n.str("status_timelapse_cleared"))
    }

    // MARK: - Settings & Theme

    var isDarkActive: Bool {
        switch settings.themeMode {
        case .dark: return true
        case .light: return false
        case .system:
            return UITraitCollection.current.userInterfaceStyle == .dark
        }
    }

    func toggleTheme() {
        let next: ThemeMode = isDarkActive ? .light : .dark
        updateSettings { $0.themeMode = next }
    }

    func updateSettings(_ mutation: (inout StudioSettings) -> Void) {
        var copy = settings
        mutation(&copy)
        settings = copy
        settingsRepo.save(copy)
        renderer.setWorkspaceBackdrop(isDarkTheme: isDarkActive)
        guideConfig.quickShapeEnabled = copy.quickShapeEnabled
        renderer.setDrawingGuide(guideConfig)
    }

    func toggleZenMode() {
        isZenMode.toggle()
        showStatus(isZenMode ? L10n.str("status_zen_enter") : L10n.str("status_zen_exit"))
    }

    func showStatus(_ message: String) {
        statusMessage = message
        statusTask?.cancel()
        statusTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self?.statusMessage = nil
            }
        }
    }
}
