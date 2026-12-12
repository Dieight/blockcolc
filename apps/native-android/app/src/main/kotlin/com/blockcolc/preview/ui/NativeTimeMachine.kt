package com.blockcolc.preview.ui

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.BuildingArchive
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.*
import kotlinx.coroutines.*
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
        NativeAlbumPanel(book,s.blueprints,day ?: LocalDate.parse(first).toEpochDay(),
            day ?: LocalDate.parse(last).toEpochDay(),focusIndex=plot?.index,
            archives=byId,onArchive=onArchive)
    }
}

/** A friend's album is a single public snapshot. This UI gets neither their
 * backup nor any local task titles from the remote account. */
@Composable internal fun NativeAlbumPanel(book:SettlementHistory,library:NativeBlueprintLibrary,
                                          start:Long=book.today,end:Long=book.today,visit:Boolean=false,
                                          focusIndex:Long?=null,archives:Map<String,BuildingArchive> = emptyMap(),
                                          onArchive:(BuildingArchive)->Unit={}) {
    val ui=LocalNativeUi.current
    if(book.plots.isEmpty()){
        NativeText(ui.text("聚落中还没有建筑"),NativeTextRole.BODY)
        return
    }
    var album by remember(book,library){ mutableStateOf<SettlementAlbum?>(null) }
    var failed by remember(book){ mutableStateOf(false) }
    var attempt by remember{ mutableIntStateOf(0) }
    LaunchedEffect(book,library,attempt) {
        failed=false
        try {
            album=withContext(Dispatchers.Default){
                val assets=if(visit)NativeBlueprintLibrary(library.items.filter { it.original }) else library
                SettlementAlbum.prepare(SettlementBoard.build(book,assets,dateStreets=true,cancelled={!isActive})){!isActive}
            }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){failed=true}
    }
    val loaded=album
    if(failed) NativeAction(ui.text("重新读取聚落"),{attempt++},icon="reset",primary=false)
    else if(loaded==null) Box(Modifier.fillMaxWidth().height(180.dp),contentAlignment=Alignment.Center){NativeBusy(Modifier.size(32.dp))}
    else AlbumViewer(loaded,start,end,visit,focusIndex,archives,onArchive)
}

private data class AlbumStill(val view:AlbumView,val frame:AlbumFrame)

