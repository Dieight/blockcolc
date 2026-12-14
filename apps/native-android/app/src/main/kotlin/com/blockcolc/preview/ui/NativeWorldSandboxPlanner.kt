package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.RoadNode
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.domain.TerrainStamp
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.world.BoardPlot
import com.blockcolc.preview.world.PlannerOverlaySpec
import com.blockcolc.preview.world.SandboxTool
import com.blockcolc.preview.world.SettlementBoard
import com.blockcolc.world.generation.RoadCell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot

internal val LocalOpenSandboxPlanner = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Computes quarter-turns (0..3) so a building's entrance faces the nearest road cell. */
internal fun computeFaceRoadTurns(x: Int, z: Int, roads: List<RoadCell>, fallback: Int = 0): Int {
    if (roads.isEmpty()) return fallback.mod(4)
    val nearest = roads.minByOrNull { cell ->
        val dx = cell.x - x
        val dz = cell.z - z
        dx * dx + dz * dz
    } ?: return fallback.mod(4)
    val dx = nearest.x - x
    val dz = nearest.z - z
    if (dx == 0 && dz == 0) return fallback.mod(4)
    return if (abs(dx) > abs(dz)) {
        if (dx >= 0) 1 else 3
    } else {
        if (dz >= 0) 0 else 2
    }
}

internal sealed interface SandboxHint {
    fun render(ui: NativeUi): String

    data class Copy(val key: String, val args: List<Any> = emptyList()) : SandboxHint {
        override fun render(ui: NativeUi): String =
            ui.text(key, *args.map { if (it is SandboxHint) it.render(ui) else it }.toTypedArray())
    }

    // User-written titles are intentionally not passed through the copy catalog.
    data class Title(val value: String) : SandboxHint {
        override fun render(ui: NativeUi): String = value
    }
}

private fun sandboxCopy(key: String, vararg args: Any): SandboxHint = SandboxHint.Copy(key, args.toList())

private fun sandboxPresetLabel(preset: String) = when (preset) {
    "waterfront" -> "沿水"
    "courtyard" -> "庭院"
    else -> "螺旋"
}

@Stable
internal class WorldSandboxState {
    var open by mutableStateOf(false)
        private set
    var panMode by mutableStateOf(false)
    var tool by mutableStateOf(SandboxTool.BUILDING)
    var originalPlan by mutableStateOf(SettlementPlan())
        private set
    var draftPlan by mutableStateOf(SettlementPlan())
        private set
    var undoStack by mutableStateOf<List<SettlementPlan>>(emptyList())
        private set
    var history by mutableStateOf<SettlementHistory?>(null)
    var board by mutableStateOf<SettlementBoard?>(null)
    var selectedPlotIndex by mutableStateOf<Long?>(null)
    var cursorX by mutableIntStateOf(0)
    var cursorZ by mutableIntStateOf(0)
    var turns by mutableIntStateOf(0)
    var elevation by mutableIntStateOf(0)
    var cursorValid by mutableStateOf(true)
    var lotSize by mutableIntStateOf(21)
    var lotKind by mutableStateOf("any")
    var roadPrimaryMode by mutableStateOf(true)
    var roadNodeKind by mutableStateOf("plaza")
    var brushKind by mutableStateOf("raise")
    var brushRadius by mutableIntStateOf(8)
    var brushMaterial by mutableStateOf("grass")
    var brushPolyline by mutableStateOf(false)
    var brushPoints by mutableStateOf<List<Pair<Int, Int>>>(emptyList())
    var statusHint by mutableStateOf<SandboxHint?>(null)

    val dirty: Boolean get() = draftPlan != originalPlan
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    fun begin() {
        open = true
        panMode = false
        tool = SandboxTool.BUILDING
        undoStack = emptyList()
        brushPoints = emptyList()
        statusHint = null
        history = null
        board = null
    }

    fun close() {
        open = false
        panMode = false
        undoStack = emptyList()
        brushPoints = emptyList()
        statusHint = null
        history = null
        board = null
    }

