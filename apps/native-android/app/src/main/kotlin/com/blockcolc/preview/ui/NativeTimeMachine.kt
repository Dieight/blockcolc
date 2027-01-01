package com.blockcolc.preview.ui

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.BuildingArchive
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.presentation.errors.AppError
import com.blockcolc.presentation.errors.AppErrorCode
import com.blockcolc.presentation.errors.AppErrorMapper
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.time.LocalDate
import kotlin.math.*

@Composable internal fun NativeTimeMachine(
    s:WorkspaceUiState, first:String, last:String, buildingId:String?, completionDay:Long?,
    archives:List<BuildingArchive>, onArchive:(BuildingArchive)->Unit,
) {
    WithSettlement(s,true) { book->
        val plot=book.plots.find { it.buildingId==buildingId }
        val day=plot?.let {
            val completion=it.days.firstOrNull { step->step.completion==10000 }?.date
            (completion ?: completionDay ?: book.today).coerceIn(it.born,book.today)
        }
        val byId=remember(archives){archives.associateBy { it.id }}
        val d1=LocalDate.parse(first).toEpochDay()
        val d2=LocalDate.parse(last).toEpochDay()
        NativeAlbumPanel(book,s.blueprints,day ?: minOf(d1,d2),
            day ?: maxOf(d1,d2),focusIndex=plot?.index,
            archives=byId,onArchive=onArchive)
    }
}

@Composable internal fun NativeAlbumPanel(book:SettlementHistory,library:NativeBlueprintLibrary,
                                          start:Long=book.today,end:Long=book.today,
                                          focusIndex:Long?=null,archives:Map<String,BuildingArchive> = emptyMap(),
                                          onArchive:(BuildingArchive)->Unit={}) {
    val ui=LocalNativeUi.current
    if(book.plots.isEmpty()){
        NativeText(ui.text("聚落中还没有建筑"),NativeTextRole.BODY)
        return
    }
    var album by remember(book,library){ mutableStateOf<SettlementAlbum?>(null) }
    var error by remember(book){ mutableStateOf<AppError?>(null) }
    var attempt by remember{ mutableIntStateOf(0) }
    LaunchedEffect(book,library,attempt) {
        error=null
        try {
            album=withContext(Dispatchers.Default){
                SettlementAlbum.prepare(SettlementBoard.build(book,library,dateStreets=true,cancelled={!isActive})){!isActive}
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){
            val mapped=AppErrorMapper.fromWorldFailure(throwable=e)
            error=if(mapped.code==AppErrorCode.WORLD_UNKNOWN) AppError(AppErrorCode.WORLD_ALBUM_FAILED) else mapped
        }
        catch(_:OutOfMemoryError){error=AppError(AppErrorCode.WORLD_OOM)}
    }
    val loaded=album
    val activeError=error
    if(activeError!=null) Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        NativeText(activeError.message(ui.language),NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.error)
        NativeAction(ui.text("重新读取聚落"),{attempt++},icon="reset",primary=false)
    }
    else if(loaded==null) Box(Modifier.fillMaxWidth().height(180.dp),contentAlignment=Alignment.Center){NativeBusy(Modifier.size(32.dp))}
    else AlbumViewer(loaded,start,end,focusIndex,archives,onArchive)
}

private data class AlbumStill(val view:AlbumView,val frame:AlbumFrame)

