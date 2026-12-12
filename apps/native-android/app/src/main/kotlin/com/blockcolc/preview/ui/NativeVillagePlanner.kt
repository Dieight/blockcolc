package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.*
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
                PlannerControls(ready,extra,creating,s.blueprints,save.busy,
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
    locked:Boolean, onPick:(PlotSite?)->Unit, onSave:(SettlementPlan)->Unit,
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
    var x by rememberSaveable(selected,tool) { mutableIntStateOf((creating?.current?.x ?: when(tool){
        Tool.HOUSE->house?.x; Tool.HUB->plan.plaza?.first; Tool.LOT->24
    } ?: 0).coerceIn(-112,112)) }
    var z by rememberSaveable(selected,tool) { mutableIntStateOf((creating?.current?.z ?: when(tool){
        Tool.HOUSE->house?.z; Tool.HUB->plan.plaza?.second; Tool.LOT->24
    } ?: 0).coerceIn(-112,112)) }
    var turns by rememberSaveable(selected) { mutableIntStateOf(creating?.current?.turns ?: house?.turns ?: 0) }
    var positionedLot by rememberSaveable(tool) { mutableStateOf(false) }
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
                if(empty!=null) { x=empty.first; z=empty.second }
            }
            radius=max(radius,max(abs(x),abs(z))+lotSize/2+10).coerceAtMost(160)
        }
    }
    val site=PlotSite(x,z,turns)
    val hitLot=plan.lots.find { it.contains(site) }
    val valid=when(tool) {
        Tool.HOUSE -> house!=null && board.canPlace(house,site)
        Tool.LOT -> hitLot!=null || (plan.lots.size<24 && board.free(x,z,lotSize.toDouble(),lotSize.toDouble()))
        Tool.HUB -> board.free(x,z,5.0,5.0,hub=true)
    }
    fun move(nx:Int,nz:Int,tap:Boolean) {
        if(locked) return
        if(tool==Tool.LOT) positionedLot=true
        val obstacle=plots.firstOrNull { abs(it.x-nx)<=it.width/2 && abs(it.z-nz)<=it.depth/2 }
        if(tap && tool==Tool.HOUSE && extra==null && obstacle!=null && obstacle!=house) {
            selected=obstacle.plot.index
            return
        }
        val lot=plan.lots.firstOrNull { abs(nx-it.x)<=it.size/2 && abs(nz-it.z)<=it.size/2 }
        x=if(tap&&lot!=null)lot.x else nx.coerceIn(-112,112)
        z=if(tap&&lot!=null)lot.z else nz.coerceIn(-112,112)
    }
    if(extra==null) {
        NativeSegments(buildList {
            if(plots.isNotEmpty()) add(Tool.HOUSE to ui.text("建筑"))
            add(Tool.LOT to ui.text("预留地"))
            add(Tool.HUB to ui.text("道路"))
        },tool,{tool=it},enabled=!locked)
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        val label=when(tool) {
            Tool.HOUSE -> (house?.plot?.title?.takeIf(String::isNotBlank)
                ?: extra?.let { library.items.find { row->row.id==it.blueprintId }?.let { row->if(row.localized) ui.text(row.displayName) else row.displayName } }).orEmpty()
            Tool.LOT -> hitLot?.name?.takeIf(String::isNotBlank) ?: ui.text("预留地")
            Tool.HUB -> ui.text("道路汇合点")
        }
        Column(Modifier.weight(1f)) {
            NativeText(label,NativeTextRole.BODY,maxLines=2)
            NativeText("X $x    Z $z"+if(tool==Tool.HOUSE)"    ${turns*90}°" else "",NativeTextRole.CAPTION,accent=true)
        }
        NativeIconAction(ui.text("缩小地图"),"minus",{radius=min(160,radius+16)},enabled=radius<160)
        NativeIconAction(ui.text("放大地图"),"plus",{radius=max(24,radius-16)},enabled=radius>24)
        if(tool==Tool.HOUSE) NativeIconAction(ui.text("旋转 90°"),"reset",{turns=(turns+1)%4},enabled=!locked)
    }
    val w=if(tool==Tool.LOT)hitLot?.size?.toDouble() ?: lotSize.toDouble() else if(tool==Tool.HUB)5.0 else house?.width?:1.0
    val d=if(tool==Tool.HOUSE)house?.depth?:1.0 else w
    val swap=tool==Tool.HOUSE && house!=null && (turns-house.turns).mod(2)!=0
    val previewPlan = if(!valid) null else when(tool) {
        Tool.HOUSE -> board.plan.place(selected,site,checkNotNull(house).plot.kind)
        Tool.HUB -> plan.copy(plaza=x to z)
        Tool.LOT -> null
    }
    var preview by remember(board) { mutableStateOf(board) }
    LaunchedEffect(previewPlan) {
        if(previewPlan==null || previewPlan==plan) preview=board else {
            kotlinx.coroutines.delay(140)
            preview=try {
                withContext(Dispatchers.Default) { SettlementBoard.build(board.book,library,previewPlan,extra){ !isActive } }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch (_:IllegalArgumentException) { board }
        }
    }
    PlannerMap(board.copy(roads=preview.roads),site,if(swap)d else w,if(swap)w else d,house.takeIf{tool==Tool.HOUSE},tool,radius,valid,::move)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        NativeText(ui.text(when {
            !valid && hitLot!=null -> "类型不符或地块太小"
            !valid -> "位置被占用，请留出道路"
            hitLot!=null && tool==Tool.HOUSE -> "将使用这块预留地"
            tool==Tool.HUB -> "移动汇合点，重新连接各栋入口"
            else -> "点按或拖动地图选址"
        }),NativeTextRole.CAPTION,Modifier.weight(1f),color=if(valid)colors.onSurfaceVariant else colors.error)
        if(extra==null && tool==Tool.HOUSE && plots.size>1) {
            val i=plots.indexOf(house)
            NativeIconAction(ui.text("上一栋"),"minus",{selected=plots[(i-1).mod(plots.size)].plot.index},enabled=!locked)
            NativeIconAction(ui.text("下一栋"),"plus",{selected=plots[(i+1)%plots.size].plot.index},enabled=!locked)
        }
    }
    if(plan.lots.isNotEmpty() && tool!=Tool.HUB) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            plan.lots.forEachIndexed { i,lot ->
                FormalTextAction(lot.name.ifBlank { ui.text("预留地")+" ${i+1}" }+" · ${lot.size}×${lot.size}","map",{
                    x=lot.x;z=lot.z;radius=maxOf(radius,abs(x)+lot.size/2+4,abs(z)+lot.size/2+4)
                },modifier=Modifier.widthIn(max=260.dp).width(IntrinsicSize.Max),enabled=!locked,maxLines=1)
            }
        }
    }
    if(tool==Tool.LOT && hitLot==null) {
        NativeSegments(listOf("any" to ui.text("不限"),"finite" to ui.text("普通任务"),"habit" to ui.text("习惯任务")),lotType,{lotType=it})
        NativeSegments(listOf(13,21,33,49).map{it to "$it×$it"},lotSize,{lotSize=it})
        NativeTextEntry(ui.text("地块名称（可选）"),name,{if(it.text.length<=32)name=it})
    }
    val proposed = if(!valid) null else when(tool) {
        Tool.HOUSE,Tool.HUB -> previewPlan
        Tool.LOT -> if(hitLot!=null) plan.copy(lots=plan.lots-hitLot)
            else plan.copy(lots=plan.lots+ReservedLot(x,z,lotSize,lotType,name.text.trim()))
    }
    val revert = when(tool) {
        Tool.HOUSE -> plan.copy(sites=plan.sites-selected)
        Tool.HUB -> plan.copy(plaza=null)
        Tool.LOT -> plan
    }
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
        },Modifier.weight(1f),pending=locked,enabled=!locked && proposed!=null && proposed!=board.book.plan,icon="check")
    }
}

