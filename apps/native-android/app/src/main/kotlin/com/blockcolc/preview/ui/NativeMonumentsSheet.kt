package com.blockcolc.preview.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.BuildingArchive
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.presentation.WorkspaceProjection
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintPreview
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private data class MonumentEntry(
    val archive: BuildingArchive,
    val ordinal: Int,
    val completedDate: LocalDate?,
    val groupKey: String,
    val blueprintId: String?,
    val blueprintItem: NativeBlueprintItem?,
    val blueprintTitle: String?,
)

/** Monument Timeline Stele Forest: chronological vertical pixel axis grouping
 * finished buildings by completion month, with expandable 3D Filament preview,
 * architectural spec grid, subtask proportion ribbon, and settlement jump. */
@Composable internal fun NativeMonumentsSheet(
    open: Boolean,
    first: String,
    last: String,
    s: WorkspaceUiState,
    workspace: WorkspaceProjection,
    runtime: WorkspaceActions,
    onClose: () -> Unit,
    onViewMonument: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val zone = remember(workspace.settings.timeZone) {
        runCatching { ZoneId.of(workspace.settings.timeZone) }.getOrDefault(ZoneId.systemDefault())
    }
    val canJumpToSettlement = s.preferences.worldDisplayMode != "single"
    var inAlbum by rememberSaveable { mutableStateOf(false) }
    var replayId by rememberSaveable { mutableStateOf<String?>(null) }
    var replayDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingArchive by remember { mutableStateOf<BuildingArchive?>(null) }
    val listScroll = rememberScrollState()
    val albumScroll = rememberScrollState()

    NativeSheet(
        model = Unit.takeIf { open },
        title = { ui.text("纪念建筑") },
        onClose = onClose,
        blurBackground = false,
        initiallyExpanded = true,
        contentSpacing = 0.dp,
        contentScroll = if (inAlbum) albumScroll else listScroll,
        onHidden = {
            inAlbum = false
            replayId = null
            replayDay = null
        },
    ) {
        val archives = workspace.memories.archives
        var filter by rememberSaveable { mutableStateOf("all") }
        var expandedId by rememberNativePageState<String?>("statistics/archive/expanded") { null }

        var revealId by rememberSaveable { mutableStateOf<String?>(null) }
        NativeSegments(
            listOf(false to ui.text("落成档案"), true to ui.text("聚落时光机")),
            inAlbum,
            { next ->
                if (next != inAlbum) {
                    replayId = null
                    replayDay = null
                    inAlbum = next
                }
            },
        )
        Spacer(Modifier.height(12.dp))
        if (inAlbum) {
            LaunchedEffect(replayId) { albumScroll.scrollTo(0) }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NativeTimeMachine(s, first, last, replayId, replayDay, archives) { archive ->
                    val kind = if (archive.cycleNumber == null) "finite" else "habit"
                    if (filter != "all" && filter != kind) filter = "all"
                    expandedId = archive.id
                    revealId = archive.id
                    inAlbum = false
                }
            }
            return@NativeSheet
        }

        val duration = com.blockcolc.preview.LocalDurationConstruction.current
        if (duration != null) {
            NativeDurationMonuments(duration, s, if (!canJumpToSettlement) null else { id ->
                onClose()
                onViewMonument(id)
            })
        }
        if (archives.isEmpty()) {
            if (duration == null) EmptyMonumentsStele()
        } else {
            val buildingById = remember(workspace.memories.buildings) {
                workspace.memories.buildings.associateBy { it.id }
            }
            val allEntries = remember(archives, buildingById, s.blueprints, s.blueprintNames, zone) {
                fun parseDate(raw: String?): LocalDate? = raw?.let { value ->
                    runCatching {
                        if (value.length > 10) Instant.parse(value).atZone(zone).toLocalDate()
                        else LocalDate.parse(value)
                    }.getOrNull()
                }
                val indexed = archives.mapIndexed { idx, archive ->
                    val date = parseDate(archive.completedAt)
                    Triple(idx, archive, date)
                }
                // Assign permanent build ordinal chronologically (oldest = 1, newest = N)
                val chronological = indexed.sortedWith(
                    compareBy<Triple<Int, BuildingArchive, LocalDate?>> { it.third == null }
                        .thenBy { it.third }
                        .thenBy { it.second.completedAt ?: "" }
                        .thenBy { it.first },
                )
                val ordinalById = chronological.mapIndexed { i, item -> item.second.id to (i + 1) }.toMap()
                // Display newest first along the vertical milestone timeline
                indexed.sortedWith(
                    compareBy<Triple<Int, BuildingArchive, LocalDate?>> { it.third == null }
                        .thenByDescending { it.third }
                        .thenByDescending { it.second.completedAt ?: "" }
                        .thenByDescending { it.first },
                ).map { (_, archive, date) ->
                    val bpId = buildingById[archive.id]?.blueprint
                    val item = s.blueprints.resolveForBuilding(archive.id, bpId)
                    val bpTitle = item?.let { if (it.localized) ui.text(it.displayName) else it.displayName }
                        ?: bpId?.let { s.blueprintNames[it] ?: it }
                    val key = date?.let { String.format(Locale.ROOT, "%04d-%02d", it.year, it.monthValue) } ?: "unknown"
                    MonumentEntry(
                        archive = archive,
                        ordinal = ordinalById[archive.id] ?: 1,
                        completedDate = date,
                        groupKey = key,
                        blueprintId = bpId,
                        blueprintItem = item,
                        blueprintTitle = bpTitle,
                    )
                }
            }

            val totalDurationMs = remember(archives) { archives.sumOf { it.durationMs } }
            val totalRounds = remember(archives) { archives.sumOf { it.rounds } }
            val hasFinite = remember(archives) { archives.any { it.cycleNumber == null } }
            val hasHabit = remember(archives) { archives.any { it.cycleNumber != null } }

            // 1. Monument Collection Summary Strip
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp)
                    .height(IntrinsicSize.Min)
                    .testTag("monuments-summary-strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(0.85f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${archives.size}",
                            style = MaterialTheme.typography.headlineLarge,
                            color = colors.primary,
                            maxLines = 1,
                        )
                        NativeText(ui.text("座"), NativeTextRole.CAPTION, Modifier.padding(bottom = 4.dp), color = colors.onSurfaceVariant)
                    }
                    NativeText(ui.text("已落成"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 4.dp).background(colors.outlineVariant))
                Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NativeText(formatDuration(totalDurationMs), NativeTextRole.TITLE, accent = true, maxLines = 1)
                    NativeText(ui.text("封存总时长"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 4.dp).background(colors.outlineVariant))
                Column(Modifier.weight(0.85f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    NativeText(ui.rounds(totalRounds), NativeTextRole.TITLE, accent = true, maxLines = 1)
                    NativeText(ui.text("总轮次"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                }
            }

            if (hasFinite && hasHabit) {
                NativeSegments(
                    listOf("all" to ui.text("全部"), "finite" to ui.text("大型任务"), "habit" to ui.text("习惯建筑")),
                    filter,
                    { filter = it },
                )
                Spacer(Modifier.height(14.dp))
            } else {
                NativeSeparator()
                Spacer(Modifier.height(12.dp))
            }

            val activeFilter = if (hasFinite && hasHabit) filter else "all"
            val visible = remember(allEntries, activeFilter) {
                allEntries.filter {
                    when (activeFilter) {
                        "finite" -> it.archive.cycleNumber == null
                        "habit" -> it.archive.cycleNumber != null
                        else -> true
                    }
                }
            }

            // 2. Vertical Pixel Stele Timeline grouped by Year · Month
            val grouped = remember(visible) {
                val out = LinkedHashMap<String, MutableList<MonumentEntry>>()
                for (entry in visible) out.getOrPut(entry.groupKey) { ArrayList() }.add(entry)
                out.entries.toList()
            }

            Column(Modifier.fillMaxWidth().testTag("monuments-timeline")) {
                grouped.forEachIndexed { groupIdx, (key, entries) ->
                    val groupLabel = formatMonthGroup(key, entries.first().completedDate, ui)
                    val isLastGroup = groupIdx == grouped.lastIndex

                    // Month Milestone Header on Timeline Axis
                    Row(
                        Modifier.fillMaxWidth().padding(top = if (groupIdx == 0) 0.dp else 10.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(24.dp).height(18.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                if (groupIdx > 0) {
                                    drawLine(colors.outlineVariant, Offset(cx, 0f), Offset(cx, cy - 4.dp.toPx()), 1.dp.toPx())
                                }
                                drawLine(colors.outlineVariant, Offset(cx, cy + 4.dp.toPx()), Offset(cx, size.height), 1.dp.toPx())
                                val sq = 5.dp.toPx()
                                drawRect(colors.primary, Offset(cx - sq / 2f, cy - sq / 2f), Size(sq, sq))
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        NativeText(groupLabel, NativeTextRole.CAPTION, color = colors.primary, accent = true, maxLines = 1)
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f).height(1.dp).background(colors.outlineVariant.copy(alpha = 0.72f)))
                    }

                    entries.forEachIndexed { entryIdx, entry ->
                        key(entry.archive.id) {
                            val isExpanded = expandedId == entry.archive.id
                            val isVeryLast = isLastGroup && entryIdx == entries.lastIndex
                            MonumentTimelineRow(
                                entry = entry,
                                journal = workspace.memories.journal,
                                expanded = isExpanded,
                                isLast = isVeryLast,
                                dark = dark,
                                timeZone = workspace.settings.timeZone,
                                canJumpToSettlement = canJumpToSettlement,
                                onToggle = {
                                    expandedId = if (isExpanded) null else entry.archive.id
                                },
                                reveal = revealId == entry.archive.id,
                                onRevealed = { revealId = null },
                                onReplay = {
                                    replayId = entry.archive.id
                                    replayDay = entry.completedDate?.toEpochDay()
                                    inAlbum = true
                                },
                                onViewInWorld = {
                                    onClose()
                                    onViewMonument(entry.archive.id)
                                },
                                canDelete = s.planId == null && !s.busy,
                                onDelete = { deletingArchive = entry.archive },
                            )
                        }
                    }
                }
            }
        }

        // Unallocated Legacy Effort Footer
        val unknown = workspace.memories.unallocated
        if (unknown.rounds > 0) {
            Spacer(Modifier.height(12.dp))
            NativeSeparator()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PixelGlyph("clock", Modifier.size(20.dp), colors.onSurfaceVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NativeText(ui.text("未分配的投入"), NativeTextRole.BODY)
                    NativeText(
                        listOfNotNull(
                            if (unknown.completed > 0) ui.text("{0} 个完成轮次", unknown.completed) else null,
                            if (unknown.interrupted > 0) ui.text("{0} 条中断记录", unknown.interrupted) else null,
                        ).joinToString(" · "),
                        NativeTextRole.CAPTION,
                        color = colors.onSurfaceVariant,
                    )
                    NativeText(formatDuration(unknown.durationMs), NativeTextRole.BODY)
                }
                NativeInfoAction(ui.text("未分配的投入"), ui.text("展示可追溯投入；旧记录单列，不估算分配。"))
            }
        }
    }
    NativeDeleteMonumentSheet(
        archive = deletingArchive,
        s = s,
        runtime = runtime,
        onClose = { deletingArchive = null },
    )
}

