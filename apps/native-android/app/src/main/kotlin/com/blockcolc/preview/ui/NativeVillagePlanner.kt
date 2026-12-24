package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.*
import com.blockcolc.world.generation.TerrainStampField
import com.blockcolc.world.generation.VillageLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.*

internal fun interface SettlementReader {
    fun read(history:Boolean):SettlementHistory
}
internal val LocalSettlementReader = staticCompositionLocalOf<SettlementReader?> { null }
internal data class NewBuildingSite(val blueprint:String,val habit:Boolean,val previous:String?,val current:PlotSite?)

@Composable internal fun WithSettlement(s:WorkspaceUiState,history:Boolean,content:@Composable (SettlementHistory)->Unit) {
    val reader=LocalSettlementReader.current
    var book by remember(s.generation,s.roomContext) { mutableStateOf<SettlementHistory?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.generation,s.roomContext,attempt) {
        failed=false
        try {
            book=withContext(Dispatchers.Default) { checkNotNull(reader).read(history) }
        } catch (e:kotlinx.coroutines.CancellationException) { throw e }
        catch (_:Exception) { failed=true }
    }
    val value=book
    when {
        failed -> NativeAction(LocalNativeUi.current.text("重新读取聚落"),{attempt++},icon="reset",primary=false)
        value==null -> NativeBusy(Modifier.size(28.dp))
        else -> content(value)
    }
}

@Composable internal fun NativeVillagePlanner(
    open:Boolean, s:WorkspaceUiState, actions:WorkspaceActions, creating:NewBuildingSite?=null,
    onClose:()->Unit, onPick:(PlotSite?)->Unit={},
) {
    val ui=LocalNativeUi.current
    val save=rememberNativeRequest(s,onClose)
    NativeSheet(Unit.takeIf { open }, { ui.text(if(creating==null)"聚落规划" else "建筑选址") },
        onClose,dismissible=!save.busy,initiallyExpanded=true,onHidden=save::clearError) {
        WithSettlement(s,false) { book ->
            val extra=remember(creating,book) { creating?.let {
                HistoryPlot(it.previous?.let { id -> book.pending[id] } ?: book.nextIndex,"","",if(it.habit)"habit" else "finite",it.blueprint,book.today,emptyList())
            }}
            var board by remember(book) { mutableStateOf<SettlementBoard?>(null) }
            var failure by remember { mutableStateOf(false) }
            LaunchedEffect(book,extra,s.blueprints) {
                failure=false
                try {
                    board=withContext(Dispatchers.Default) { SettlementBoard.build(book,s.blueprints,book.plan,extra){!isActive} }
                } catch (e:kotlinx.coroutines.CancellationException) { throw e }
                catch (_:Exception) { failure=true }
            }
            val ready=board
            if(failure) NativeText(ui.text("无法读取地块，请重新打开。"),NativeTextRole.BODY)
            else if(ready==null) NativeBusy(Modifier.size(28.dp))
            else {
                val open3d = LocalOpenSandboxPlanner.current
                val environment = s.workspace?.settings?.environment?.takeIf(String::isNotBlank)
                    ?: ready.book.environment.takeIf(String::isNotBlank)
                    ?: "classic-island"
                PlannerControls(ready,extra,creating,s.blueprints,environment,save.busy,
                    onOpen3D=if(creating==null && open3d!=null) { { onClose(); open3d() } } else null,
                    onPick=onPick,onSave={ next ->
                        save.submit { actions.dispatch(WorkspaceMutation.PlanVillage(book.plan,next),it) }
                    })
                NativeRequestError(save)
            }
        }
    }
}

private enum class Tool { HOUSE, LOT, HUB }

