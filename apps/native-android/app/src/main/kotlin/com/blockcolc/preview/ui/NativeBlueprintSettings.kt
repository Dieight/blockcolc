package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.preview.blueprints.*
import com.blockcolc.world.importing.NativeLitematicLimits

@Composable fun NativeBlueprintSettings(s:WorkspaceUiState,runtime:WorkspaceActions,importer:NativeBlueprintImport,onImport:()->Unit){
    val ui=LocalNativeUi.current;val library=s.blueprints
    val sections=remember(library.items){library.librarySections()}
    val listHeight=(LocalConfiguration.current.screenHeightDp.dp*.55f).coerceIn(160.dp,360.dp)
    var state by remember(importer){mutableStateOf(importer.snapshot())}
    DisposableEffect(importer){val unsubscribe=importer.subscribe{state=it};onDispose{unsubscribe()}}
    var preview by remember{mutableStateOf<NativeBlueprintItem?>(null)}
    var deleting by rememberNativePageState<String?>("blueprints/deleting"){null}
    var renaming by rememberNativePageState<String?>("blueprints/renaming"){null}
    var renameValue by rememberNativePageState("blueprints/rename",stateSaver=TextFieldValue.Saver){TextFieldValue()}
    var decoration by rememberNativePageState("blueprints/decorations"){false}
    val request=rememberNativeRequest(s){deleting=null;renaming=null;importer.clear()}
    val available=!s.busy&&!request.busy&&!state.busy
    var libraryOpen by rememberSaveable{mutableStateOf(false)}
    val jump=LocalSettingsJump.current
    LaunchedEffect(jump?.serial){if(jump?.opens("蓝图库")==true)libraryOpen=true}
    LaunchedEffect(state.candidate){if(state.candidate!=null)decoration=false}
    NativeSettingAnchor("蓝图库"){
        NativeSettingLink(
            ui.text("蓝图库"),
            {libraryOpen=true},
            value="${library.buildingCount} / ${NativeBlueprintLibrary.MAX_BUILDINGS}",
        )
    }
    NativeSubPage(
        Unit.takeIf{libraryOpen},
        {ui.text("蓝图库")},
        {libraryOpen=false},
        actions={
            val limits=remember{NativeLitematicLimits()}
            NativeInfoAction(ui.text("导入 .litematic"),ui.text(
                "支持 Java 版 .litematic，文件最多 {0} MiB，范围最多 {1} × {2} × {1} 方块。",
                limits.compressedBytes / (1024 * 1024),limits.horizontal,limits.vertical,
            ))
            NativeIconAction(ui.text("导入 .litematic"),"import",onImport,pending=state.busy,enabled=available)
        },
        contentSpacing=0.dp,
    ){
        val colors=MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().padding(bottom=12.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text("${library.buildingCount}",style=MaterialTheme.typography.displayMedium,color=colors.primary,maxLines=1)
            NativeText("/ ${NativeBlueprintLibrary.MAX_BUILDINGS}",NativeTextRole.TITLE,Modifier.padding(bottom=6.dp),color=colors.onSurfaceVariant,accent=true)
        }
        state.error?.let{code->
            NativeSheetCallout(ui.text(when(code){
                "INPUT_TOO_LARGE"->"蓝图文件超过 64 MB 上限。"
                "NBT_TOO_LARGE","LIMIT_EXCEEDED"->"蓝图超过解析、尺寸或方块数量上限。"
                "UNSUPPORTED_BLOCK_ENTITY_DATA"->"蓝图含有尚不支持的动态告示牌或物品模型数据。"
                else->"无法读取蓝图，请选择有效的 .litematic 文件。"
            }),icon="info",danger=true,modifier=Modifier.padding(bottom=12.dp).semantics{liveRegion=LiveRegionMode.Polite})
        }
        NativeSeparator()
        for ((index, section) in sections.withIndex()) {
            if (index > 0) NativeSeparator()
            NativeBlueprintManagementSection(section, listHeight, available, { preview = it }, { item ->
                renaming = item.id
                renameValue = TextFieldValue(item.displayName)
            }, { deleting = it.id })
        }
        NativeSeparator()
        NativeDesignDesk(library,available)
    }
    // Failure remains visible even if the Blueprint Library page is closed.
    if(!libraryOpen)state.error?.let{code->Text(ui.text(when(code){
        "INPUT_TOO_LARGE"->"蓝图文件超过 64 MB 上限。"
        "NBT_TOO_LARGE","LIMIT_EXCEEDED"->"蓝图超过解析、尺寸或方块数量上限。"
        "UNSUPPORTED_BLOCK_ENTITY_DATA"->"蓝图含有尚不支持的动态告示牌或物品模型数据。"
        else->"无法读取蓝图，请选择有效的 .litematic 文件。"
    }),color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
    NativeSheet(preview,{item->if(item.localized)ui.text(item.displayName)else item.displayName},{preview=null},blurBackground=false){item->
        if(item.locked)NativeBlueprintMystery(isBirthday=item.category=="birthday")else NativeBlueprintPreview(item)
        Text(ui.text(item.description),style=MaterialTheme.typography.bodySmall)
    }
    val importSheet=state.takeIf{it.busy||it.candidate!=null}
    NativeSheet(importSheet,{it.candidate?.preview?.name?:ui.text("正在读取蓝图")},{if(!request.busy)importer.clear()},!request.busy,blurBackground=false){view->
        if(view.busy){NativeBusy();Text(ui.text("正在读取蓝图"));NativeAction(ui.text("取消"),importer::clear,primary=false)}
        view.candidate?.let{candidate->
            val metadata=candidate.preview
            NativeBlueprintPreview(remember(candidate){NativeBlueprintItem(candidate.id,metadata.name,metadata.description,"user",canonical=candidate.canonical,voxelCount=metadata.nonAirBlocks)})
            if(metadata.author.isNotEmpty())Text(ui.text("作者：{0}",metadata.author),style=MaterialTheme.typography.bodySmall)
            if(metadata.description.isNotEmpty())Text(metadata.description,style=MaterialTheme.typography.bodySmall)
            Text("${metadata.dimensions.joinToString(" × ")} · ${ui.text("{0} 个方块",metadata.nonAirBlocks)}",style=MaterialTheme.typography.bodySmall)
            val placeholder=metadata.compatibility["placeholderVoxelCount"] as Int
            if(placeholder>0)Text(ui.text("其中 {0} 个方块使用占位材质。",placeholder),style=MaterialTheme.typography.bodySmall)
            NativeSegments(listOf(false to ui.text("大型任务建筑"),true to ui.text("每日奖励装饰")),decoration,{decoration=it},!request.busy)
            val fits=candidate.decorationEligible
            val duplicate=library.items.any{it.category=="user"&&it.id==candidate.id}
            val full=library.buildingCount>=NativeBlueprintLibrary.MAX_BUILDINGS&&!duplicate
            if(decoration&&!fits)Text(ui.text("奖励装饰上限 12 × 12 × 16、2,000 个方块。"),color=MaterialTheme.colorScheme.error)
            if(!decoration&&full)Text(ui.text("最多保存 {0} 份，请先删除一份。",NativeBlueprintLibrary.MAX_BUILDINGS),color=MaterialTheme.colorScheme.error)
            NativeRequestError(request)
            NativeAction(ui.text(if(decoration)"加入每日奖励装饰池"else"保存到建筑蓝图库"),{
                val wire=if(decoration)candidate.canonical else normalizeImportedBuildingTitle(candidate.canonical)
                request.submit{runtime.dispatch(WorkspaceMutation.ImportBlueprint(wire,decoration),it)}
            },Modifier.fillMaxWidth(),pending=request.busy,enabled=!s.busy&&(if(decoration)fits else !full))
        }
    }
    NativeSheet(renaming,{ui.text("蓝图名称")},{renaming=null},!request.busy){id->
        NativeTextEntry(ui.text("蓝图名称"),renameValue,{if(it.text.length<=80)renameValue=it},!request.busy)
        NativeRequestError(request)
        NativeAction(ui.text("保存蓝图名称"),{if(renameValue.composition==null)request.submit{runtime.dispatch(WorkspaceMutation.RenameBlueprint(id,renameValue.text),it)}},
            Modifier.fillMaxWidth(),pending=request.busy,enabled=renameValue.text.isNotBlank()&&!s.busy)
    }
    NativeSheet(deleting,{ui.text("从蓝图库删除？")},{deleting=null},!request.busy){id->
        NativeSheetCallout(ui.text("不会改变使用这份蓝图创建的已有大型任务。"),icon="trash",danger=true)
        NativeRequestError(request)
        NativeAction(ui.text("删除蓝图"),{request.submit{runtime.dispatch(WorkspaceMutation.DeleteBlueprint(id),it)}},Modifier.fillMaxWidth(),pending=request.busy,enabled=!s.busy,danger=true)
    }
}

@Composable private fun NativeBlueprintManagementSection(
    section: NativeBlueprintSection,
    listHeight: androidx.compose.ui.unit.Dp,
    available: Boolean,
    onPreview: (NativeBlueprintItem) -> Unit,
    onRename: (NativeBlueprintItem) -> Unit,
    onDelete: (NativeBlueprintItem) -> Unit,
) {
    val ui = LocalNativeUi.current
    val category = section.key
    var expanded by rememberNativePageState("blueprints/library/$category") { false }
    val entries = section.items
    NativeDisclosure(ui.text(section.label), expanded = expanded, onExpandedChange = { expanded = it },
        valueLabel = entries.size.toString(), contentSpacing = 0.dp) {
        if (section.collections.isNotEmpty()) {
            Column(Modifier.padding(start = 12.dp)) {
                section.collections.forEachIndexed { index, collection ->
                    key(collection.key) {
                        if (index > 0) NativeSeparator()
                        NativeBlueprintManagementSection(collection, listHeight, available, onPreview, onRename, onDelete)
                    }
                }
            }
        } else {
            val listState by rememberNativePageState("blueprints/list/$category", stateSaver = LazyListState.Saver) { LazyListState() }
            @Composable fun blueprintRow(index: Int, item: NativeBlueprintItem) {
                if (index > 0) NativeSeparator()
                Row(Modifier.fillMaxWidth().testTag("blueprint-library-${item.id}"), verticalAlignment = Alignment.CenterVertically) {
                    val interaction = remember { MutableInteractionSource() }
                    Row(
                        Modifier.weight(1f).heightIn(min = NativeSettingsRowHeight).clickable(enabled = available,
                            interactionSource = interaction, indication = null) { onPreview(item) }.nativePressMotion(interaction, available),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val holidayEmblem = remember(item.id, item.category, item.locked) {
                            if (item.locked) null
                            else when (item.category) {
                                "birthday" -> com.blockcolc.presentation.HolidayEmblems.primaryEmblem("birthday")
                                "holiday" -> item.id.removePrefix("builtin-holiday-").removeSuffix("-v1")
                                    .let(com.blockcolc.presentation.HolidayEmblems::primaryEmblem)
                                else -> null
                            }
                        }
                        if (item.locked) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else if (holidayEmblem != null) {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                NativeHolidayPixelIcon(holidayEmblem, Modifier.size(22.dp))
                            }
                        } else {
                            PixelGlyph("cube", Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(if (item.localized) ui.text(item.displayName) else item.displayName, style = MaterialTheme.typography.bodyLarge)
                            Text(ui.text(if (item.locked) "待发现" else item.description), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (item.category == "user") {
                        NativeIconAction(ui.text("重命名"), "edit", { onRename(item) }, enabled = available)
                        NativeIconAction(ui.text("删除蓝图"), "trash", { onDelete(item) }, enabled = available)
                    }
                }
            }
            if (entries.isEmpty()) Text(ui.text("暂无图纸"), style = MaterialTheme.typography.bodySmall)
            else if (entries.size <= 24) Column(Modifier.fillMaxWidth()) { entries.forEachIndexed { i, item -> blueprintRow(i, item) } }
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max = listHeight), state = listState) {
                itemsIndexed(entries, key = { _, item -> item.id }) { i, item -> blueprintRow(i, item) }
            }
        }
    }
}

@Composable private fun NativeBlueprintMystery(isBirthday:Boolean=false){
    val color=MaterialTheme.colorScheme.primary;val ui=LocalNativeUi.current
    val pixels=listOf("001111100","011111110","110000011","110000011","000000110","000011100","000110000","000110000","000000000","000000000","000110000","000110000")
    val desc=ui.text(if(isBirthday)"尚未发现的生日礼物" else "尚未发现的节日建筑")
    Canvas(Modifier.fillMaxWidth().height(240.dp).semantics{contentDescription=desc}){
        val side=minOf(size.width/15,size.height/16);val x=(size.width-side*9)/2;val y=(size.height-side*12)/2
        pixels.forEachIndexed{row,line->line.forEachIndexed{column,c->if(c=='1')drawRect(color,Offset(x+column*side,y+row*side),Size(side,side))}}
    }
}

@Composable fun NativeBlueprintPicker(
    library:NativeBlueprintLibrary,
    selected:String,
    enabled:Boolean,
    previewHeight:androidx.compose.ui.unit.Dp=280.dp,
    lastSelectedId:String?=library.lastUsedBlueprintId,
    onSelect:(String)->Unit,
){
    val ui=LocalNativeUi.current;val colors=MaterialTheme.colorScheme
    val entry=library.items.firstOrNull{it.id==selected&&it.selectable}
    val lastEntry=remember(library.items,lastSelectedId,library.lastUsedBlueprintId){
        listOfNotNull(lastSelectedId,library.lastUsedBlueprintId)
            .firstNotNullOfOrNull{id->library.items.firstOrNull{it.id==id&&it.selectable}}
    }
    val effectiveLastId=lastEntry?.id
    val sections=remember(library.items){library.selectableSections()}
    var expandedKeys by rememberSaveable{
        mutableStateOf(
            sections.flatMap{s->
                buildList{
                    if(s.defaultExpanded)add(s.key)
                    s.collections.filter{it.defaultExpanded}.forEach{add(it.key)}
                }
            }
        )
    }
    fun expandParentsOf(blueprintId:String){
        val toOpen=buildList{
            for(sec in sections){
                if(sec.items.any{it.id==blueprintId})add(sec.key)
                for(col in sec.collections){
                    if(col.items.any{it.id==blueprintId}){add(sec.key);add(col.key)}
                }
            }
        }
        if(toOpen.isNotEmpty())expandedKeys=(expandedKeys+toOpen).distinct()
    }
    if(entry!=null){
        NativeBlueprintPreview(entry,previewHeight=previewHeight)
        val owned=library.ownedCount(entry.id)
        val inProgress=library.inProgressCount(entry.id)
        val ownedLabel=if(inProgress>0)ui.text("已有 {0} 栋（含 {1} 栋建造中）",owned,inProgress)else ui.text("已有 {0} 栋",owned)
        NativeText(ownedLabel,NativeTextRole.CAPTION,color=if(owned>0)colors.primary else colors.onSurfaceVariant)
        Text(ui.text(entry.description),style=MaterialTheme.typography.bodySmall,minLines=2,maxLines=3,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }else Text(ui.text("请选择可用的建筑蓝图。"),color=if(selected.isEmpty())colors.onSurface else colors.error)
    if(lastEntry!=null){
        val lastName=if(lastEntry.localized)ui.text(lastEntry.displayName)else lastEntry.displayName
        val lastOwned=library.ownedCount(lastEntry.id)
        val lastInProgress=library.inProgressCount(lastEntry.id)
        val lastCountLabel=if(lastInProgress>0)ui.text("已有 {0} 栋（含 {1} 栋建造中）",lastOwned,lastInProgress)else ui.text("已有 {0} 栋",lastOwned)
        val chosen=lastEntry.id==selected
        Row(
            Modifier
                .fillMaxWidth()
                .testTag("blueprint-last-selected")
                .border(1.dp,if(chosen)colors.primary else colors.outlineVariant)
                .background(if(chosen)colors.surfaceVariant else colors.surfaceContainer)
                .clickable(enabled=enabled,role=Role.Button){
                    expandParentsOf(lastEntry.id)
                    onSelect(lastEntry.id)
                }
                .padding(horizontal=12.dp,vertical=10.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp),
        ){
            PixelGlyph("recent",Modifier.size(16.dp),if(chosen)colors.primary else colors.onSurfaceVariant)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                NativeText(ui.text("上次选择：{0}",lastName),NativeTextRole.CAPTION,color=if(chosen)colors.primary else colors.onSurface,maxLines=1)
                NativeText(lastCountLabel,NativeTextRole.CAPTION,color=colors.onSurfaceVariant,maxLines=1)
            }
            NativeText(ui.text(if(chosen)"已选中"else"点击选中"),NativeTextRole.CAPTION,color=if(chosen)colors.primary else colors.onSurfaceVariant,accent=chosen)
        }
    }
    Column{
        sections.forEachIndexed { index, section ->
            key(section.key) {
                if (index > 0) NativeSeparator()
                NativeBlueprintPickerSection(
                    library, section, selected, effectiveLastId, enabled, expandedKeys,
                    onToggle = { key -> expandedKeys = if (key in expandedKeys) expandedKeys - key else expandedKeys + key },
                    onSelect = onSelect,
                )
            }
        }
    }
    Text(ui.text("蓝图在创建后不可更换，请确认完整预览。"),style=MaterialTheme.typography.bodySmall)
}


@Composable private fun NativeBlueprintPickerSection(
    library: NativeBlueprintLibrary,
    section: NativeBlueprintSection,
    selected: String,
    lastSelectedId: String?,
    enabled: Boolean,
    expandedKeys: List<String>,
    onToggle: (String) -> Unit,
    onSelect: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    val items = section.items
    val expanded = section.key in expandedKeys
    NativeDisclosure(ui.text(section.label), expanded = expanded, onExpandedChange = { onToggle(section.key) },
        valueLabel = items.size.toString(), contentSpacing = 0.dp) {
        if (section.collections.isNotEmpty()) {
            Column(Modifier.padding(start = 12.dp)) {
                section.collections.forEachIndexed { index, collection ->
                    key(collection.key) {
                        if (index > 0) NativeSeparator()
                        NativeBlueprintPickerSection(library, collection, selected, lastSelectedId, enabled, expandedKeys, onToggle, onSelect)
                    }
                }
            }
        } else if (items.isEmpty()) {
            Text(ui.text("暂无图纸"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
        } else items.forEachIndexed { index, item ->
            if (index > 0) NativeSeparator()
            val complexity = ui.text(when (item.complexity) { "simple" -> "紧凑"; "moderate" -> "适中"; else -> "丰富" })
            val owned = library.ownedCount(item.id)
            val countTag = ui.text("已有 {0} 栋", owned)
            val lastTag = if (item.id == lastSelectedId) " · ${ui.text("上次选择")}" else ""
            val description = "${item.width} × ${item.depth} ${ui.text("方块 ·")} $complexity · $countTag$lastTag"
            NativeChoice(if (item.localized) ui.text(item.displayName) else item.displayName,
                item.id == selected, enabled, "cube", description) { onSelect(item.id) }
        }
    }
}