@Composable internal fun NativeDeleteMonumentSheet(
    archive: BuildingArchive?,
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    onClose: () -> Unit,
    onDeleted: () -> Unit = {},
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val deleteRequest = rememberNativeRequest(s) {
        onClose()
        onDeleted()
    }
    NativeSheet(archive, { ui.text("拆除纪念建筑") }, { if (!deleteRequest.busy) onClose() }, !deleteRequest.busy, blurBackground = false) { item ->
        var purgeHistory by rememberSaveable(item.id) { mutableStateOf(false) }
        val title = if (item.cycleNumber != null) ui.text("{0} · 第 {1} 座", item.title, item.cycleNumber) else item.title
        val preview = item.deletePreview
        NativeText(title, NativeTextRole.TITLE)
        val tierOneSelected = !purgeHistory
        val tierOneInteraction = remember { MutableInteractionSource() }
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("delete-monument-tier-building")
                .border(1.dp, if (tierOneSelected) colors.primary else colors.outlineVariant)
                .background(if (tierOneSelected) colors.surfaceVariant else colors.surface)
                .clickable(enabled = !deleteRequest.busy, role = Role.RadioButton, interactionSource = tierOneInteraction, indication = null) {
                    purgeHistory = false
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelGlyph(if (tierOneSelected) "check" else "cube", Modifier.size(16.dp), if (tierOneSelected) colors.primary else colors.onSurfaceVariant)
                NativeText(ui.text("仅拆除建筑"), NativeTextRole.BODY, Modifier.weight(1f), color = if (tierOneSelected) colors.primary else colors.onSurface)
                NativeText(ui.text("推荐"), NativeTextRole.CAPTION, color = colors.primary, accent = true)
            }
            NativeText(
                ui.text("从聚落、建筑记忆与碑林中移除此建筑；保留全部专注时长、热力图、统计、成就与奖励。"),
                NativeTextRole.CAPTION,
                color = colors.onSurfaceVariant,
            )
        }
        val tierTwoSelected = purgeHistory
        val tierTwoInteraction = remember { MutableInteractionSource() }
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("delete-monument-tier-purge")
                .border(1.dp, if (tierTwoSelected) colors.error else colors.outlineVariant)
                .background(if (tierTwoSelected) colors.errorContainer.copy(alpha = 0.25f) else colors.surface)
                .clickable(enabled = !deleteRequest.busy, role = Role.RadioButton, interactionSource = tierTwoInteraction, indication = null) {
                    purgeHistory = true
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelGlyph(if (tierTwoSelected) "check" else "trash", Modifier.size(16.dp), if (tierTwoSelected) colors.error else colors.onSurfaceVariant)
                NativeText(ui.text("连同专注记录一并清除"), NativeTextRole.BODY, Modifier.weight(1f), color = if (tierTwoSelected) colors.error else colors.onSurface)
            }
            val purgeLine = if (preview.exclusiveRounds > 0 || preview.exclusiveDurationMs > 0L) {
                ui.text("拆除建筑，并永久清除归属此建筑的 {0} 轮（约 {1}）专注记录。", preview.exclusiveRounds, formatDuration(preview.exclusiveDurationMs))
            } else {
                ui.text("拆除建筑，并清除归属此建筑的独占专注记录。")
            }
            NativeText(purgeLine, NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
            if (preview.sharedRetainedRounds > 0) {
                NativeText(
                    ui.text("另有 {0} 轮跨项目共享记录将保留，不影响其他建筑。", preview.sharedRetainedRounds),
                    NativeTextRole.CAPTION,
                    color = colors.onSurfaceVariant,
                )
            }
            if (preview.affectedRewards > 0) {
                NativeText(
                    ui.text("将同步撤回 {0} 项当日或节日奖励，相关成就也会按最新记录重算。", preview.affectedRewards),
                    NativeTextRole.CAPTION,
                    color = colors.error,
                )
            }
        }
        NativeText(
            ui.text("操作前会自动保存本地操作回滚备份，可随时在设置 → 本地备份中恢复。"),
            NativeTextRole.CAPTION,
            color = colors.onSurfaceVariant,
        )
        NativeRequestError(deleteRequest)
        val blocked = s.planId != null
        if (blocked) {
            NativeText(ui.text("请先结束当前计划后再拆除建筑。"), NativeTextRole.CAPTION, color = colors.error)
        }
        NativeAction(
            label = ui.text(if (purgeHistory) "确认彻底清除" else "确认拆除"),
            onClick = {
                deleteRequest.submit { req ->
                    runtime.dispatch(WorkspaceMutation.DeleteMonument(item.id, purgeHistory), req)
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("delete-monument-confirm"),
            pending = deleteRequest.busy,
            enabled = !blocked && !s.busy && !deleteRequest.busy,
            danger = true,
            icon = "trash",
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable private fun MonumentTimelineRow(
    entry: MonumentEntry,
    journal: List<com.blockcolc.presentation.ConstructionNote>,
    expanded: Boolean,
    isLast: Boolean,
    dark: Boolean,
    timeZone: String,
    canJumpToSettlement: Boolean,
    onToggle: () -> Unit,
    reveal: Boolean,
    onRevealed: () -> Unit,
    onReplay: () -> Unit,
    onViewInWorld: () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val archive = entry.archive
    val isHabit = archive.cycleNumber != null
    val title = if (isHabit) ui.text("{0} · 第 {1} 座", archive.title, archive.cycleNumber) else archive.title
    val dateLabel = entry.completedDate?.let { d ->
        if (ui.language == "en") "${d.monthValue}/${d.dayOfMonth}/${d.year}"
        else "${d.year}/${d.monthValue}/${d.dayOfMonth}"
    } ?: archive.completedAt?.let { formatArchiveDate(it, timeZone, ui.language) } ?: ui.text("未知")
    val roundsMeta = if (archive.expectedRounds != null) {
        ui.text("{0} / {1} 轮可追溯", archive.rounds, archive.expectedRounds)
    } else {
        ui.text("{0} 轮可追溯", archive.rounds)
    }
    val ribbonPalette = remember(dark) {
        if (dark) listOf(Color(0xff6fce96), Color(0xff52a87b), Color(0xff96d6b0), Color(0xff3c8561), Color(0xffb4e0c5))
        else listOf(Color(0xff256244), Color(0xff3e7e5e), Color(0xff5d997a), Color(0xff1b4b34), Color(0xff7fb298))
    }
    val interaction = remember { MutableInteractionSource() }
    val reduce = ui.reduceMotion
    val header = remember { BringIntoViewRequester() }
    LaunchedEffect(reveal) {
        if (reveal) {
            withFrameNanos {}
            header.bringIntoView()
            onRevealed()
        }
    }

    // Measure the plaque first, then lay the rail over its reserved gutter.
    // An expanded log adapts with BoxWithConstraints, which cannot be queried
    // for an intrinsic height.
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize()) {
            Canvas(Modifier.width(24.dp).fillMaxHeight()) {
                val cx = size.width / 2f
                val nodeY = 22.dp.toPx()
                val lineColor = if (expanded) colors.primary.copy(alpha = 0.65f) else colors.outlineVariant
                // Top connector line
                drawLine(colors.outlineVariant, Offset(cx, 0f), Offset(cx, nodeY - 6.dp.toPx()), 1.dp.toPx())
                // Bottom connector line
                if (!isLast) {
                    drawLine(lineColor, Offset(cx, nodeY + 6.dp.toPx()), Offset(cx, size.height), 1.dp.toPx())
                }
                // Stele Pixel Marker
                if (isHabit) {
                    // Stepped double-bar habit stele
                    val w = 10.dp.toPx()
                    val h = 3.dp.toPx()
                    val col = if (expanded) colors.primary else colors.primary.copy(alpha = 0.85f)
                    drawRect(col, Offset(cx - w / 2f, nodeY - h - 1.dp.toPx()), Size(w, h))
                    drawRect(col.copy(alpha = 0.65f), Offset(cx - w * 0.35f, nodeY + 1.dp.toPx()), Size(w * 0.7f, h))
                } else {
                    // Architectural plinth monument marker (framed hollow square + solid jewel core)
                    val outer = 10.dp.toPx()
                    val stroke = 1.5.dp.toPx()
                    val inner = 4.dp.toPx()
                    drawRect(
                        color = if (expanded) colors.primary else colors.onSurfaceVariant,
                        topLeft = Offset(cx - outer / 2f, nodeY - outer / 2f),
                        size = Size(outer, outer),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                    )
                    drawRect(
                        color = colors.primary,
                        topLeft = Offset(cx - inner / 2f, nodeY - inner / 2f),
                        size = Size(inner, inner),
                    )
                }
            }
        }

        // Right Monument Stele Plaque + Expandable 3D Monograph
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 32.dp, bottom = if (isLast) 4.dp else 16.dp)
                .border(
                    width = 1.dp,
                    color = if (expanded) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant,
                )
                .background(if (expanded) colors.surfaceVariant.copy(alpha = if (dark) 0.34f else 0.42f) else Color.Transparent),
        ) {
            // Clickable Plaque Header
            Column(
                Modifier
                    .bringIntoViewRequester(header)
                    .fillMaxWidth()
                    .clickable(role = Role.Button, interactionSource = interaction, indication = null, onClick = onToggle)
                    .nativePressMotion(interaction)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Ordinal + Completion Date + Blueprint Tag
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NativeText(
                        String.format(Locale.ROOT, "NO.%02d", entry.ordinal),
                        NativeTextRole.CAPTION,
                        color = colors.primary,
                        accent = true,
                        maxLines = 1,
                    )
                    NativeText("·", NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                    NativeText(dateLabel, NativeTextRole.CAPTION, color = colors.onSurfaceVariant, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    entry.blueprintTitle?.let { bp ->
                        NativeText(bp, NativeTextRole.CAPTION, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }

                // Building Title + Duration + Chevron
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NativeText(formatDuration(archive.durationMs), NativeTextRole.BODY, color = colors.primary, accent = true, maxLines = 1)
                    PixelGlyph(
                        "chevron",
                        Modifier.size(16.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                        colors.onSurfaceVariant,
                    )
                }

                // Type & Traceable Rounds Meta
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PixelGlyph(if (isHabit) "repeat" else "cube", Modifier.size(12.dp), colors.onSurfaceVariant)
                    NativeText(
                        ui.text(if (isHabit) "已完成习惯建筑" else "已完成大型任务") + " · " + roundsMeta,
                        NativeTextRole.CAPTION,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                // Visual Subtask Proportion Ribbon (finite) OR Round-Brick Strip (habit)
                val positiveTasks = remember(archive.tasks) { archive.tasks.filter { it.durationMs > 0L } }
                if (!isHabit && positiveTasks.isNotEmpty()) {
                    val total = positiveTasks.sumOf { it.durationMs }.coerceAtLeast(1L)
                    Canvas(Modifier.fillMaxWidth().padding(top = 2.dp).height(4.dp)) {
                        val gap = if (positiveTasks.size > 1) 2.dp.toPx() else 0f
                        val usable = (size.width - gap * (positiveTasks.size - 1)).coerceAtLeast(1f)
                        var x = 0f
                        positiveTasks.forEachIndexed { i, task ->
                            if (x >= size.width) return@forEachIndexed
                            val w = (usable * (task.durationMs.toFloat() / total.toFloat())).coerceAtLeast(2.dp.toPx())
                            val drawW = minOf(w, size.width - x).coerceAtLeast(0f)
                            if (drawW > 0f) drawRect(ribbonPalette[i % ribbonPalette.size], Offset(x, 0f), Size(drawW, size.height))
                            x += w + gap
                        }
                    }
                } else if (isHabit) {
                    val bricks = (archive.expectedRounds ?: archive.rounds).coerceIn(1, 30)
                    Canvas(Modifier.fillMaxWidth().padding(top = 2.dp).height(4.dp)) {
                        val gap = 2.dp.toPx()
                        val w = ((size.width - gap * (bricks - 1)) / bricks).coerceAtLeast(1.5f)
                        repeat(bricks) { i ->
                            drawRect(
                                color = if (i < archive.rounds) colors.primary else colors.outlineVariant,
                                topLeft = Offset(i * (w + gap), 0f),
                                size = Size(w, size.height),
                            )
                        }
                    }
                }
            }

            // Expandable 3D Monument Monograph
            AnimatedVisibility(
                visible = expanded,
                enter = if (reduce) fadeIn(tween(0)) else expandVertically(tween(260, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))) + fadeIn(tween(220)),
                exit = if (reduce) fadeOut(tween(0)) else shrinkVertically(tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(150)),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NativeSeparator()

                    // Interactive 3D Single-Building Preview framed in Gallery brackets
                    entry.blueprintItem?.let { item ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .border(1.dp, colors.outlineVariant)
                                .testTag("monument-3d-preview"),
                        ) {
                            NativeBlueprintPreview(item, Modifier.fillMaxWidth(), previewHeight = 216.dp)
                            // Architectural corner brackets over the 3D frame
                            Canvas(Modifier.matchParentSize()) {
                                val len = 6.dp.toPx()
                                val t = 1.5.dp.toPx()
                                val col = colors.primary.copy(alpha = 0.72f)
                                drawRect(col, Offset.Zero, Size(len, t))
                                drawRect(col, Offset.Zero, Size(t, len))
                                drawRect(col, Offset(size.width - len, 0f), Size(len, t))
                                drawRect(col, Offset(size.width - t, 0f), Size(t, len))
                                drawRect(col, Offset(0f, size.height - t), Size(len, t))
                                drawRect(col, Offset(0f, size.height - len), Size(t, len))
                                drawRect(col, Offset(size.width - len, size.height - t), Size(len, t))
                                drawRect(col, Offset(size.width - t, size.height - len), Size(t, len))
                            }
                            if (item.voxelCount > 0) {
                                val spec = if (item.width > 0 && item.depth > 0 && item.height > 0) {
                                    "${item.width}×${item.depth}×${item.height} · ${ui.text("{0} 个方块", item.voxelCount)}"
                                } else {
                                    ui.text("{0} 个方块", item.voxelCount)
                                }
                                Box(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(8.dp)
                                        .background(colors.surface.copy(alpha = 0.84f))
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                ) {
                                    NativeText(spec, NativeTextRole.CAPTION, color = colors.onSurfaceVariant, accent = true, maxLines = 1)
                                }
                            }
                        }
                    }

                    // 2x2 Architectural Spec Grid
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                NativeText(ui.text("累计投入"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                NativeText(formatDuration(archive.durationMs), NativeTextRole.BODY, accent = true)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                NativeText(ui.text("完成轮次"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                NativeText(ui.rounds(archive.rounds), NativeTextRole.BODY, accent = true)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                NativeText(ui.text("完成时间"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                NativeText(dateLabel, NativeTextRole.CAPTION)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                NativeText(ui.text("中断投入"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                NativeText(
                                    if (archive.interrupted > 0) ui.text("{0} 条 · {1}", archive.interrupted, formatDuration(archive.interruptedMs))
                                    else ui.text("无"),
                                    NativeTextRole.CAPTION,
                                )
                            }
                        }
                        val startedDate = remember(archive.startedAt) {
                            archive.startedAt?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        }
                        val spanLabel = when {
                            startedDate != null && entry.completedDate != null -> {
                                val days = java.time.temporal.ChronoUnit.DAYS.between(startedDate, entry.completedDate) + 1L
                                if (days <= 1L) ui.text("当天封顶") else ui.text("共 {0} 天", days)
                            }
                            startedDate != null -> if (ui.language == "en") "${startedDate.monthValue}/${startedDate.dayOfMonth}/${startedDate.year}" else "${startedDate.year}/${startedDate.monthValue}/${startedDate.dayOfMonth}"
                            else -> null
                        }
                        val peakLabel = archive.peakHour?.let { String.format(Locale.ROOT, "%02d:00", it) }
                        if (spanLabel != null || peakLabel != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    NativeText(ui.text("施工跨度"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                    NativeText(spanLabel ?: ui.text("未知"), NativeTextRole.CAPTION, accent = spanLabel != null)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    NativeText(ui.text("高峰时段"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                    NativeText(peakLabel ?: ui.text("未知"), NativeTextRole.CAPTION, accent = peakLabel != null)
                                }
                            }
                        }
                    }

                    if (archive.unknownRounds > 0) {
                        NativeText(ui.text("另有 {0} 条无法追溯，未分摊。", archive.unknownRounds), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                    }

                    ConstructionLog(journal, archive.id)

                    // Subtask Time Ledger (for finite buildings)
                    if (!isHabit) {
                        NativeSeparator()
                        NativeText(ui.text("旗下小任务投入"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                        val maximum = archive.tasks.maxOfOrNull { it.durationMs } ?: 0L
                        if (maximum <= 0L) {
                            NativeText(ui.text("暂时没有可追溯的小任务投入。"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                archive.tasks.forEachIndexed { taskIdx, task ->
                                    val taskColor = ribbonPalette[taskIdx % ribbonPalette.size]
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                            Box(Modifier.size(6.dp).background(if (task.durationMs > 0L) taskColor else colors.outlineVariant))
                                            NativeText(task.title, NativeTextRole.CAPTION, Modifier.weight(1f), maxLines = 1)
                                            NativeText(
                                                formatDuration(task.durationMs) + (task.share?.let { " · $it%" } ?: ""),
                                                NativeTextRole.CAPTION,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        FormalProgress(
                                            value = (task.durationMs.toDouble() / maximum * 10000).toInt(),
                                            segments = 20,
                                            height = 3.dp,
                                            fill = taskColor,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FormalTextAction(ui.text("回看落成"), "clock", onReplay)
                        if (canJumpToSettlement) {
                            FormalTextAction(ui.text("前往聚落查看"), "map", onViewInWorld)
                        }
                        CompositionLocalProvider(LocalContentColor provides colors.error) {
                            FormalTextAction(ui.text("拆除"), "trash", onDelete, enabled = canDelete)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun EmptyMonumentsStele() {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Canvas(Modifier.size(64.dp)) {
            val u = size.minDimension / 16f
            val base = colors.outlineVariant
            val accent = colors.primary.copy(alpha = 0.55f)
            // Pixel stele plinth
            drawRect(base, Offset(3 * u, 13 * u), Size(10 * u, 2 * u))
            drawRect(base, Offset(4 * u, 11 * u), Size(8 * u, 2 * u))
            // Dotted silhouette of future monument
            for (y in listOf(3, 5, 7, 9)) {
                drawRect(accent, Offset(5 * u, y * u), Size(u, u))
                drawRect(accent, Offset(10 * u, y * u), Size(u, u))
            }
            drawRect(accent, Offset(6 * u, 2 * u), Size(4 * u, u))
            drawRect(colors.primary, Offset(7 * u, 6 * u), Size(2 * u, 2 * u))
        }
        NativeText(ui.text("碑林尚在等候第一座落成建筑"), NativeTextRole.BODY, color = colors.onBackground)
        NativeText(
            ui.text("完成一项大型任务或习惯建筑后，这里会保留它的投入记忆。"),
            NativeTextRole.CAPTION,
            color = colors.onSurfaceVariant,
        )
    }
}

private fun formatMonthGroup(key: String, date: LocalDate?, ui: NativeUi): String {
    if (date == null || key == "unknown") return ui.text("早期记录")
    return if (ui.language == "en") {
        val month = date.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH).uppercase(Locale.ROOT)
        "$month ${date.year}"
    } else {
        "${date.year} · " + ui.text("{0}月", date.monthValue)
    }
}

private fun formatArchiveDate(value: String, zone: String, language: String): String {
    val date = runCatching {
        if (value.length > 10) Instant.parse(value).atZone(ZoneId.of(zone)).toLocalDate()
        else LocalDate.parse(value)
    }.getOrNull() ?: return value.take(10)
    return if (language == "en") "${date.monthValue}/${date.dayOfMonth}/${date.year}"
    else "${date.year}/${date.monthValue}/${date.dayOfMonth}"
}