@Composable private fun AlbumViewer(
    album:SettlementAlbum,start:Long,end:Long,focusIndex:Long?,
    archives:Map<String,BuildingArchive>,onArchive:(BuildingArchive)->Unit,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val book=album.book
    val minDay=book.beginning
    val maxDay=book.today
    val range=start<end && end>=minDay
    var day by rememberSaveable(start,end,focusIndex) { mutableLongStateOf(end.coerceIn(minDay,maxDay)) }
    var highlight by rememberSaveable(start,end,focusIndex) { mutableStateOf(range) }
    var angle by rememberSaveable { mutableIntStateOf(0) }
    var sky by rememberSaveable { mutableStateOf(AlbumSky.CLEAR) }
    var selected by rememberSaveable(start,end,focusIndex) { mutableStateOf(focusIndex) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var playing by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var still by remember(album) { mutableStateOf<AlbumStill?>(null) }
    val from=if(!highlight)null else if(range && day==end)start else max(day-6,minDay)
    val target=AlbumView(day,angle=angle,sky=sky,highlightFrom=from,selected=selected,zoom=zoom,panX=pan.x,panY=pan.y)
    val liveTarget by rememberUpdatedState(target)
    // Conflate fast scrubs. A cancelled frame must finish on the worker
    // before the same scratch is reused, and must never reach the screen.
    LaunchedEffect(album) {
        var buffers:AlbumPreview?=null
        try {
            snapshotFlow { if(playing) null else liveTarget }.collectLatest { paused ->
                val side=if(paused==null) 480 else 640
                val zero=SystemClock.elapsedRealtime()-(fraction*AlbumExport.SECONDS*1000L).roundToLong()
                do {
                    val before=SystemClock.elapsedRealtime()
                    val f=((before-zero)/(AlbumExport.SECONDS*1000f)).coerceIn(0f,1f)
                    val v=paused ?: album.playback(f,liveTarget)
                    val preview=withContext(Dispatchers.Default) {
                        if(buffers?.side!=side) {
                            buffers?.close()
                            buffers=AlbumPreview(side)
                        }
                        val current=checkNotNull(buffers)
                        album.frame(v,side,side,scratch=current.scratch)
                        current
                    }
                    still=AlbumStill(v,preview.publish())
                    if(paused!=null) break
                    fraction=f
                    if(f>=1f) { day=maxDay;playing=false;break }
                    delay((70L-(SystemClock.elapsedRealtime()-before)).coerceAtLeast(1L))
                } while(isActive)
            }
        } finally { buffers?.close() }
    }
    fun stop(){
        if(playing){day=still?.view?.day?:day;playing=false}
    }
    fun seek(value:Long){
        stop()
        day=value.coerceIn(minDay,maxDay)
        // Scrubbing to a historical date then playing continues from that
        // change. Today starts a complete film from the empty settlement.
        val keys=book.milestones
        val cut=keys.binarySearch(day).let { if(it>=0)it else -it-2 }
        fraction=if(day==maxDay || cut<=0)0f else cut/(keys.lastIndex*1.09f)
    }
    val visible=if(playing)still?.view?.day?:day else day
    val focus=book.plots.find{it.index==selected && it.born<=visible}
    val layout=LocalNativeWindowLayout.current
    val landscape=layout.windowClass==NativeWindowClass.PHONE_LANDSCAPE
    val picture=still?.frame
    val date=LocalDate.ofEpochDay(visible).toString()
    val dateBar:@Composable ()->Unit = {
        val density=LocalDensity.current
        val measure=rememberTextMeasurer()
        val style=MaterialTheme.typography.titleMedium
        val dateWidth=remember(date,measure,style) {
            measure.measure(date,style,softWrap=false,maxLines=1).size.width
        }
        val stepDay:@Composable ()->Unit = {
            Row(verticalAlignment=Alignment.CenterVertically) {
                NativeIconAction(ui.text("前一天"),"minus",{seek(day-1)},enabled=day>minDay&&!playing)
                NativeText(date,NativeTextRole.SECTION,Modifier.weight(1f,fill=false))
                NativeIconAction(ui.text("后一天"),"plus",{seek(day+1)},enabled=day<maxDay&&!playing)
            }
        }
        val camera:@Composable ()->Unit = {
            Row {
                NativeIconAction(ui.text("旋转 90°"),"rotate",{angle=(angle+1)%4})
                NativeIconAction(ui.text("重置视角"),"reset",{angle=0;zoom=1f;pan=Offset.Zero})
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if(with(density){dateWidth.toDp()}+184.dp<=maxWidth) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                    verticalAlignment=Alignment.CenterVertically) { stepDay();camera() }
            } else Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                stepDay()
                camera()
            }
        }
    }
    val imageLabel=ui.text("聚落图，点按查看建筑")
    val postcard:@Composable (Modifier)->Unit = { modifier->
        Box(modifier,contentAlignment=Alignment.Center) {
            val surface=Modifier.aspectRatio(1f,matchHeightConstraintsFirst=landscape)
                .testTag("village-album").background(colors.surfaceVariant).border(1.dp,colors.outlineVariant)
                .pointerInput(album){detectTapGestures { pos->
                    stop()
                    val picked=still?.frame?.pick(pos.x/size.width,pos.y/size.height)
                    val index=picked?.let{book.plots.getOrNull(it)?.index}
                    selected=if(selected==index)null else index
                }}
                .pointerInput(album){
                    // Allow vertical sheet scrolling with 1 finger when zoom == 1f; claim pan only when zoomed or multi-touch pinching.
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.filter { it.pressed }
                            if (active.size >= 2) {
                                val p0 = active[0].position; val p1 = active[1].position
                                val prev0 = active[0].previousPosition; val prev1 = active[1].previousPosition
                                val prevDist = (prev0 - prev1).getDistance()
                                val curDist = (p0 - p1).getDistance()
                                val ratio = if (prevDist > 1f) curDist / prevDist else 1f
                                val delta = ((p0 + p1) * 0.5f) - ((prev0 + prev1) * 0.5f)
                                zoom = (zoom * ratio).coerceIn(1f, 4f)
                                val bound = (zoom - 1f) * .5f
                                pan = Offset((pan.x + delta.x / size.width).coerceIn(-bound, bound), (pan.y + delta.y / size.height).coerceIn(-bound, bound))
                                active.forEach { it.consume() }
                            } else if (active.size == 1 && zoom > 1.01f) {
                                val delta = active[0].position - active[0].previousPosition
                                if (delta != Offset.Zero) {
                                    val bound = (zoom - 1f) * .5f
                                    pan = Offset((pan.x + delta.x / size.width).coerceIn(-bound, bound), (pan.y + delta.y / size.height).coerceIn(-bound, bound))
                                    active[0].consume()
                                }
                            }
                        }
                    }
                }
            if(picture==null)Box(surface,contentAlignment=Alignment.Center){NativeBusy(Modifier.size(28.dp))}
            else Canvas(surface.semantics { contentDescription=imageLabel;role=Role.Image }) {
                val frame=still?.frame ?: return@Canvas
                drawImage(frame.pixels.asImageBitmap(),dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
            }
        }
    }
    val timeline:@Composable ()->Unit = {
        Column(Modifier.fillMaxWidth()){
            NativeAlbumTimeline(minDay,maxDay,visible,date,book.milestones,::seek)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween){
                FormalTextAction(ui.text(if(playing)"暂停" else if(fraction>0f&&fraction<1f)"继续播放" else "播放 15 秒"),if(playing)"pause" else "play",{
                    if(playing)stop() else {
                        if(fraction>=1f)fraction=0f
                        selected=null;highlight=false;playing=true
                    }
                },Modifier.weight(1f,fill=false))
                FormalTextAction(ui.text(when{
                    highlight->"关闭高亮"
                    range&&day==end->"所选时段新增"
                    else->"近 7 天新增"
                }),"cube",{highlight=!highlight},Modifier.weight(1f,fill=false),enabled=!playing)
            }
            if(from!=null){
                val built=book.plots.count {it.born in from..day}
                val improved=book.plots.count {it.added(from,day)>0}
                NativeText(ui.text("新建 {0} 栋 · 推进 {1} 栋",built,improved),NativeTextRole.CAPTION,accent=true)
            }
        }
    }
    val selection:@Composable ()->Unit = {
        if(focus!=null && !playing) {
            val progress=focus.progress(visible)
            Row(Modifier.fillMaxWidth().testTag("album-selection"),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                val label=focus.title+"  ·  "+(progress/100f).toString().removeSuffix(".0")+"%"
                NativeText(label,NativeTextRole.BODY,Modifier.weight(1f),accent=true,maxLines=2)
                archives[focus.buildingId]?.let { archive->
                    FormalTextAction(ui.text("查看档案"),"archive",{onArchive(archive)})
                }
            }
        }
    }
    if(landscape) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            val side=minOf(200.dp,layout.contentHeight*.49f)
            postcard(Modifier.size(side))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                dateBar()
                timeline()
                selection()
            }
        }
    } else {
        dateBar()
        val maxSide=(layout.contentHeight*.32f).coerceIn(164.dp,300.dp)
        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            postcard(Modifier.fillMaxWidth().heightIn(max=maxSide))
            if(focus==null) NativeText(imageLabel,NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        }
        timeline()
        selection()
    }
    if(focus!=null&&!playing){
            val events=focus.days.filter{it.date in (from?:visible)..visible}
            if(events.isNotEmpty()){
                val subjects=events.flatMap{it.subjects}.distinct().joinToString(" · ")
                val work=formatDuration(events.sumOf{it.durationMs})
                NativeText(listOf(work,subjects).filter{it.isNotBlank()}.joinToString("  ·  "),NativeTextRole.CAPTION,maxLines=4)
            }
    } else if(landscape) NativeText(imageLabel,NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
    if(book.incomplete)NativeText(ui.text("部分旧进度只在有记录的日期显示。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
    NativeSegments(AlbumSky.entries.map{it to ui.text(when(it){
            AlbumSky.CLEAR->"晴";AlbumSky.SUNSET->"黄昏";AlbumSky.NIGHT->"夜晚";AlbumSky.RAIN->"雨";AlbumSky.SNOW->"雪"
        })},sky,{sky=it})
    AlbumSave(album,target,!playing)
}

@Composable private fun AlbumSave(album:SettlementAlbum,target:AlbumView,enabled:Boolean){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val ui=LocalNativeUi.current
    var progress by remember{mutableIntStateOf(-1)}
    var message by remember{mutableStateOf("")}
    var failed by remember{mutableStateOf(false)}
    var job by remember{mutableStateOf<Job?>(null)}
    val date=LocalDate.ofEpochDay(target.day).toString()
    fun write(uri:Uri?,movie:Boolean) {
        if(uri==null || progress>=0)return
        progress=0;message="";failed=false
        job=scope.launch {
            try{
                withContext(Dispatchers.IO){
                    val resolver=context.contentResolver
                    if(movie){
                        val temp=File.createTempFile("settlement-", ".mp4",context.cacheDir)
                        try{
                            AlbumExport.movie(album,target,temp,{!isActive}){progress=it}
                            ensureActive()
                            checkNotNull(resolver.openOutputStream(uri,"wt")).use{out-> temp.inputStream().use{it.copyTo(out)} }
                        }finally{temp.delete()}
                    }else checkNotNull(resolver.openOutputStream(uri,"wt")).use{AlbumExport.postcard(album,target,date,it)}
                }
                message="已保存"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failed=true;message=AppErrorMapper.fromThrowable(e,AppErrorCode.WORLD_ALBUM_EXPORT).message(ui.language)}
            catch(_:OutOfMemoryError){failed=true;message=AppError(AppErrorCode.STORAGE_OOM).message(ui.language)}
            finally { progress=-1;job=null }
        }
    }
    val card=rememberLauncherForActivityResult(CreateDocument("image/png")){write(it,false)}
    val movie=rememberLauncherForActivityResult(CreateDocument("video/mp4")){write(it,true)}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
        if(progress>=0){
            NativeBusy(Modifier.size(24.dp))
            FormalProgress(progress,max=100,modifier=Modifier.weight(1f),height=8.dp,spacing=3.dp)
            NativeText("$progress%",NativeTextRole.BODY)
            FormalTextAction(ui.text("取消"),"close",{job?.cancel()})
        }else {
            val buttons:@Composable (Modifier)->Unit = { modifier ->
                NativeAction(ui.text("保存明信片"),{card.launch("blockcolc-$date.png")},modifier,enabled=enabled,primary=false,icon="export")
                NativeAction(ui.text("导出短片"),{movie.launch("blockcolc-$date.mp4")},modifier,enabled=enabled,icon="export")
            }
            if(LocalDensity.current.fontScale>1.3f) {
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)) { buttons(Modifier.fillMaxWidth()) }
            } else buttons(Modifier.weight(1f))
        }
    }
    if(message.isNotEmpty())NativeText(if(failed) message else ui.text(message),NativeTextRole.CAPTION,
        color=if(failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