    fun adoptHistory(book: SettlementHistory, initialBoard: SettlementBoard) {
        if (history == null) {
            originalPlan = book.plan
            draftPlan = book.plan
            undoStack = emptyList()
        }
        history = book
        board = initialBoard
        val first = selectedPlotIndex?.let { idx -> initialBoard.plots.find { it.plot.index == idx } }
            ?: initialBoard.plots.firstOrNull()
        if (first != null) {
            selectPlot(first)
        } else {
            selectedPlotIndex = null
            tool = SandboxTool.LOT
            cursorX = initialBoard.junction.x
            cursorZ = initialBoard.junction.z
        }
    }

    fun selectPlot(plot: BoardPlot) {
        selectedPlotIndex = plot.plot.index
        cursorX = plot.x
        cursorZ = plot.z
        turns = plot.turns
        elevation = draftPlan.sites[plot.plot.index]?.elevation ?: 0
        cursorValid = true
    }

    fun applyDraft(next: SettlementPlan, hint: SandboxHint? = null) {
        if (next == draftPlan) {
            if (hint != null) statusHint = hint
            return
        }
        undoStack = (undoStack + draftPlan).takeLast(32)
        draftPlan = next
        statusHint = hint
    }

    fun undo() {
        val previous = undoStack.lastOrNull() ?: return
        undoStack = undoStack.dropLast(1)
        draftPlan = previous
        brushPoints = emptyList()
        statusHint = sandboxCopy("已撤销上一步")
    }

    fun selectedPlot(): BoardPlot? = selectedPlotIndex?.let { idx -> board?.plots?.find { it.plot.index == idx } }

    fun overlaySpec(): PlannerOverlaySpec? {
        if (!open) return null
        val currentBoard = board
        val house = selectedPlot()
        val swap = tool == SandboxTool.BUILDING && house != null && (turns - house.turns).mod(2) != 0
        val w = when (tool) {
            SandboxTool.BUILDING -> (if (swap) house?.depth else house?.width) ?: 13.0
            SandboxTool.LOT -> lotSize.toDouble()
            SandboxTool.ROAD -> 5.0
            SandboxTool.TERRAIN -> brushRadius * 2.0
        }
        val d = when (tool) {
            SandboxTool.BUILDING -> (if (swap) house?.width else house?.depth) ?: 13.0
            else -> w
        }
        return PlannerOverlaySpec(
            tool = tool,
            cursorX = cursorX,
            cursorZ = cursorZ,
            width = w,
            depth = d,
            turns = turns,
            elevation = if (tool == SandboxTool.BUILDING) elevation else 0,
            valid = cursorValid,
            brushKind = brushKind,
            brushRadius = brushRadius,
            brushMaterial = if (brushKind == "paint") brushMaterial else null,
            brushPoints = brushPoints,
            lots = draftPlan.lots,
            roadNodes = draftPlan.roadNodes,
            plaza = draftPlan.plaza ?: currentBoard?.junction?.let { it.x to it.z },
        )
    }