@Composable private fun PlannerControls(
    board:SettlementBoard, extra:HistoryPlot?, creating:NewBuildingSite?, library:NativeBlueprintLibrary,
    environment:String, locked:Boolean, onOpen3D:(()->Unit)?=null, onPick:(PlotSite?)->Unit, onSave:(SettlementPlan)->Unit,
) {
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val plots=board.plots
    val plan=board.plan
    var tool by rememberSaveable { mutableStateOf(if (plots.isEmpty()) Tool.LOT else Tool.HOUSE) }
    var selected by rememberSaveable { mutableLongStateOf(extra?.index ?: plots.firstOrNull()?.plot?.index ?: -1) }
    val house=plots.find { it.plot.index==selected }
    var radius by remember {
        val extent=plots.maxOfOrNull { max(abs(it.x)+it.width/2,abs(it.z)+it.depth/2) } ?: 0.0
        val reserved=plan.lots.maxOfOrNull { max(abs(it.x),abs(it.z))+it.size/2 } ?: 0
        mutableIntStateOf((max(extent.roundToInt(),reserved)+12).coerceIn(36,160))
    }
    var lotSize by rememberSaveable { mutableIntStateOf(21) }
    var lotType by rememberSaveable { mutableStateOf("any") }
    var name by rememberSaveable(stateSaver=TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    // Keep one draft per tool. Gesture callbacks always address the same state
    // objects, even when the selected building changes during the gesture.
    val housePoint=rememberSaveable {
        mutableStateOf((creating?.current?.x ?: house?.x ?: 0) to (creating?.current?.z ?: house?.z ?: 0))
    }
    val lotPoint=rememberSaveable { mutableStateOf(24 to 24) }
    val hubPoint=rememberSaveable { mutableStateOf(board.junction.x to board.junction.z) }
    val point=when(tool) {
        Tool.HOUSE -> housePoint
        Tool.LOT -> lotPoint
        Tool.HUB -> hubPoint
    }
    val (x,z)=point.value
    var turns by rememberSaveable { mutableIntStateOf(creating?.current?.turns ?: house?.turns ?: 0) }
    var elevation by rememberSaveable { mutableIntStateOf(creating?.current?.elevation ?: house?.let { plan.sites[it.plot.index]?.elevation } ?: 0) }
    var positionedLot by rememberSaveable { mutableStateOf(false) }
    // A new reservation starts on vacant ground. Changing its size must not
    // displace a point that the user has already placed by hand.
    LaunchedEffect(tool,lotSize) {
        if (tool == Tool.LOT) {
            if (!positionedLot) {
                val width=lotSize.toDouble()
                val empty=sequence {
                    for(r in 18..112 step 4) {
                        for((a,b) in listOf(1 to 1,-1 to 1,1 to -1,-1 to -1,1 to 0,0 to 1,0 to -1,-1 to 0))
                            yield(a*r to b*r)
                    }
                }.firstOrNull { (a,b)->board.free(a,b,width,width) }
                if(empty!=null) lotPoint.value=empty
            }
            val (a,b)=lotPoint.value
            radius=max(radius,max(abs(a),abs(b))+lotSize/2+10).coerceAtMost(160)
        }
    }
    val inBounds=x in -112..112 && z in -112..112
    val site=PlotSite(x.coerceIn(-112,112),z.coerceIn(-112,112),turns,elevation.coerceIn(-2,8))
    val currentElevation=house?.let { plan.sites[it.plot.index]?.elevation } ?: 0
    val atHome=house!=null && x==house.x && z==house.z && turns==house.turns && elevation==currentElevation
    val atJunction=x==board.junction.x && z==board.junction.z
    val hitLot=plan.lots.find { it.x==x && it.z==z }
    val valid=inBounds && when(tool) {
        Tool.HOUSE -> house!=null && board.canPlace(house,site)
        Tool.LOT -> hitLot!=null || (plan.lots.size<24 && board.free(x,z,lotSize.toDouble(),lotSize.toDouble()))
        Tool.HUB -> atJunction || board.free(x,z,5.0,5.0,hub=true)
    }
    val swap=tool==Tool.HOUSE && house!=null && (turns-house.turns).mod(2)!=0
    val w=when(tool) {
        Tool.LOT -> (hitLot?.size ?: lotSize).toDouble()
        Tool.HUB -> 5.0
        Tool.HOUSE -> (if(swap) house?.depth else house?.width) ?: 1.0
    }
    val d=if(tool!=Tool.HOUSE) w else (if(swap) house?.width else house?.depth) ?: 1.0
    fun select(plot:BoardPlot) {
        if(plot.plot.index==selected) return
        selected=plot.plot.index
        housePoint.value=plot.x to plot.z
        turns=plot.turns
        elevation=plan.sites[plot.plot.index]?.elevation ?: 0
    }
    fun hitHouse(nx:Int,nz:Int):BoardPlot? {
        if(tool!=Tool.HOUSE || extra!=null) return null
        return plots.firstOrNull { abs(it.x-nx)<=it.width/2 && abs(it.z-nz)<=it.depth/2 }
    }
    fun grab(nx:Int,nz:Int):Pair<Int,Int> {
        if(locked) return 0 to 0
        val insideDraft=abs(x-nx)<=w/2 && abs(z-nz)<=d/2
        if(insideDraft) return (x-nx) to (z-nz)
        val origin=hitHouse(nx,nz) ?: return 0 to 0
        select(origin)
        return (origin.x-nx) to (origin.z-nz)
    }
    fun move(nx:Int,nz:Int,tap:Boolean) {
        if(locked) return
        if(tap) hitHouse(nx,nz)?.let { plot ->
            if(plot.plot.index==selected) housePoint.value=plot.x to plot.z else select(plot)
            return
        }
        if(tool==Tool.LOT) positionedLot=true
        val lot=plan.lots.firstOrNull { abs(nx-it.x)<=it.size/2 && abs(nz-it.z)<=it.size/2 }
        point.value=if(tool!=Tool.HUB && lot!=null && (tap || tool==Tool.HOUSE)) lot.x to lot.z
            else nx.coerceIn(-112,112) to nz.coerceIn(-112,112)
    }
    val proposed = if(!valid) null else when(tool) {
        Tool.HOUSE -> if(atHome && creating==null) plan else plan.place(selected,site,checkNotNull(house).plot.kind)
        Tool.HUB -> if(atJunction) plan else plan.copy(plaza=x to z)
        Tool.LOT -> if(hitLot!=null) plan.copy(lots=plan.lots-hitLot)
            else plan.copy(lots=plan.lots+ReservedLot(x,z,lotSize,lotType,name.text.trim()))
    }
    // Elevation changes do not alter 2D XZ road routing; strip elevation from the routing key to avoid flashing roads.
    val layout=remember(proposed) {
        proposed?.gridPlan()?.let { g ->
            g.copy(plots = g.plots.mapValues { (_, p) -> p.copy(elevation = 0) })
        }
    }
    var routes by remember(board,layout) {
        mutableStateOf(board.takeIf { layout==null || proposed==plan || layout == plan.gridPlan().let { g -> g.copy(plots = g.plots.mapValues { (_, p) -> p.copy(elevation = 0) }) } })
    }
    var failed by remember(board,layout) { mutableStateOf(false) }
    LaunchedEffect(board,layout) {
        if(proposed!=null && routes==null) {
            kotlinx.coroutines.delay(if(plots.size<=8)16 else 65)
            try {
                routes=withContext(Dispatchers.Default) { SettlementBoard.build(board.book,library,proposed,extra){ !isActive } }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch (_:IllegalArgumentException) { failed=true }
        }
    }
    // Never associate the previous drag's road network with this location.
    val preview=routes
    val window=LocalNativeWindowLayout.current
    val landscape=window.windowClass==NativeWindowClass.PHONE_LANDSCAPE
    val chooseTool: @Composable () -> Unit = {
        if(extra==null) {
            if(landscape) {
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    NativeSegments(buildList {
                        if(plots.isNotEmpty()) add(Tool.HOUSE to ui.text("建筑"))
                        add(Tool.LOT to ui.text("预留地"))
                        add(Tool.HUB to ui.text("道路"))
                    },tool,{tool=it},enabled=!locked)
                    if(onOpen3D!=null) {
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                            FormalTextAction(ui.text("3D 沙盘"),"cube",onOpen3D,enabled=!locked)
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        NativeSegments(buildList {
                            if(plots.isNotEmpty()) add(Tool.HOUSE to ui.text("建筑"))
                            add(Tool.LOT to ui.text("预留地"))
                            add(Tool.HUB to ui.text("道路"))
                        },tool,{tool=it},enabled=!locked)
                    }
                    if(onOpen3D!=null) {
                        FormalTextAction(ui.text("3D 沙盘"),"cube",onOpen3D,enabled=!locked)
                    }
                }
            }
        }
    }
    val liveRoads = preview?.roads?.takeIf { it.isNotEmpty() } ?: board.roads
    val location: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                val label=when(tool) {
                    Tool.HOUSE -> (house?.plot?.title?.takeIf(String::isNotBlank)
                        ?: extra?.let { library.items.find { row->row.id==it.blueprintId }?.let { row->if(row.localized) ui.text(row.displayName) else row.displayName } }).orEmpty()
                    Tool.LOT -> hitLot?.name?.takeIf(String::isNotBlank) ?: ui.text("预留地")
                    Tool.HUB -> ui.text("道路汇合点")
                }
                Column(Modifier.weight(1f)) {
                    NativeText(label,NativeTextRole.BODY,maxLines=2)
                    NativeText("X $x    Z $z"+if(tool==Tool.HOUSE)"    ${turns*90}°    H${if(elevation>=0)"+$elevation" else "$elevation"}" else "",NativeTextRole.CAPTION,accent=true)
                }
                NativeIconAction(ui.text("缩小地图"),"minus",{radius=min(160,radius+16)},enabled=radius<160)
                NativeIconAction(ui.text("放大地图"),"plus",{radius=max(24,radius-16)},enabled=radius>24)
                if(tool==Tool.HOUSE) {
                    NativeIconAction(ui.text("旋转 90°"),"rotate",{turns=(turns+1)%4},enabled=!locked)
                }
            }
            if(tool==Tool.HOUSE) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(liveRoads.isNotEmpty()) {
                        FormalTextAction(ui.text("面向道路"),"map",{turns=computeFaceRoadTurns(x,z,liveRoads,turns)},enabled=!locked)
                    }
                    Spacer(Modifier.weight(1f))
                    NativeText(ui.text("建筑高台"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                    NativeIconAction(ui.text("降低高台"),"minus",{elevation=(elevation-1).coerceAtLeast(-2)},enabled=!locked && elevation>-2)
                    NativeText("${if(elevation>=0)"+$elevation" else "$elevation"}",NativeTextRole.CAPTION,accent=true)
                    NativeIconAction(ui.text("抬升高台"),"plus",{elevation=(elevation+1).coerceAtMost(8)},enabled=!locked && elevation<8)
                }
            }
        }
    }
    val map: @Composable (Modifier) -> Unit = { modifier ->
        PlannerMap(board.copy(roads=preview?.roads.orEmpty(),junction=preview?.junction ?: board.junction),environment,x,z,turns,w,d,
            house.takeIf{tool==Tool.HOUSE},tool,radius,valid,
            modifier=modifier, grab={a,b->grab(a,b)}, move={a,b,tap->move(a,b,tap)})
    }
    val guidance: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            NativeText(ui.text(when {
                failed -> "该位置无法规划道路，请换一处"
                !inBounds -> "请在规划范围内重新选址"
                !valid && hitLot!=null -> "类型不符或地块太小"
                !valid -> "位置被占用，请留出道路"
                hitLot!=null && tool==Tool.HOUSE -> "将使用这块预留地"
                tool==Tool.HUB -> "移动汇合点，重新连接各栋入口"
                tool==Tool.HOUSE && extra==null -> "拖动建筑，或选中后点空地"
                else -> "点按或拖动地图选址"
            }),NativeTextRole.CAPTION,Modifier.weight(1f),color=if(valid && !failed)colors.onSurfaceVariant else colors.error)
            if(extra==null && tool==Tool.HOUSE && plots.size>1) {
                val i=plots.indexOf(house)
                fun step(delta:Int) {
                    val plot=plots[(i+delta).mod(plots.size)]
                    select(plot)
                    radius=maxOf(radius,abs(plot.x)+ceil(plot.width/2).toInt()+4,abs(plot.z)+ceil(plot.depth/2).toInt()+4).coerceAtMost(160)
                }
                NativeIconAction(ui.text("上一栋"),"chevron",{step(-1)},enabled=!locked,iconRotation=90f)
                NativeIconAction(ui.text("下一栋"),"chevron",{step(1)},enabled=!locked,iconRotation=-90f)
            }
        }
    }

    val revert = when(tool) {
        Tool.HOUSE -> plan.copy(sites=plan.sites-selected)
        Tool.HUB -> plan.copy(plaza=null)
        Tool.LOT -> plan
    }
    val applyChange: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(creating!=null || revert!=plan) FormalTextAction(ui.text(if(tool==Tool.HUB)"自动连接" else "自动选址"),"reset",{
                if(creating!=null) onPick(null) else onSave(revert)
            },enabled=!locked)
            val verb=when {
                creating!=null -> "在这里建造"
                tool==Tool.LOT && hitLot!=null -> "解除预留"
                tool==Tool.LOT -> "预留这块地"
                tool==Tool.HUB -> "调整道路"
                else -> "移动到这里"
            }
            NativeAction(ui.text(verb),{
                if(creating!=null) onPick(site) else if(proposed!=null) onSave(proposed)
            },Modifier.weight(1f),pending=locked,enabled=!locked && !failed && proposed!=null && proposed!=board.book.plan,icon="check")
        }
    }
    val showLots=plan.lots.isNotEmpty() && tool!=Tool.HUB
    val editLot=tool==Tool.LOT && hitLot==null
    val applyBesideMap=landscape && !showLots && !editLot
    if(landscape) {
        // Keep the map and the controls that operate on it visible together.
        // A vertically scrolled canvas consumes a drag before the sheet can.
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(16.dp),
            verticalAlignment=Alignment.CenterVertically) {
            val side=minOf(224.dp,window.contentHeight*.59f,window.contentWidth*.36f)
            map(Modifier.size(side))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                chooseTool()
                location()
                guidance()
                if(applyBesideMap) applyChange()
            }
        }
    } else {
        chooseTool()
        location()
        map(Modifier.fillMaxWidth().height(294.dp))
        guidance()
    }
    if(showLots) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            plan.lots.forEachIndexed { i,lot ->
                FormalTextAction(lot.name.ifBlank { ui.text("预留地")+" ${i+1}" }+" · ${lot.size}×${lot.size}","map",{
                    point.value=lot.x to lot.z
                    if(tool==Tool.LOT) positionedLot=true
                    radius=maxOf(radius,abs(lot.x)+lot.size/2+4,abs(lot.z)+lot.size/2+4)
                },modifier=Modifier.widthIn(max=260.dp).width(IntrinsicSize.Max),enabled=!locked,maxLines=1)
            }
        }
    }
    if(editLot) {
        NativeSegments(listOf("any" to ui.text("不限"),"finite" to ui.text("普通任务"),"habit" to ui.text("习惯任务")),lotType,{lotType=it},enabled=!locked)
        NativeSegments(listOf(13,21,33,49).map{it to "$it×$it"},lotSize,{lotSize=it},enabled=!locked)
        NativeTextEntry(ui.text("地块名称（可选）"),name,{if(it.text.length<=32)name=it},enabled=!locked)
    }
    if(!applyBesideMap) applyChange()
}