@Composable private fun AlbumViewer(
    album:SettlementAlbum,start:Long,end:Long,visit:Boolean,focusIndex:Long?,
    archives:Map<String,BuildingArchive>,onArchive:(BuildingArchive)->Unit,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val book=album.book
    val minDay=book.beginning
    val maxDay=book.today
    val range=start<end && end>=minDay
    var day by rememberSaveable { mutableLongStateOf(end.coerceIn(minDay,maxDay)) }
    var highlight by rememberSaveable { mutableStateOf(range) }
    var angle by rememberSaveable { mutableIntStateOf(0) }
    var sky by rememberSaveable { mutableStateOf(AlbumSky.CLEAR) }
    var selected by rememberSaveable { mutableStateOf(focusIndex) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var playing by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var still by remember(album) { mutableStateOf<AlbumStill?>(null) }
    val from=if(!highlight || visit)null else if(range && day==end)start else max(day-6,minDay)
    val target=AlbumView(day,angle=angle,sky=sky,highlightFrom=from,selected=selected,zoom=zoom,panX=pan.x,panY=pan.y)
    val liveTarget by rememberUpdatedState(target)
    LaunchedEffect(album,playing,if(playing)null else target) {
        val zero=SystemClock.elapsedRealtime()-(fraction*AlbumExport.SECONDS*1000L).roundToLong()
        val scratch=if(playing)withContext(Dispatchers.Default) { SettlementAlbum.Scratch(480,480) } else null
        do {
            val before=SystemClock.elapsedRealtime()
            val f=((before-zero)/(AlbumExport.SECONDS*1000f)).coerceIn(0f,1f)
            val v=if(playing)album.playback(f,liveTarget)else target
            val shot=withContext(Dispatchers.Default) {
                if(scratch==null) album.frame(v) else {
                    val f=album.frame(v,480,480,scratch=scratch)
                    AlbumFrame(f.pixels.copy(android.graphics.Bitmap.Config.ARGB_8888,false),f.targets.copyOf())
                }
            }
            still=AlbumStill(v,shot)
            if(!playing)break
            fraction=f
            if(f>=1f){day=maxDay;playing=false;break}
            delay((70L-(SystemClock.elapsedRealtime()-before)).coerceAtLeast(1L))
        } while(isActive)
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
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            if(visit) NativeText(ui.text("访客视角"),NativeTextRole.SECTION,Modifier.weight(1f))
            else {
                NativeIconAction(ui.text("前一天"),"minus",{seek(day-1)},enabled=day>minDay&&!playing)
                NativeText(date,NativeTextRole.SECTION,Modifier.weight(1f),maxLines=1)
                NativeIconAction(ui.text("后一天"),"plus",{seek(day+1)},enabled=day<maxDay&&!playing)
            }
            NativeIconAction(ui.text("旋转 90°"),"reset",{angle=(angle+1)%4})
            NativeIconAction(ui.text("重置视角"),"map",{angle=0;zoom=1f;pan=Offset.Zero})
        }
    }
    val imageLabel=ui.text("聚落图，点按查看建筑")
    val latest by rememberUpdatedState(picture)
    val postcard:@Composable (Modifier)->Unit = { modifier->
        Box(modifier,contentAlignment=Alignment.Center) {
            val surface=Modifier.aspectRatio(1f,matchHeightConstraintsFirst=landscape)
                .testTag("village-album").background(colors.surfaceVariant)
                .pointerInput(album){detectTapGestures { pos->
                    stop()
                    val picked=latest?.pick(pos.x/size.width,pos.y/size.height)
                    val index=picked?.let{book.plots.getOrNull(it)?.index}
                    selected=if(selected==index)null else index
                }}
                .pointerInput(album){detectTransformGestures { _,delta,ratio,_->
                    zoom=(zoom*ratio).coerceIn(1f,4f)
                    val bound=(zoom-1)*.5f
                    pan=Offset((pan.x+delta.x/size.width).coerceIn(-bound,bound),(pan.y+delta.y/size.height).coerceIn(-bound,bound))
                }}
            if(picture==null)Box(surface,contentAlignment=Alignment.Center){NativeBusy(Modifier.size(28.dp))}
            else Image(picture.pixels.asImageBitmap(),imageLabel,surface)
        }
    }
    val timeline:@Composable ()->Unit = {
        val duration=(maxDay-minDay).toFloat()
        val dateLabel=ui.text("回看日期")
        Column(Modifier.fillMaxWidth()){
            Canvas(Modifier.fillMaxWidth().height(9.dp).padding(horizontal=10.dp)){
                for(t in book.milestones) {
                    val x=(t-minDay)/duration*size.width
                    drawLine(colors.primary.copy(alpha=.55f),Offset(x,0f),Offset(x,size.height),2.dp.toPx())
                }
            }
            Slider((visible-minDay)/duration,{seek(minDay+(it*duration).roundToLong())},
                Modifier.fillMaxWidth().testTag("time-machine-date").semantics{contentDescription=dateLabel;stateDescription=date})
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                FormalTextAction(ui.text(if(playing)"暂停" else if(fraction>0f&&fraction<1f)"继续播放" else "播放 15 秒"),if(playing)"close" else "play",{
                    if(playing)stop() else {
                        if(fraction>=1f)fraction=0f
                        selected=null;highlight=false;playing=true
                    }
                })
                Spacer(Modifier.weight(1f))
                FormalTextAction(ui.text(when{
                    highlight->"关闭高亮"
                    range&&day==end->"所选时段新增"
                    else->"近 7 天新增"
                }),"cube",{highlight=!highlight},enabled=!playing)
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
                val label=(if(visit)ui.text(focus.title) else focus.title)+"  ·  "+(progress/100f).toString().removeSuffix(".0")+"%"
                NativeText(label,NativeTextRole.BODY,Modifier.weight(1f),accent=true,maxLines=2)
                if(!visit) archives[focus.buildingId]?.let { archive->
                    FormalTextAction(ui.text("查看档案"),"map",{onArchive(archive)})
                }
            }
        }
    }
    if(landscape && !visit) {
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
        postcard(Modifier.fillMaxWidth().heightIn(max=if(landscape)236.dp else 410.dp))
        if(!visit) timeline()
        selection()
    }
    if(focus!=null&&!playing){
        if(!visit){
            val events=focus.days.filter{it.date in (from?:visible)..visible}
            val subjects=events.flatMap{it.subjects}.distinct().joinToString(" · ")
            val work=formatDuration(events.sumOf{it.durationMs})
            NativeText(listOf(work,subjects).filter{it.isNotBlank()}.joinToString("  ·  "),NativeTextRole.CAPTION,maxLines=4)
        }
    }else if(!playing){
        NativeText(imageLabel,NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
    }
    if(book.incomplete&&!visit)NativeText(ui.text("部分旧进度只在有记录的日期显示。"),NativeTextRole.CAPTION)
    NativeSegments(AlbumSky.entries.map{it to ui.text(when(it){
            AlbumSky.CLEAR->"晴";AlbumSky.SUNSET->"黄昏";AlbumSky.NIGHT->"夜晚";AlbumSky.RAIN->"雨";AlbumSky.SNOW->"雪"
        })},sky,{sky=it})
    AlbumSave(album,target,visit,!playing)
}

@Composable private fun AlbumSave(album:SettlementAlbum,target:AlbumView,visit:Boolean,enabled:Boolean){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val ui=LocalNativeUi.current
    var progress by remember{mutableIntStateOf(-1)}
    var message by remember{mutableStateOf("")}
    var job by remember{mutableStateOf<Job?>(null)}
    val date=LocalDate.ofEpochDay(target.day).toString()
    fun write(uri:Uri?,movie:Boolean) {
        if(uri==null || progress>=0)return
        progress=0;message=""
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
            catch(_:Exception){message="导出失败，请检查空余空间或重试。"}
            finally { progress=-1;job=null }
        }
    }
    val card=rememberLauncherForActivityResult(CreateDocument("image/png")){write(it,false)}
    val movie=rememberLauncherForActivityResult(CreateDocument("video/mp4")){write(it,true)}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
        if(progress>=0){
            NativeBusy(Modifier.size(24.dp))
            NativeText("$progress%",NativeTextRole.BODY,Modifier.weight(1f))
            FormalTextAction(ui.text("取消"),"close",{job?.cancel()})
        }else {
            NativeAction(ui.text("保存明信片"),{card.launch("blockcolc-$date.png")},Modifier.weight(1f),enabled=enabled,primary=visit,icon="export")
            if(!visit)NativeAction(ui.text("导出短片"),{movie.launch("blockcolc-$date.mp4")},Modifier.weight(1f),enabled=enabled,icon="export")
        }
    }
    if(message.isNotEmpty())NativeText(ui.text(message),NativeTextRole.CAPTION)
}