    fun handleWorldTap(gx: Int, gz: Int, hitBuildingId: String?) {
        val currentBoard = board ?: return
        val x = gx.coerceIn(-112, 112)
        val z = gz.coerceIn(-112, 112)
        cursorX = x
        cursorZ = z
        when (tool) {
            SandboxTool.BUILDING -> {
                if (hitBuildingId != null) {
                    val picked = currentBoard.plots.find { it.plot.buildingId == hitBuildingId }
                    if (picked != null) {
                        selectPlot(picked)
                        statusHint = picked.plot.title.takeIf { it.isNotBlank() }?.let { SandboxHint.Title(it) }
                            ?: sandboxCopy("已选中建筑")
                        return
                    }
                }
                val plot = selectedPlot()
                if (plot == null) {
                    statusHint = sandboxCopy("请先选择一栋建筑")
                    cursorValid = false
                    return
                }
                val snappedLot = draftPlan.lots.firstOrNull { abs(x - it.x) <= it.size / 2 && abs(z - it.z) <= it.size / 2 }
                val targetX = snappedLot?.x ?: x
                val targetZ = snappedLot?.z ?: z
                cursorX = targetX
                cursorZ = targetZ
                val site = PlotSite(targetX, targetZ, turns, elevation)
                if (currentBoard.canPlace(plot, site)) {
                    cursorValid = true
                    applyDraft(draftPlan.place(plot.plot.index, site, plot.plot.kind), sandboxCopy("已移动至 ({0}, {1})", targetX, targetZ))
                } else {
                    cursorValid = false
                    statusHint = sandboxCopy("该位置与建筑或道路冲突")
                }
            }
            SandboxTool.LOT -> {
                val existing = draftPlan.lots.firstOrNull { abs(x - it.x) <= maxOf(4, it.size / 2) && abs(z - it.z) <= maxOf(4, it.size / 2) }
                if (existing != null) {
                    cursorValid = true
                    applyDraft(draftPlan.copy(lots = draftPlan.lots - existing), sandboxCopy("已移除预留地"))
                } else if (draftPlan.lots.size >= 24) {
                    cursorValid = false
                    statusHint = sandboxCopy("最多保留 24 块预留地")
                } else if (currentBoard.free(x, z, lotSize.toDouble(), lotSize.toDouble())) {
                    cursorValid = true
                    applyDraft(draftPlan.copy(lots = draftPlan.lots + ReservedLot(x, z, lotSize, lotKind, "")), sandboxCopy("已预留 {0}×{0} 地块", lotSize))
                } else {
                    cursorValid = false
                    statusHint = sandboxCopy("空地不足，请换一处")
                }
            }
            SandboxTool.ROAD -> {
                if (roadPrimaryMode) {
                    if (currentBoard.free(x, z, 5.0, 5.0, hub = true)) {
                        cursorValid = true
                        applyDraft(draftPlan.copy(plaza = x to z), sandboxCopy("主广场已移至 ({0}, {1})", x, z))
                    } else {
                        cursorValid = false
                        statusHint = sandboxCopy("广场不能与建筑重叠")
                    }
                } else {
                    val existing = draftPlan.roadNodes.firstOrNull { hypot((it.x - x).toDouble(), (it.z - z).toDouble()) <= 5.0 }
                    if (existing != null) {
                        cursorValid = true
                        applyDraft(draftPlan.copy(roadNodes = draftPlan.roadNodes - existing), sandboxCopy("已移除道路节点"))
                    } else if (draftPlan.roadNodes.size >= 6) {
                        cursorValid = false
                        statusHint = sandboxCopy("最多添加 6 个分支道路节点")
                    } else if (draftPlan.roadNodes.any { it.x == x && it.z == z }) {
                        cursorValid = false
                        statusHint = sandboxCopy("此处已有节点")
                    } else if (currentBoard.free(x, z, 5.0, 5.0, hub = true)) {
                        cursorValid = true
                        val label = if (roadNodeKind == "plaza") "次级广场" else "道路路口"
                        applyDraft(draftPlan.copy(roadNodes = draftPlan.roadNodes + RoadNode(x, z, roadNodeKind)), sandboxCopy("已添加{0}", sandboxCopy(label)))
                    } else {
                        cursorValid = false
                        statusHint = sandboxCopy("节点位置被建筑占用")
                    }
                }
            }
            SandboxTool.TERRAIN -> {
                cursorValid = true
                if (brushPolyline) {
                    if (brushPoints.size >= 6) {
                        statusHint = sandboxCopy("折线最多 6 个控制点，请点应用")
                    } else {
                        brushPoints = brushPoints + (x to z)
                        statusHint = sandboxCopy("已标记第 {0} 个河道/地貌点", brushPoints.size)
                    }
                } else {
                    commitTerrainStamp(x, z, emptyList())
                }
            }
        }
    }

    fun commitPolylineBrush() {
        if (brushPoints.size < 2) {
            statusHint = sandboxCopy("请至少在地面点选 2 个点")
            return
        }
        val first = brushPoints.first()
        commitTerrainStamp(first.first, first.second, brushPoints)
        brushPoints = emptyList()
    }