@Composable private fun PlannerMap(
    board:SettlementBoard, environment:String, x:Int, z:Int, turns:Int, w:Double, d:Double, house:BoardPlot?, tool:Tool, radius:Int,
    valid:Boolean, modifier:Modifier, grab:(Int,Int)->Pair<Int,Int>, move:(Int,Int,Boolean)->Unit,
) {
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val grabNow by rememberUpdatedState(grab)
    val moveNow by rememberUpdatedState(move)
    val label=ui.text("选址地图")+" · X$x Z$z"
    val routing=ui.text("正在规划道路")
    fun grid(p:Offset,width:Int,height:Int):Pair<Int,Int> {
        val unit=min(width,height).coerceAtLeast(1)/(2f*radius)
        return ((p.x-width/2f)/unit).roundToInt() to ((p.y-height/2f)/unit).roundToInt()
    }
    val terrainUnderlay=remember(radius,environment,board.plan.terrainEdits,colors.surfaceVariant) {
        plannerTerrainUnderlay(radius,environment,board.plan)
    }
    val dots=remember(radius,colors.onSurface) { plannerGrid(radius,colors.onSurface) }
    Canvas(modifier.background(colors.surfaceVariant.copy(alpha=.58f))
        .border(1.dp,colors.outlineVariant).then(terrainUnderlay).then(dots)
        .testTag("village-map").semantics {
            contentDescription=label
            if(board.roads.isEmpty()) stateDescription=routing
        }
        .pointerInput(radius,tool){detectTapGestures {
            val (a,b)=grid(it,size.width,size.height)
            moveNow(a,b,true)
        }}
        .pointerInput(radius,tool){
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                val start=awaitTouchSlopOrCancellation(down.id){change,_->change.consume()} ?: return@awaitEachGesture
                val (fromX,fromZ)=grid(down.position,size.width,size.height)
                val (dx,dz)=grabNow(fromX,fromZ)
                fun update(position:Offset) {
                    val (a,b)=grid(position,size.width,size.height)
                    moveNow(a+dx,b+dz,false)
                }
                update(start.position)
                drag(start.id) { change->change.consume();update(change.position) }
            }
        }) {
        val unit = min(size.width,size.height)/(2f*radius)
        fun spot(x:Int,z:Int) = center+Offset(x*unit,z*unit)
        val dash=PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))
        clipRect(0f,0f,size.width,size.height) {
            fun marker(tint:Color,point:Offset,side:Float) {
                drawRect(tint,point-Offset(side,side)*.5f,Size(side,side))
            }
            val roadColor=colors.onSurfaceVariant.copy(alpha=.42f)
            for(cell in board.roads) drawRect(roadColor,spot(cell.x,cell.z)-Offset(unit,unit)*.5f,Size(unit+.6f,unit+.6f))
            fun cell(at:Offset,width:Double,depth:Double,tint:Color,hollow:Boolean) {
                val extent=Size(width.toFloat()*unit,depth.toFloat()*unit)
                val pos=at-Offset(extent.width,extent.height)*.5f
                drawRect(tint.copy(alpha=(if(hollow).14f else .26f)*tint.alpha),pos,extent)
                drawRect(tint,pos,extent,style=Stroke(1.5.dp.toPx(),pathEffect=if(hollow)dash else null))
            }
            // The central plaza and each stepped roof are drawn in the same
            // coordinates as the road tiles. Even a small plot has a doorway.
            if(tool!=Tool.HUB && board.roads.isNotEmpty()) {
                val point=spot(board.junction.x,board.junction.z)
                cell(point,5.0,5.0,colors.primary,false)
                drawRect(colors.primary,point-Offset(unit,unit),Size(2*unit,2*unit))
            }
            for(node in board.plan.roadNodes) {
                val np=spot(node.x,node.z)
                cell(np,if(node.kind=="plaza")4.5 else 3.0,if(node.kind=="plaza")4.5 else 3.0,colors.secondary,false)
            }
            fun roof(at:Offset,width:Double,depth:Double,tint:Color) {
                val pitch=(min(width,depth).toFloat()*unit*.087f).coerceIn(1.dp.toPx(),3.dp.toPx())
                for (j in 0..5) {
                    val span=when(j) {0->1;1->3;2->5;3->7;else->5}
                    val left=at.x-span*pitch*.5f
                    drawRect(tint,Offset(left,at.y+(j-3)*pitch),Size(pitch*span,pitch+.1f))
                }
                drawRect(colors.surface,at-Offset(pitch*.5f,-pitch),Size(pitch,pitch*2))
            }
            if(tool==Tool.HOUSE && house!=null && (house.x!=x||house.z!=z)){
                val origin=spot(house.x,house.z)
                cell(origin,house.width,house.depth,colors.onSurfaceVariant.copy(alpha=.40f),true)
                drawLine(colors.primary.copy(alpha=.65f),origin,spot(x,z),1.3.dp.toPx(),pathEffect=dash)
            }
            for(lot in board.plan.lots) cell(spot(lot.x,lot.z),lot.size.toDouble(),lot.size.toDouble(),colors.primary,true)
            for(p in board.plots) {
                if(p==house)continue
                val shade=if(p.plot.index in board.plan.sites)colors.primary else colors.onSurfaceVariant
                cell(spot(p.x,p.z),p.width,p.depth,shade,false)
                if(min(p.width,p.depth)*unit>=12.dp.toPx())roof(spot(p.x,p.z),p.width,p.depth,shade)
                marker(colors.surface,spot(p.placement.entrance.x,p.placement.entrance.z),4.dp.toPx())
            }
            val tint=if(valid) colors.primary else colors.error
            val pos=spot(x,z)
            cell(pos,w,d,tint,true)
            if(tool!=Tool.HOUSE)marker(tint,pos,6.dp.toPx())
            if(tool==Tool.HOUSE){
                val angle=turns*PI/2
                val door=pos+Offset((sin(angle)*w*.5*unit).toFloat(),(cos(angle)*d*.5*unit).toFloat())
                drawLine(tint,pos,door,1.5.dp.toPx())
                if(min(w,d)*unit>=16.dp.toPx())roof(pos,w,d,tint)
                else marker(tint,pos,6.dp.toPx())
                drawRect(tint,door-Offset(3.dp.toPx(),3.dp.toPx()),Size(6.dp.toPx(),6.dp.toPx()))
            }
        }
    }
}