@Composable private fun PlannerMap(
    board:SettlementBoard, site:PlotSite, w:Double, d:Double, house:BoardPlot?, tool:Tool, radius:Int,
    valid:Boolean, move:(Int,Int,Boolean)->Unit,
) {
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val moveNow by rememberUpdatedState(move)
    val label=ui.text("选址地图")+" · X${site.x} Z${site.z}"
    fun grid(p:Offset,width:Int,height:Int,tap:Boolean) {
        val unit=min(width,height).coerceAtLeast(1)/(2f*radius)
        moveNow(((p.x-width/2f)/unit).roundToInt(),((p.y-height/2f)/unit).roundToInt(),tap)
    }
    val landscape=LocalNativeWindowLayout.current.windowClass==NativeWindowClass.PHONE_LANDSCAPE
    Canvas(Modifier.fillMaxWidth().height(if(landscape) 206.dp else 294.dp).background(colors.surfaceVariant.copy(alpha=.58f))
        .testTag("village-map").semantics { contentDescription=label }
        .pointerInput(radius){detectTapGestures { grid(it,size.width,size.height,true) }}
        .pointerInput(radius){detectDragGestures { change,_->change.consume(); grid(change.position,size.width,size.height,false) }}) {
        val unit = min(size.width,size.height)/(2f*radius)
        fun spot(x:Int,z:Int) = center+Offset(x*unit,z*unit)
        val dash=PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))
        clipRect(0f,0f,size.width,size.height) {
            for(i in -2*radius..2*radius step 4) for(j in -radius..radius step 4) {
                drawRect(colors.onSurface.copy(alpha=if(i==0 || j==0).35f else .10f),spot(i,j),Size(1.dp.toPx(),1.dp.toPx()))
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
            if(tool!=Tool.HUB)board.plan.plaza?.let { (x,z) ->
                val point=spot(x,z)
                cell(point,5.0,5.0,colors.primary,false)
                drawRect(colors.primary,point-Offset(unit,unit),Size(2*unit,2*unit))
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
            if(tool==Tool.HOUSE && house!=null && (house.x!=site.x||house.z!=site.z)){
                val origin=spot(house.x,house.z)
                cell(origin,house.width,house.depth,colors.onSurfaceVariant.copy(alpha=.40f),true)
                drawLine(colors.primary.copy(alpha=.65f),origin,spot(site.x,site.z),1.3.dp.toPx(),pathEffect=dash)
            }
            for(lot in board.plan.lots) cell(spot(lot.x,lot.z),lot.size.toDouble(),lot.size.toDouble(),colors.primary,true)
            for(p in board.plots) {
                if(p==house)continue
                val shade=if(p.plot.index in board.plan.sites)colors.primary else colors.onSurfaceVariant
                cell(spot(p.x,p.z),p.width,p.depth,shade,false)
                if(min(p.width,p.depth)*unit>=12.dp.toPx())roof(spot(p.x,p.z),p.width,p.depth,shade)
                drawCircle(colors.surface,1.8.dp.toPx(),spot(p.placement.entrance.x,p.placement.entrance.z))
            }
            val tint=if(valid) colors.primary else colors.error
            val pos=spot(site.x,site.z)
            cell(pos,w,d,tint,true)
            if(tool!=Tool.HOUSE)drawCircle(tint,3.dp.toPx(),pos)
            if(tool==Tool.HOUSE){
                val angle=site.turns*PI/2
                val door=pos+Offset((sin(angle)*w*.5*unit).toFloat(),(cos(angle)*d*.5*unit).toFloat())
                drawLine(tint,pos,door,1.5.dp.toPx())
                if(min(w,d)*unit>=16.dp.toPx())roof(pos,w,d,tint)
                else drawCircle(tint,3.dp.toPx(),pos)
                drawRect(tint,door-Offset(3.dp.toPx(),3.dp.toPx()),Size(6.dp.toPx(),6.dp.toPx()))
            }
        }
    }
}