    private fun commitTerrainStamp(x: Int, z: Int, points: List<Pair<Int, Int>>) {
        if (draftPlan.terrainEdits.size >= 32) {
            statusHint = sandboxCopy("地形改造已达上限 (32)")
            return
        }
        val delta = when (brushKind) {
            "raise" -> 4
            "lower" -> -3
            "water" -> -3
            else -> 0
        }
        val mat = if (brushKind == "paint") brushMaterial else null
        val stamp = TerrainStamp(brushKind, x, z, brushRadius.coerceIn(2, 28), delta, mat, points)
        val kindName = when (brushKind) {
            "raise" -> "堆高地势"
            "lower" -> "挖掘洼地"
            "flatten" -> "整平坡面"
            "water" -> "引水成池"
            "paint" -> "涂装地表"
            else -> "清理植被"
        }
        applyDraft(draftPlan.copy(terrainEdits = draftPlan.terrainEdits + stamp), sandboxCopy("已应用：{0}", sandboxCopy(kindName)))
    }

    fun updateSelectedBuildingSite(newTurns: Int = turns, newElevation: Int = elevation, hint: SandboxHint? = null) {
        val plot = selectedPlot() ?: return
        val currentBoard = board ?: return
        val cleanTurns = newTurns.mod(4)
        val cleanElevation = newElevation.coerceIn(-2, 8)
        turns = cleanTurns
        elevation = cleanElevation
        val site = PlotSite(plot.x, plot.z, cleanTurns, cleanElevation)
        if (currentBoard.canPlace(plot, site)) {
            cursorValid = true
            applyDraft(draftPlan.place(plot.plot.index, site, plot.plot.kind), hint)
        } else {
            cursorValid = false
            statusHint = sandboxCopy("旋转后与周边冲突")
        }
    }

    fun stepBuilding(delta: Int) {
        val plots = board?.plots.orEmpty()
        if (plots.isEmpty()) return
        val idx = plots.indexOfFirst { it.plot.index == selectedPlotIndex }.let { if (it < 0) 0 else it }
        val next = plots[(idx + delta).mod(plots.size)]
        selectPlot(next)
        statusHint = next.plot.title.takeIf { it.isNotBlank() }?.let { SandboxHint.Title(it) }
            ?: sandboxCopy("建筑 #{0}", next.plot.index + 1)
    }
}