/** Zoom and viewport size affect the dot grid, dragging a house does not.
 * Batch the two ink levels without an Offset object or draw call per dot. */
private fun plannerGrid(radius:Int,ink:Color)=Modifier.drawWithCache {
    val increment=size.minDimension.coerceAtLeast(1f)*2f/radius
    val dx=floor(size.width*.5f/increment).toInt()
    val dy=floor(size.height*.5f/increment).toInt()
    val dots=FloatArray(2*(2*dx)*(2*dy))
    val axes=FloatArray(2*(2*dx+2*dy+1))
    var a=0
    var b=0
    for(i in -dx..dx) for(j in -dy..dy) {
        val x=size.width*.5f+i*increment
        val y=size.height*.5f+j*increment
        if(i==0 || j==0) {
            axes[a++]=x
            axes[a++]=y
        } else {
            dots[b++]=x
            dots[b++]=y
        }
    }
    val stroke=1.dp.toPx()
    fun brush(opacity:Float)=Paint().apply {
        color=ink.copy(alpha=opacity)
        strokeWidth=stroke
    }
    val grid=brush(.10f)
    val axis=brush(.35f)
    onDrawBehind {
        drawContext.canvas.drawRawPoints(PointMode.Points,dots,grid)
        drawContext.canvas.drawRawPoints(PointMode.Points,axes,axis)
    }
}

