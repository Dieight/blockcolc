package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintPreview

/**
 * Minimal-mode native liquid-glass habit blueprint picker.
 * Keeps the live 3D settlement visible behind the frosted glass instead of
 * jumping out to the opaque full-screen ordinary project editor, and groups
 * supplemental blueprints by collection (collapsed by default).
 */
@Composable internal fun BoxScope.NativeMinimalHabitBlueprintPicker(
    habitProjectId: String?,
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    wide: Boolean,
    safeWidth: Dp,
    rightInset: Dp,
    maxHeight: Dp,
    focusInsets: WindowInsets,
    onClose: () -> Unit,
) {
    val habitId = habitProjectId ?: return
    val ui = LocalNativeUi.current
    val layout = LocalNativeWindowLayout.current
    val context = LocalContext.current
    val request = rememberNativeRequest(s, onClose)
    BackHandler(enabled = true) { if (!request.busy) onClose() }

    val project = remember(s.projects, s.choices, habitId) {
        s.projects.find { it.id == habitId }
    }
    val choice = remember(s.choices, habitId) {
        s.choices.find { it.id == habitId }
    }
    val details = remember(s.workspace?.projects, habitId) {
        s.workspace?.projects?.find { it.id == habitId }
    }
    val habitTitle = project?.title ?: choice?.title.orEmpty()
    val nextCycle = details?.habitCycle ?: 1
    val bankedRounds = if (details?.awaitingBuilding == true) details.habitApplied else 0
    val inheritedTarget = remember(habitId, details?.habitTarget, s.preferences.habitTargetRounds) {
        (details?.habitTarget ?: s.preferences.habitTargetRounds).coerceIn(10, 30)
    }
    val lastBlueprintEntry = remember(s.blueprints.items, s.lastSelectedBlueprintId, s.blueprints.lastUsedBlueprintId, project?.blueprint) {
        listOfNotNull(s.lastSelectedBlueprintId, s.blueprints.lastUsedBlueprintId, project?.blueprint)
            .firstNotNullOfOrNull { id -> s.blueprints.items.firstOrNull { it.id == id && it.selectable } }
    }
    val lastBlueprintId = lastBlueprintEntry?.id
    val sections = remember(s.blueprints.items) {
        s.blueprints.selectableSections().filterNot { it.key == "user" && it.items.isEmpty() }
    }
    val splitLandscape = layout.windowClass == NativeWindowClass.PHONE_LANDSCAPE && wide

    key(habitId) {
        var expandedSections by rememberSaveable(habitId) {
            mutableStateOf(sections.filter { it.defaultExpanded }.map { it.key })
        }
        var selectedBlueprint by rememberSaveable(habitId) { mutableStateOf("") }
        val selectedEntry: NativeBlueprintItem? = remember(s.blueprints.items, selectedBlueprint) {
            s.blueprints.items.firstOrNull { it.id == selectedBlueprint && it.selectable }
        }
        val valid = selectedEntry != null
        val settlement = s.preferences.worldDisplayMode != "single"
        var choosingSite by rememberSaveable(habitId, selectedBlueprint, settlement) { mutableStateOf(false) }
        var pinned by rememberSaveable(habitId, selectedBlueprint, settlement) { mutableStateOf<IntArray?>(null) }
        val site = pinned?.takeIf { settlement }?.let { com.blockcolc.domain.PlotSite(it[0], it[1], it[2], it.getOrElse(3) { 0 }) }
        NativeVillagePlanner(
            choosingSite && valid && settlement, s, runtime,
            NewBuildingSite(selectedBlueprint, true, habitId, site),
            onClose = { choosingSite = false },
            onPick = { selected ->
                pinned = selected?.let { intArrayOf(it.x, it.z, it.turns, it.elevation) }
                choosingSite = false
            },
        )

        val panelModifier = if (wide) {
            Modifier
                .align(Alignment.CenterEnd)
                .width(layout.minimalHabitPickerWidth(safeWidth) + rightInset)
                .fillMaxHeight()
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(min = (maxHeight * 0.56f).coerceAtLeast(320.dp), max = maxHeight * 0.82f)
        }

        val previewHeight = when {
            splitLandscape -> if (maxHeight < 390.dp) 118.dp else 140.dp
            wide -> 180.dp
            maxHeight < 680.dp || (bankedRounds > 0 && lastBlueprintEntry != null) -> 128.dp
            else -> 156.dp
        }

        // Cap glass transparency inside the picker so dense multi-row blueprint lists stay effortless to read
        // while still letting the live blurred 3D settlement shimmer behind the frosted glass.
        val glassTransparency = s.preferences.focusGlassTransparency.coerceAtMost(48)

        NativeGlass(
            transparency = glassTransparency,
            modifier = panelModifier.testTag("minimal-habit-picker"),
        ) {
            val ink = LocalContentColor.current
            val colors = MaterialTheme.colorScheme
            val darkGlass = LocalNativeGlassLightInk.current ?: (colors.background.luminance() < .5f)
            val accentInk = if (darkGlass) Color(0xff7fd6a1) else Color(0xff276749)
            val edgeColor = ink.copy(alpha = 0.22f)
            val mistScrim = if (darkGlass) Color(0xff121614).copy(alpha = 0.44f) else Color(0xfffaf9f6).copy(alpha = 0.72f)

            val headerBlock: @Composable () -> Unit = {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PixelGlyph("cube", Modifier.size(20.dp), accentInk)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (habitTitle.isNotBlank()) ui.text("为「{0}」选下一栋", habitTitle) else ui.text("选择下一栋建筑"),
                            style = MaterialTheme.typography.titleMedium,
                            color = ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            ui.text("第 {0} 座 · {1} 轮专注", nextCycle, inheritedTarget),
                            style = MaterialTheme.typography.bodySmall,
                            color = ink.copy(alpha = 0.80f),
                            maxLines = 1,
                        )
                        if (bankedRounds > 0) {
                            val carryoverText = when {
                                bankedRounds < inheritedTarget -> ui.text("已暂存 {0} 轮，选定后将自动计入新建筑（{0} / {1} 轮）", bankedRounds, inheritedTarget)
                                bankedRounds > inheritedTarget -> ui.text("已暂存 {0} 轮，选定后将立即落成此建筑并继续暂存 {1} 轮", bankedRounds, bankedRounds - inheritedTarget)
                                else -> ui.text("已暂存 {0} 轮，选定后将立即落成此建筑", bankedRounds)
                            }
                            Text(
                                carryoverText,
                                style = MaterialTheme.typography.bodySmall,
                                color = accentInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    NativeIconAction(ui.text("返回"), "close", onClose, enabled = !request.busy)
                }
            }

            val previewBlock: @Composable () -> Unit = {
                if (selectedEntry != null) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NativeBlueprintPreview(
                            source = selectedEntry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, ink.copy(alpha = 0.22f)),
                            previewHeight = previewHeight,
                        )
                        val compactSite = splitLandscape || LocalDensity.current.fontScale >= 1.5f
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (selectedEntry.localized) ui.text(selectedEntry.displayName) else selectedEntry.displayName,
                                    style = MaterialTheme.typography.labelLarge, color = accentInk,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                val owned = s.blueprints.ownedCount(selectedEntry.id)
                                val inProgress = s.blueprints.inProgressCount(selectedEntry.id)
                                val ownedText = if (inProgress > 0) ui.text("已有 {0} 栋（含 {1} 栋建造中）", owned, inProgress) else ui.text("已有 {0} 栋", owned)
                                Text("${selectedEntry.width} × ${selectedEntry.depth} · $ownedText", style = MaterialTheme.typography.bodySmall,
                                    color = ink.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (settlement) {
                                val label = if (site == null) ui.text("自动选址") else buildString {
                                    append("(${site.x}, ${site.z}) · ${site.turns * 90}°")
                                    if (site.elevation != 0) append(" · H${if (site.elevation > 0) "+" else ""}${site.elevation}")
                                }
                                val trigger = Modifier.testTag("minimal-habit-site")
                                if (compactSite) {
                                    Box(
                                        if (site != null) Modifier.border(1.dp, accentInk).background(accentInk.copy(alpha = 0.14f)) else Modifier,
                                    ) {
                                        NativeIconAction(ui.text("建筑选址") + " · " + label, "map",
                                            { choosingSite = true }, trigger, enabled = !request.busy)
                                    }
                                } else FormalTextAction(label, "map", { choosingSite = true },
                                    trigger.widthIn(max = 188.dp), enabled = !request.busy)
                            }
                        }
                        val desc = ui.text(selectedEntry.description)
                        if (!compactSite) {
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = ink.copy(alpha = 0.84f),
                                minLines = 2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, ink.copy(alpha = 0.22f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PixelGlyph("cube", Modifier.size(16.dp), ink.copy(alpha = 0.78f))
                        Text(
                            ui.text("请选择可用的建筑蓝图。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = ink.copy(alpha = 0.86f),
                            maxLines = 2,
                        )
                    }
                }
                if (lastBlueprintEntry != null) {
                    val lastName = if (lastBlueprintEntry.localized) ui.text(lastBlueprintEntry.displayName) else lastBlueprintEntry.displayName
                    val lastOwned = s.blueprints.ownedCount(lastBlueprintEntry.id)
                    val lastInProgress = s.blueprints.inProgressCount(lastBlueprintEntry.id)
                    val lastCount = if (lastInProgress > 0) ui.text("已有 {0} 栋（含 {1} 栋建造中）", lastOwned, lastInProgress) else ui.text("已有 {0} 栋", lastOwned)
                    val lastChosen = lastBlueprintEntry.id == selectedBlueprint
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag("minimal-habit-last-selected")
                            .border(1.dp, if (lastChosen) accentInk else ink.copy(alpha = 0.22f))
                            .clickable(enabled = !request.busy, role = Role.Button) {
                                NativeTactileAudio.tick(context, 1220f)
                                selectedBlueprint = lastBlueprintEntry.id
                                val parents = buildList {
                                    for (sec in sections) {
                                        if (sec.items.any { it.id == lastBlueprintEntry.id }) add(sec.key)
                                        for (col in sec.collections) {
                                            if (col.items.any { it.id == lastBlueprintEntry.id }) {
                                                add(sec.key); add(col.key)
                                            }
                                        }
                                    }
                                }
                                if (parents.isNotEmpty()) expandedSections = (expandedSections + parents).distinct()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PixelGlyph("recent", Modifier.size(15.dp), if (lastChosen) accentInk else ink.copy(alpha = 0.78f))
                        Text(
                            "${ui.text("上次选择：{0}", lastName)} · $lastCount",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (lastChosen) accentInk else ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            ui.text(if (lastChosen) "已选中" else "点击选中"),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lastChosen) accentInk else ink.copy(alpha = 0.75f),
                        )
                    }
                }
            }

            val visibleSections = buildList {
                for (section in sections) {
                    add(section to 0)
                    if (section.key in expandedSections) section.collections.forEach { add(it to 1) }
                }
            }
            val listBlock: @Composable (Modifier) -> Unit = { listModifier ->
                LazyColumn(
                    listModifier.fillMaxWidth().testTag("minimal-habit-list"),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    visibleSections.forEachIndexed { sectionIndex, (section, depth) ->
                        val isExpanded = section.key in expandedSections
                        item(key = "section:${section.key}") {
                            if (sectionIndex > 0) HorizontalDivider(color = ink.copy(alpha = 0.16f))
                            val headerInteraction = remember { MutableInteractionSource() }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("minimal-habit-section-${section.key}")
                                    .clickable(enabled = !request.busy, role = Role.Button, interactionSource = headerInteraction, indication = null) {
                                        NativeTactileAudio.tick(context, 1150f)
                                        expandedSections = if (isExpanded) expandedSections - section.key else expandedSections + section.key
                                    }
                                    .nativePressMotion(headerInteraction, !request.busy)
                                    .semantics { stateDescription = ui.text(if (isExpanded) "收起" else "展开") }
                                    .padding(start = (depth * 12).dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    ui.text(section.label),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isExpanded) accentInk else ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    section.items.size.toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ink.copy(alpha = 0.75f),
                                )
                                PixelGlyph(
                                    "chevron",
                                    Modifier.size(16.dp).graphicsLayer { rotationZ = if (isExpanded) 180f else 0f },
                                    if (isExpanded) accentInk else ink.copy(alpha = 0.75f),
                                )
                            }
                        }
                        if (isExpanded && section.collections.isEmpty()) {
                            itemsIndexed(section.items, key = { _, item -> "item:${item.id}" }) { index, item ->
                                if (index > 0) HorizontalDivider(color = ink.copy(alpha = 0.10f))
                                val chosen = item.id == selectedBlueprint
                                val interaction = remember { MutableInteractionSource() }
                                val complexity = ui.text(when (item.complexity) {
                                    "simple" -> "紧凑"
                                    "moderate" -> "适中"
                                    else -> "丰富"
                                })
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                        .testTag("minimal-habit-blueprint-${item.id}")
                                        .clickable(enabled = !request.busy, role = Role.RadioButton, interactionSource = interaction, indication = null) {
                                            NativeTactileAudio.tick(context, 1220f)
                                            selectedBlueprint = item.id
                                        }
                                        .nativePressMotion(interaction, !request.busy)
                                        .semantics { selected = chosen }
                                        .drawBehind {
                                            if (chosen) {
                                                drawRect(accentInk.copy(alpha = 0.14f))
                                                drawRect(accentInk, Offset.Zero, Size(2.5.dp.toPx(), size.height))
                                            }
                                        }
                                        .padding(start = (12 + depth * 12).dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PixelGlyph("cube", Modifier.size(18.dp), if (chosen) accentInk else ink.copy(alpha = 0.78f))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            if (item.localized) ui.text(item.displayName) else item.displayName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = if (chosen) accentInk else ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val owned = s.blueprints.ownedCount(item.id)
                                        val lastTag = if (item.id == lastBlueprintId) " · ${ui.text("上次选择")}" else ""
                                        Text(
                                            "${item.width} × ${item.depth} ${ui.text("方块 ·")} $complexity · ${ui.text("已有 {0} 栋", owned)}$lastTag",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ink.copy(alpha = 0.76f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (chosen) PixelGlyph("check", Modifier.size(16.dp), accentInk)
                                }
                            }
                        }
                    }
                }
            }

            val actionBarBlock: @Composable () -> Unit = {
                NativeRequestError(request)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FormalGlassAction(
                        label = ui.text("取消"),
                        onClick = onClose,
                        modifier = Modifier.weight(0.38f),
                        enabled = !request.busy,
                        reading = true,
                    )
                    FormalGlassAction(
                        label = ui.text(if (request.busy) "保存中…" else "确认选择"),
                        onClick = {
                            if (valid) {
                                request.submit {
                                    runtime.dispatch(WorkspaceMutation.NextHabitBuilding(habitId, selectedBlueprint, inheritedTarget, site), it)
                                }
                            }
                        },
                        modifier = Modifier.weight(0.62f).testTag("minimal-habit-picker-confirm"),
                        pending = request.busy,
                        enabled = valid && !s.busy,
                    )
                }
            }

            val shellModifier = Modifier
                .fillMaxSize()
                .background(mistScrim)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    if (wide) {
                        drawLine(edgeColor, Offset(stroke / 2f, 0f), Offset(stroke / 2f, size.height), stroke)
                    } else {
                        drawLine(edgeColor, Offset(0f, stroke / 2f), Offset(size.width, stroke / 2f), stroke)
                    }
                }
                .windowInsetsPadding(focusInsets)

            if (splitLandscape) {
                // Phone landscape (short viewport ~412dp): 2-column internal split so both 3D preview and full blueprint list breathe.
                Column(
                    shellModifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    headerBlock()
                    HorizontalDivider(color = ink.copy(alpha = 0.16f))
                    Row(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Column(
                            Modifier.weight(0.46f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                previewBlock()
                            }
                            actionBarBlock()
                        }
                        Box(Modifier.fillMaxHeight().width(1.dp).background(ink.copy(alpha = 0.16f)))
                        listBlock(Modifier.weight(0.54f).fillMaxHeight())
                    }
                }
            } else {
                Column(
                    shellModifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    headerBlock()
                    HorizontalDivider(color = ink.copy(alpha = 0.16f))
                    previewBlock()
                    listBlock(Modifier.weight(1f))
                    HorizontalDivider(color = ink.copy(alpha = 0.16f))
                    actionBarBlock()
                }
            }
        }
    }
}