@Composable
internal fun BoxScope.NativeWorldSandboxOverlay(
    state: WorldSandboxState,
    s: WorkspaceUiState,
    actions: WorkspaceActions,
    onOpen2D: () -> Unit,
) {
    if (!state.open) return
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val reader = LocalSettlementReader.current
    val dark = colors.surface.luminance() < 0.5f
    val save = rememberNativeRequest(s) { state.close() }
    val chromeBg = if (dark) Color(0xDC111715) else Color(0xE8F7F6F2)
    val chromeBorder = if (dark) Color(0x45FFFFFF) else colors.outlineVariant
    val primaryInk = if (dark) Color(0xFFF4F6F4) else colors.onSurface
    val mutedInk = if (dark) Color(0xB8DCE3DF) else colors.onSurfaceVariant

    BackHandler(enabled = !save.busy) { state.close() }

    // Load settlement history once on entry
    LaunchedEffect(state.open, s.generation, s.roomContext) {
        if (!state.open || reader == null) return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.Default) {
                val book = reader.read(false)
                val initialBoard = SettlementBoard.build(book, s.blueprints, book.plan) { !isActive }
                book to initialBoard
            }
        }.onSuccess { (book, initialBoard) ->
            state.adoptHistory(book, initialBoard)
        }
    }

    // Recompute settlement board asynchronously whenever draftPlan changes
    val book = state.history
    LaunchedEffect(book, state.draftPlan, s.blueprints) {
        if (!state.open || book == null) return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.Default) {
                SettlementBoard.build(book, s.blueprints, state.draftPlan) { !isActive }
            }
        }.onSuccess { updated ->
            state.board = updated
            val current = state.selectedPlotIndex?.let { idx -> updated.plots.find { it.plot.index == idx } }
            if (current != null && state.tool == SandboxTool.BUILDING) {
                state.cursorX = current.x
                state.cursorZ = current.z
                state.turns = current.turns
                state.elevation = state.draftPlan.sites[current.plot.index]?.elevation ?: 0
            }
        }
    }

    val safeTop = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val safeBottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    // Top slim architectural bar
    Row(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .windowInsetsPadding(safeTop)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .background(chromeBg)
            .border(1.dp, chromeBorder)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("world-sandbox-topbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                ui.text("3D 聚落沙盘"),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = primaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.statusHint?.render(ui) ?: "X ${state.cursorX}  Z ${state.cursorZ} · " + ui.text(if (state.panMode) "单指平移地面" else "单指旋转视角"),
                style = MaterialTheme.typography.labelSmall,
                color = if (state.cursorValid) mutedInk else colors.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SandboxChip(
            label = ui.text(if (state.panMode) "平移" else "旋转"),
            selected = state.panMode,
            dark = dark,
        ) {
            NativeTactileAudio.tick(context, 1140f)
            state.panMode = !state.panMode
        }
        SandboxChip(label = "2D", selected = false, dark = dark) {
            NativeTactileAudio.tick(context, 1100f)
            state.close()
            onOpen2D()
        }
        if (state.canUndo) {
            SandboxChip(label = ui.text("撤销"), selected = false, dark = dark) {
                NativeTactileAudio.tick(context, 1020f)
                state.undo()
            }
        }
        SandboxChip(label = ui.text("取消"), selected = false, dark = dark, enabled = !save.busy) {
            NativeTactileAudio.tick(context, 960f)
            state.close()
        }
        SandboxChip(
            label = if (save.busy) "..." else ui.text("保存"),
            selected = true,
            dark = dark,
            enabled = !save.busy && state.dirty,
        ) {
            NativeTactileAudio.tick(context, 1260f)
            save.submit { actions.dispatch(WorkspaceMutation.PlanVillage(state.originalPlan, state.draftPlan), it) }
        }
    }

    // Bottom compact dock (< 30% viewport height)
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .windowInsetsPadding(safeBottom)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .widthIn(max = 640.dp)
            .background(chromeBg)
            .border(1.dp, chromeBorder)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("world-sandbox-dock"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NativeRequestError(save)
        Text(
            cloudText("沙盒包含在本地备份中；跨设备查看新版规划需更新方块钟。", "Local backups include the sandbox. Update Blockcolc on other devices to view the new layout."),
            style = MaterialTheme.typography.labelSmall,
            color = mutedInk,
        )
        if (state.board == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                NativeBusy(Modifier.size(22.dp))
            }
        } else {
            // Tool tabs row
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tabs = listOf(
                    SandboxTool.BUILDING to ui.text("建筑"),
                    SandboxTool.LOT to ui.text("预留地"),
                    SandboxTool.ROAD to ui.text("道路"),
                    SandboxTool.TERRAIN to ui.text("地形"),
                )
                for ((tab, label) in tabs) {
                    SandboxTabButton(
                        label = label,
                        selected = state.tool == tab,
                        dark = dark,
                        modifier = Modifier.weight(1f),
                    ) {
                        NativeTactileAudio.tick(context, 1140f)
                        state.tool = tab
                        state.brushPoints = emptyList()
                        state.cursorValid = true
                        state.statusHint = when (tab) {
                            SandboxTool.BUILDING -> sandboxCopy("点建筑选中，点地面移动")
                            SandboxTool.LOT -> sandboxCopy("点空地预留，点已有地块移除")
                            SandboxTool.ROAD -> sandboxCopy("点地面放置或移除道路节点")
                            SandboxTool.TERRAIN -> sandboxCopy("点地面实时塑造地貌与水体")
                        }
                    }
                }
            }

            // Contextual controls row (compact single scrollable strip)
            when (state.tool) {
                SandboxTool.BUILDING -> {
                    val plot = state.selectedPlot()
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if ((state.board?.plots?.size ?: 0) > 1) {
                            SandboxChip("‹", false, dark) { state.stepBuilding(-1) }
                            Text(
                                plot?.plot?.title?.ifBlank { "#${plot.plot.index + 1}" } ?: ui.text("无建筑"),
                                style = MaterialTheme.typography.labelMedium,
                                color = primaryInk,
                                maxLines = 1,
                                modifier = Modifier.widthIn(max = 110.dp),
                                overflow = TextOverflow.Ellipsis,
                            )
                            SandboxChip("›", false, dark) { state.stepBuilding(1) }
                        }
                        SandboxChip("${state.turns * 90}°", false, dark, enabled = plot != null) {
                            NativeTactileAudio.tick(context, 1120f)
                            state.updateSelectedBuildingSite(newTurns = (state.turns + 1) % 4, hint = sandboxCopy("已旋转 90°"))
                        }
                        SandboxChip(ui.text("面向道路"), false, dark, enabled = plot != null && !state.board?.roads.isNullOrEmpty()) {
                            NativeTactileAudio.tick(context, 1200f)
                            val target = computeFaceRoadTurns(plot!!.x, plot.z, state.board!!.roads, state.turns)
                            state.updateSelectedBuildingSite(newTurns = target, hint = sandboxCopy("已面向最近道路"))
                        }
                        SandboxChip(ui.text("台−"), false, dark, enabled = plot != null && state.elevation > -2) {
                            NativeTactileAudio.tick(context, 1040f)
                            state.updateSelectedBuildingSite(newElevation = state.elevation - 1, hint = sandboxCopy("高台 {0}", state.elevation - 1))
                        }
                        Text(
                            "H ${if (state.elevation >= 0) "+${state.elevation}" else "${state.elevation}"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary,
                        )
                        SandboxChip(ui.text("台+"), false, dark, enabled = plot != null && state.elevation < 8) {
                            NativeTactileAudio.tick(context, 1180f)
                            state.updateSelectedBuildingSite(newElevation = state.elevation + 1, hint = sandboxCopy("高台 {0}", "+${state.elevation + 1}"))
                        }
                        val preset = state.draftPlan.layoutPreset ?: "spiral"
                        val nextPreset = when (preset) {
                            "spiral" -> "waterfront"
                            "waterfront" -> "courtyard"
                            else -> "spiral"
                        }
                        val presetLabel = sandboxPresetLabel(preset)
                        SandboxChip(ui.text("布局：{0}", ui.text(presetLabel)), preset != "spiral", dark) {
                            NativeTactileAudio.tick(context, 1160f)
                            state.applyDraft(
                                state.draftPlan.copy(layoutPreset = if (nextPreset == "spiral") null else nextPreset),
                                sandboxCopy("已切换布局：{0}", sandboxCopy(sandboxPresetLabel(nextPreset))),
                            )
                        }
                        if (plot != null && plot.plot.index in state.draftPlan.sites) {
                            SandboxChip(ui.text("自动选址"), false, dark) {
                                state.applyDraft(state.draftPlan.copy(sites = state.draftPlan.sites - plot.plot.index), sandboxCopy("已恢复自动选址"))
                            }
                        }
                    }
                }
                SandboxTool.LOT -> {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (sz in listOf(13, 21, 33, 49)) {
                            SandboxChip("${sz}×${sz}", state.lotSize == sz, dark) { state.lotSize = sz }
                        }
                        for ((k, label) in listOf("any" to "不限", "finite" to "普通", "habit" to "习惯")) {
                            SandboxChip(ui.text(label), state.lotKind == k, dark) { state.lotKind = k }
                        }
                        if (state.draftPlan.lots.isNotEmpty()) {
                            SandboxChip(ui.text("清空（{0}）", state.draftPlan.lots.size), false, dark) {
                                state.applyDraft(state.draftPlan.copy(lots = emptyList()), sandboxCopy("已清空预留地"))
                            }
                        }
                    }
                }
                SandboxTool.ROAD -> {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SandboxChip(ui.text("主广场"), state.roadPrimaryMode, dark) { state.roadPrimaryMode = true }
                        SandboxChip(ui.text("分支（{0}/6）", state.draftPlan.roadNodes.size), !state.roadPrimaryMode, dark) { state.roadPrimaryMode = false }
                        if (!state.roadPrimaryMode) {
                            SandboxChip(
                                ui.text(if (state.roadNodeKind == "plaza") "型：广场" else "型：路口"),
                                false,
                                dark,
                            ) {
                                state.roadNodeKind = if (state.roadNodeKind == "plaza") "junction" else "plaza"
                            }
                        }
                        val style = state.draftPlan.roadStyle ?: "cobble"
                        for ((wire, label) in listOf("cobble" to "鹅卵石", "dirt" to "夯土", "boardwalk" to "栈道", "slate" to "青石")) {
                            SandboxChip(ui.text(label), style == wire, dark) {
                                NativeTactileAudio.tick(context, 1140f)
                                state.applyDraft(
                                    state.draftPlan.copy(roadStyle = if (wire == "cobble") null else wire),
                                    sandboxCopy("路面已切换：{0}", sandboxCopy(label)),
                                )
                            }
                        }
                        if (state.draftPlan.plaza != null || state.draftPlan.roadNodes.isNotEmpty()) {
                            SandboxChip(ui.text("重置路网"), false, dark) {
                                state.applyDraft(state.draftPlan.copy(plaza = null, roadNodes = emptyList()), sandboxCopy("已恢复自动路网"))
                            }
                        }
                    }
                }
                SandboxTool.TERRAIN -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for ((k, label) in listOf(
                                "raise" to "堆高",
                                "lower" to "挖洼",
                                "flatten" to "整平",
                                "water" to "引水",
                                "paint" to "涂装",
                                "clear" to "清树",
                            )) {
                                SandboxChip(ui.text(label), state.brushKind == k, dark) {
                                    NativeTactileAudio.tick(context, 1140f)
                                    state.brushKind = k
                                }
                            }
                            SandboxChip(
                                if (state.brushPolyline) ui.text("折线（{0}）", state.brushPoints.size) else ui.text("单点"),
                                state.brushPolyline,
                                dark,
                            ) {
                                state.brushPolyline = !state.brushPolyline
                                state.brushPoints = emptyList()
                            }
                            if (state.brushPolyline && state.brushPoints.size >= 2) {
                                SandboxChip(ui.text("应用折线"), true, dark) { state.commitPolylineBrush() }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for ((r, label) in listOf(4 to "小", 8 to "中", 14 to "大", 20 to "广")) {
                                SandboxChip(ui.text("半径：{0}", ui.text(label)), state.brushRadius == r, dark) { state.brushRadius = r }
                            }
                            if (state.brushKind == "paint") {
                                for ((m, label) in listOf(
                                    "grass" to "草", "stone" to "石", "sand" to "沙",
                                    "snow" to "雪", "terracotta" to "陶", "dirt" to "土",
                                )) {
                                    SandboxChip(ui.text(label), state.brushMaterial == m, dark) { state.brushMaterial = m }
                                }
                            }
                            if (state.draftPlan.terrainEdits.isNotEmpty()) {
                                SandboxChip(ui.text("还原地形（{0}）", state.draftPlan.terrainEdits.size), false, dark) {
                                    state.applyDraft(state.draftPlan.copy(terrainEdits = emptyList()), sandboxCopy("已还原自然地形"))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SandboxTabButton(
    label: String,
    selected: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bg = when {
        selected -> colors.primary
        dark -> Color(0x22FFFFFF)
        else -> colors.surfaceVariant.copy(alpha = 0.72f)
    }
    val fg = when {
        selected -> colors.onPrimary
        dark -> Color(0xFFF0F4F1)
        else -> colors.onSurface
    }
    Box(
        modifier
            .height(34.dp)
            .background(bg)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.6f))
            .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

@Composable
private fun SandboxChip(
    label: String,
    selected: Boolean,
    dark: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.42f
    val bg = when {
        selected -> colors.primary.copy(alpha = alpha)
        dark -> Color(0x24FFFFFF).copy(alpha = 0.14f * alpha)
        else -> colors.surfaceVariant.copy(alpha = 0.78f * alpha)
    }
    val fg = when {
        selected -> colors.onPrimary.copy(alpha = alpha)
        dark -> Color(0xFFF0F4F1).copy(alpha = alpha)
        else -> colors.onSurface.copy(alpha = alpha)
    }
    Box(
        Modifier
            .height(32.dp)
            .background(bg)
            .border(1.dp, (if (selected) colors.primary else colors.outlineVariant).copy(alpha = 0.75f * alpha))
            .clickable(enabled = enabled, role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}