/** Lightweight cached terrain-elevation and water underlay for the 2D planner map.
 *  Uses the exact same isotropic world-to-pixel unit as PlannerMap so terrain & water align 1:1 on any aspect ratio. */
private fun plannerTerrainUnderlay(radius:Int, environment:String, plan:SettlementPlan)=Modifier.drawWithCache {
    val env = runCatching { com.blockcolc.world.generation.WorldEnvironment.fromWire(environment) }
        .getOrDefault(com.blockcolc.world.generation.WorldEnvironment.FLOATING)
    val field = TerrainStampField(plan.gridPlan().terrainEdits, emptyList(), env) { x, z ->
        VillageLayout.terrainHeightAt(x, z)
    }
    val waterLine = when (env) {
        com.blockcolc.world.generation.WorldEnvironment.OCEAN -> 0.35
        com.blockcolc.world.generation.WorldEnvironment.COAST -> 0.45
        else -> -1.6
    }
    val unit = min(size.width, size.height).coerceAtLeast(1f) / (2f * radius)
    val stepWorld = (2.0 * radius) / 34.0
    val cellPx = (stepWorld * unit).toFloat()
    val halfX = size.width / (2f * unit)
    val halfZ = size.height / (2f * unit)
    val cols = ceil((halfX * 2.0) / stepWorld).toInt().coerceIn(1, 96)
    val rows = ceil((halfZ * 2.0) / stepWorld).toInt().coerceIn(1, 96)
    val startX = -cols * stepWorld * 0.5
    val startZ = -rows * stepWorld * 0.5
    val rects = ArrayList<Triple<Float, Float, Color>>(cols * rows)
    for (gx in 0 until cols) for (gz in 0 until rows) {
        val wx = startX + (gx + 0.5) * stepWorld
        val wz = startZ + (gz + 0.5) * stepWorld
        val baseH = VillageLayout.terrainHeightAt(wx, wz)
        val baseWater = baseH <= waterLine
        val baseMat = if (baseWater) com.blockcolc.world.generation.TerrainMaterial.WATER else com.blockcolc.world.generation.TerrainMaterial.GRASS
        val stamped = field.preview(wx, wz, baseH, baseMat, baseWater)
        val h = stamped.height
        val color = when {
            stamped.isWater -> Color(0x383B8CC4)
            stamped.material == com.blockcolc.world.generation.TerrainMaterial.SAND -> Color(0x28D9C282)
            stamped.material == com.blockcolc.world.generation.TerrainMaterial.SNOW -> Color(0x2AE6F0F8)
            h > 6.5 -> Color(0x2E8E9E8B)
            h > 3.5 -> Color(0x24679A6D)
            h > 1.2 -> Color(0x1C7BB072)
            else -> Color(0x18B5B084)
        }
        val px = size.width * 0.5f + ((startX + gx * stepWorld) * unit).toFloat()
        val py = size.height * 0.5f + ((startZ + gz * stepWorld) * unit).toFloat()
        rects += Triple(px, py, color)
    }
    onDrawBehind {
        for ((px, py, tint) in rects) {
            drawRect(tint, Offset(px, py), Size(cellPx + 0.6f, cellPx + 0.6f))
        }
    }
}
