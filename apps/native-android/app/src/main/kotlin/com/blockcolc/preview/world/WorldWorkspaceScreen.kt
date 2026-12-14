package com.blockcolc.preview.world

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.blockcolc.presentation.TimerSurface
import com.blockcolc.preview.*
import com.blockcolc.preview.ui.NativeBackdrop
import androidx.compose.runtime.saveable.rememberSaveable
import com.blockcolc.preview.ui.durationBuildingLabel
import com.blockcolc.preview.ui.rememberFriendHouses
import com.blockcolc.preview.updates.NativeUpdateController
import com.blockcolc.updates.UpdateView
import com.blockcolc.preview.ui.NativePageMemory
import com.blockcolc.preview.ui.NativePageState
import com.blockcolc.preview.ui.NativePageScroll
import com.blockcolc.preview.ui.NativeReportPanel
import com.blockcolc.preview.ui.NativeRequestError
import com.blockcolc.preview.ui.NativeStatisticsPage
import com.blockcolc.preview.ui.rememberNativeRequest
import com.blockcolc.preview.ui.LocalDateCountdownPreference
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeSystemBars
import com.blockcolc.preview.ui.friendLiveStatus
import com.blockcolc.world.*
import android.view.View
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class WorkspaceViewport(
    val visible:Boolean, val retain:Boolean, val cover:Boolean, val quality:String, val modifier:Modifier,
    val scene:WorldInterfaceScene?=null, val onAction:(String)->Unit={}, val onView:(View,WorldInterfaceControls)->Unit={_,_->},
    val onReady:(Boolean)->Unit={}, val onFailure:()->Unit={}, val onPrepared:(Boolean)->Unit={},
    val inputEnabled:Boolean=true, val openingPose:WorldOpeningArt?=null,
    val rememberedOpening:WorldInterfaceScene?=null
)

private data class WorldInputSurface(val view:View,val controls:WorldInterfaceControls)

internal class WorldWorkspaceMemory(private val newNote:MutableState<TextFieldValue>, val report:MutableState<com.blockcolc.presentation.ReportDraft>) {
    var draft by mutableStateOf(WorldWorkspaceDraft())
    var edit by mutableStateOf<WorldHostAction?>(null)
    var text by mutableStateOf("")
    var textPage by mutableIntStateOf(-1)
    fun start(request:WorldHostAction) {
        edit=request
        textPage=-1
        text=if(request.id=="text/note-add" && request.initial.isEmpty())newNote.value.text else request.initial
    }
    fun updateText(value:String){
        text=value
        if (edit?.kind == "text" && draft.message.isNotBlank()) draft = draft.copy(message = "")
        textPage=-1
        if(edit?.id=="text/note-add")newNote.value=TextFieldValue(value,TextRange(value.length))
    }
    var savingNewNote:String?=null
    fun confirmNote(id:String,saved:Boolean) {
        if(id!=savingNewNote)return
        if(saved)newNote.value=TextFieldValue()
        savingNewNote=null
    }
    fun dismiss() { edit=null; text="" }
}

@Composable internal fun WorldWorkspaceScreen(
    s:WorkspaceUiState, runtime:PreviewRuntime, interaction:NativeWorldInteractionState,
    pageSelection:MutableState<String>, foreground:Boolean, backdrop:NativeBackdrop,
    onImport:()->Unit, onExport:()->Unit, onInteractive:(Boolean)->Unit,
    viewport:@Composable (WorkspaceViewport)->Unit, memory:WorldWorkspaceMemory, cachedOpening:WorldOpeningArt?=null,
    cloud: NativeCloudController, cloudView: CloudView,
    updates: NativeUpdateController, updateView: UpdateView,
    interrupted: Boolean, showAbout: () -> Unit,
    settings: (@Composable (onAccount: () -> Unit) -> Unit)? = null
) {
    val context=LocalContext.current
    val account = cloudView.account?.optString("id")
    val sheets = remember(runtime, account, s.generation) { WorldNativeSheets() }
    val brief = remember(updates.brief.presentation) { mutableStateOf(false) }
    val construction = cloudView.duration?.visibleFor(account, runtime.committedWorld?.identity?.database, s.generation)
        ?: LocalDurationConstruction.current
    // Only the read-only tour sees these private buildings. The real reports,
    // calendar, storage and project switches continue to receive the original s.
    val ui = LocalNativeUi.current
    val tour = remember(s.workspace, construction, ui.language) {
        s.workspace?.withDisplayCredits(construction?.buildings.orEmpty()) { ui.durationBuildingLabel(it) }
    }
    val tourState = if (tour === s.workspace) s else s.copy(workspace = tour)
    LaunchedEffect(s.ready){if(s.ready)cloud.start()}
    LaunchedEffect(cloud,foreground){cloud.foreground(foreground)}
    val post=remember(runtime){WorldPostOffice()}
    var surface by remember{mutableStateOf<WorldInputSurface?>(null)}
    val page by pageSelection
    val english=s.preferences.language=="en"
    val countdown=WorldCountdown(LocalDateCountdownPreference.current,english)
    val settingsScroll=remember(s.generation){ScrollState(0)}
    val settingsMemory=remember(s.generation){NativePageMemory()}
    val statisticsScroll=remember(s.generation){ScrollState(0)}
    val statisticsMemory=remember(s.generation){NativePageMemory()}
    val reportRequest=rememberNativeRequest(s)
    val today=s.workspace?.today?.let{java.time.LocalDate.parse(it)}?:java.time.LocalDate.now()
    val sites=listOf("timer","tasks","statistics","friends","study","settings")
    val movingClock=s.timer?.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST)
    var frameReady by remember{mutableStateOf(false)}
    var geometryReady by remember{mutableStateOf(false)}
    var openingReleased by remember(s.generation){mutableStateOf(false)}
    var openingFailed by remember(s.generation){mutableStateOf(false)}
    var returningFromGallery by remember(s.generation){mutableStateOf(false)}
    val openingCache=remember(context.applicationContext){WorldOpeningCache.get(context)}
    val preparedOpening by openingCache.prepared.collectAsState()
    val openingStamp by runtime.openingStamp.collectAsState()
    val quality=s.preferences.lightingQuality
    val openingQuality=if(quality=="auto")remember(context){automaticQuality(context)}else quality
    val openingLook=WorldOpeningLook.from(s.preferences.worldDisplayMode,s.preferences.singleBuildingBackdrop)
    val celebrations = runtime.celebrations
    val safeToCelebrate = !interrupted && !brief.value && !sheets.visible && foreground && frameReady && openingReleased && !movingClock && page == "timer" &&
        s.reportPool == null && !s.busy && s.error == null && !s.refreshRequired &&
        memory.edit == null && memory.draft.section.isEmpty()
    val presenting = celebrations.presenting
    LaunchedEffect(celebrations.version, safeToCelebrate, presenting) {
        if (safeToCelebrate && presenting == null) celebrations.present(worldReady = true, allowMilestone = true)
    }
    val celebration = remember(presenting, english) {
        presenting?.let { burst ->
            val label = when (burst.kind) {
                com.blockcolc.presentation.CelebrationKind.BIRTHDAY -> if (english) "Happy birthday" else "生日快乐"
                com.blockcolc.presentation.CelebrationKind.BUILDING,
                com.blockcolc.presentation.CelebrationKind.BUILDING_PREVIEW -> if (english) "Building completed" else "建筑落成"
                com.blockcolc.presentation.CelebrationKind.ACHIEVEMENT -> if (english) "Achievement unlocked" else "达成新成就"
                else -> if (english) "Daily goal reached" else "今日目标达成"
            }
            WorldInterfaceObject("celebration/" + burst.serial, WorldInterfaceRole.METER, label, burst.completion?.title.orEmpty())
        }
    }
    LaunchedEffect(presenting, safeToCelebrate) {
        if (presenting == null || !safeToCelebrate) return@LaunchedEffect
        com.blockcolc.preview.ui.NativeTactileAudio.chime(context)
        delay(3200)
        celebrations.finish(presenting.serial)
    }
    // The first frame of a new phase must use its own clock sample. The idle screen
    // may have been on display for minutes before the user starts this session.
    val phaseClock = remember(runtime, page, foreground, s.timer?.surface, s.timer?.deadline, s.timer?.extensionStartedAt) {
        mutableLongStateOf(runtime.focusNow())
    }
    var now by phaseClock
    // A saved end time is live even while its first round has not started. Keep
    // movingClock reserved for active focus/rest navigation and interruption rules.
    val clockOrigin = remember(s.timer) { s.timer?.worldClockOrigin() }
    LaunchedEffect(phaseClock, clockOrigin) {
        if (!foreground || page != "timer" || clockOrigin == null) return@LaunchedEffect
        while (true) {
            val instant = runtime.focusNow()
            now = instant
            if (instant >= clockOrigin && s.timer?.extensionStartedAt == null) break
            delay(1000L - Math.floorMod(instant - clockOrigin, 1000L))
        }
    }
    LaunchedEffect(foreground, page, account, sheets.directory, cloudView.account?.optBoolean("friendsEnabled")) {
        if(page=="friends" && foreground && !sheets.directory && cloudView.account?.optBoolean("friendsEnabled")==true){
            while(true){cloud.refreshFriends();delay(10000)}
        }
    }
    val friends=remember(cloudView.friends,cloudView.friendOrder,english){
        cloudView.friends.sortedBy{cloudView.friendOrder.indexOf(it.optString("id")).let{pos->if(pos<0)Int.MAX_VALUE else pos}}.map{row->
            val live=friendLiveStatus(row,runtime.focusNow())
            val status=when{
                row.optString("status")=="pending"->if(english)"Pending" else "待接受"
                live.focusing->if(english)"Focusing" else "专注中"
                live.idle->if(english)"Idle" else "空闲"
                else->""
            }
            WorldFriendRow(row.optString("id"),row.optString("name"),status)
        }
    }
    val shared=memory.report.value.takeIf{it.planId.isNotEmpty() && it.planId==s.reportPool?.planId}
    val sharedTask=LocalSelectedFocusTask.current
    val previousDraft=memory.draft
    val editing=WorldWorkspaceActions.expireFocusQuestion(previousDraft,s.timer)
    if (editing !== previousDraft) SideEffect {
        if (memory.draft === previousDraft) memory.draft=editing
    }
    val task=if(page=="timer"&&editing.section.isEmpty()&&(editing.project==null||editing.project==s.activeProject))
        sharedTask?.value?:editing.task else editing.task
    val currentDraft=editing.copy(report=shared?:editing.report,task=task)
    val base=remember(page,tourState,currentDraft,now,friends,cloudView.account){
        WorldWorkspaceProjection.scene(page,tourState,currentDraft,now,friends,cloudView.account?.optBoolean("friendsEnabled")==true)
    }
    val request=memory.edit
    val content=when {
        request!=null->{
            val display=if(request.id=="cloud/password")"•".repeat(memory.text.length.coerceAtMost(8)) else memory.text
            val pages=worldTextPages(display);val index=if(memory.textPage<0)pages.lastIndex else memory.textPage.coerceAtMost(pages.lastIndex)
            base.copy(title=request.label,shot=WorldInterfaceShot.STANDARD,timeScale=null,objects=buildList{
                add(WorldInterfaceObject("input",WorldInterfaceRole.DISPLAY,request.label,pages[index]))
                if(index>0)add(WorldInterfaceObject("input/previous",WorldInterfaceRole.ACTION,if(english)"Previous" else "前一段",action="input/previous"))
                if(index<pages.lastIndex)add(WorldInterfaceObject("input/next",WorldInterfaceRole.ACTION,if(english)"Next" else "后一段",action="input/next"))
                add(WorldInterfaceObject("input/save",WorldInterfaceRole.ACTION,if(english)"Save" else "保存",action="input/save"))
                add(WorldInterfaceObject("input/cancel",WorldInterfaceRole.ACTION,if(english)"Cancel" else "取消",action="input/cancel"))
            })
        }
        post.route.isNotEmpty()->post.scene(base,cloudView,english)
        else->countdown.scene(base,currentDraft,today)
    }
    val burst=celebration?.takeIf{safeToCelebrate}
    val scene=if(burst==null)content else content.copy(objects=content.objects+burst)
    val quickPlan = page == "timer" && currentDraft.section == "plan" && request == null &&
        scene.shot in setOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED)
    val choice = request == null && post.route.isEmpty() && scene.isFloatingChoice(currentDraft.section)
    val floating = choice || quickPlan
    val pageDepth = if (floating) WorldPageDepth.WORLD
        else WorldPageDepth.from(scene,currentDraft.section,request!=null,post.route.isNotEmpty())
    val activeSheet=com.blockcolc.preview.ui.LocalNativeSheetPortal.current?.top
    val unobstructed = activeSheet == null && !interrupted && !sheets.visible && !brief.value
    val routeKey=listOf(page,currentDraft.section,request?.id.orEmpty(),post.route,post.friendId).joinToString("/")
    val rememberedOpening=remember(s,now){WorldWorkspaceProjection.scene("timer",s,WorldWorkspaceDraft(),now)}
    val startupScene = if (!openingReleased && page != "timer") rememberedOpening else scene
    val worldScene=if(openingReleased)scene else startupScene
    // Opening a choice must not fly the focus camera back to the generic list shot.
    val renderScene=if (choice && page == "timer" && activeSheet == null)
        WorldWorkspaceProjection.scene(page, tourState, currentDraft.copy(section = ""), now)
    else if(pageDepth==WorldPageDepth.WORLD&&activeSheet==null&&!choice)worldScene
        else worldScene.copy(objects=emptyList(),timeScale=null)
    val changingWorld=openingReleased&&!openingFailed&&(backdrop.replacingWorld||
        backdrop.requestedSettlement!=null||backdrop.requestedQuality!=null||
        backdrop.requestedNarrative!=null||backdrop.requestedBackdrop!=null)
    val worldInput=unobstructed && !floating && openingReleased && frameReady && !changingWorld && !openingFailed && pageDepth==WorldPageDepth.WORLD
    // A measured, local clock is already usable while the GPU is building the town.
    // World controls continue to require a presented frame. Never queue an early hit.
    val earlyClock = unobstructed && !openingReleased && s.ready && foreground && page == "timer" &&
        !openingFailed && !floating && pageDepth == WorldPageDepth.WORLD
    // A replacement surface or a modal can revoke input before Android sends CANCEL.
    LaunchedEffect(worldInput, earlyClock) {
        if (!worldInput && !earlyClock && memory.draft.previewMinutes != null) {
            memory.draft = memory.draft.copy(previewMinutes = null)
        }
    }
    val holdGalleryExit=returningFromGallery&&page=="statistics"&&currentDraft.section.isEmpty()&&
        !openingFailed&&!LocalNativeUi.current.reduceMotion
    LaunchedEffect(returningFromGallery,holdGalleryExit,surface) {
        if(!returningFromGallery)return@LaunchedEffect
        if(holdGalleryExit)withTimeoutOrNull(3_200){
            while(surface?.controls?.settledInterfaceShot()!=WorldInterfaceShot.STANDARD)delay(32)
        }
        returningFromGallery=false
    }

    fun travel(key:String){
        if(key !in sites)return
        post.close();memory.dismiss()
        pageSelection.value=key
        if(key=="study"){
            if(!interaction.indoors)interaction.toggleInterior()
        }else interaction.exitInterior()
    }
    fun apply(outcome:WorldWorkspaceOutcome){
        if(scene.shot==WorldInterfaceShot.GALLERY&&page=="statistics"&&outcome.draft.section.isEmpty())
            returningFromGallery=true
        memory.draft=outcome.draft
        outcome.draft.report?.takeIf{it.planId==s.reportPool?.planId}?.let{memory.report.value=it}
        val host=outcome.host?:return
        when(host.kind){
            "page"->travel(host.id)
            "text"->memory.start(host)
            "file-import"->onImport()
            "file-export"->onExport()
            "friend" -> {
                val accepted = cloudView.friends.any {
                    it.optString("id") == host.id && it.optString("status") == "accepted"
                }
                if (accepted) sheets.friends(host.id) else post.enter(host.id)
            }
            "account"->post.enter()
            "building"->{
                val target=s.workspace?.memories?.buildings?.firstOrNull{it.projectId==host.id}?.id?:host.id
                interaction.exitInterior()
                interaction.focusWithoutMemory(target)
                travel("timer")
            }
            "room-item"->surface?.controls?.focusFurniture(host.id)
        }
    }
    fun saveInput(){
        val input=memory.edit?:return
        if(input.id.startsWith("countdown/")){
            memory.draft=countdown.submit(input.id,memory.text,memory.draft)
            memory.dismiss()
            return
        }
        if(input.id.startsWith("cloud/")){
            if(post.submit(input.id,memory.text,cloud))memory.dismiss()
            return
        }
        val result=WorldWorkspaceProjection.commitText(input,memory.text,s,memory.draft,runtime)
        if(input.id=="text/note-add"&&result.draft.pending!=null)memory.savingNewNote=result.draft.pending
        memory.dismiss()
        apply(result)
    }
    fun action(raw:String){
        val primary=if(s.reportPool!=null)"report/save" else if(movingClock)"open/end" else if(scene.shot==WorldInterfaceShot.QUICK)"time/arm" else "timer/start"
        val id=when(raw){
            "gesture/next","gesture/previous"->{
                if(memory.edit!=null||post.route.isNotEmpty())return
                val delta=if(raw=="gesture/next")1 else -1
                if(page=="statistics"&&memory.draft.section in setOf("gallery", "gallery-detail")){
                    if(delta>0)"gallery/next"else"gallery/previous"
                } else if (page == "statistics" && memory.draft.section.isEmpty()) {
                    if (delta > 0) "week/next" else "week/prev"
                } else return
            }
            "gesture/primary"->if(memory.edit!=null)"input/save" else primary
            "gesture/overview"->if (scene.shot == WorldInterfaceShot.GALLERY) "gallery/exit"
                else if (scene.shot == WorldInterfaceShot.QUICK || scene.shot == WorldInterfaceShot.ARMED) "overview/open" else return
            "gesture/detail"->when(page){
                "timer"->if(movingClock)"open/end" else "overview/open"
                "tasks"->"open/projects"
                "statistics"->"open/totals"
                "friends"->"account/open"
                "study"->"open/achievements"
                else->"settings/appearance"
            }
            "gesture/back"->when{
                memory.edit!=null->"input/cancel"
                post.route.isNotEmpty()->"cloud/back"
                memory.draft.section=="gallery-detail"->"gallery/details"
                memory.draft.section=="gallery"->"gallery/exit"
                memory.draft.section=="overview"->"overview/back"
                memory.draft.section.isNotEmpty()->"back"
                page!="timer"&&memory.draft.fromOverview->"overview/open"
                page=="timer"&&memory.draft.armed&&s.timer?.surface==TimerSurface.IDLE->{
                    memory.draft=memory.draft.copy(armed=false,previewMinutes=null)
                    return
                }
                page=="timer"&&movingClock->"open/end"
                page=="timer"&&s.reportPool!=null->"overview/open"
                interaction.cameraMoved || page=="timer"->{
                    if(openingReleased){
                        surface?.controls?.reframeInterface()
                        interaction.clearCameraMoved()
                    }
                    return
                }
                else->"nav/timer"
            }
            else->raw
        }
        if (!openingReleased && (
            !earlyClock && (id == "timer/start" || id.startsWith("time/")) ||
            id in setOf("start", "overview/open", "settings/world", "room/inspect") ||
            id.startsWith("building/") || id.startsWith("gallery/") || id.startsWith("furniture/"))) return
        if(id=="input/save"){saveInput();return}
        if(id in setOf("input/previous","input/next")&&request!=null){
            val last=worldTextPages(memory.text).lastIndex
            val index=if(memory.textPage<0)last else memory.textPage
            memory.textPage=(index+if(id=="input/next")1 else -1).coerceIn(0,last)
            return
        }
        if(id=="input/cancel"){
            if(memory.edit?.kind == "text") memory.draft = memory.draft.copy(message = "")
            memory.dismiss()
            return
        }
        if(id.startsWith("cloud/")){post.activate(id,cloud,cloudView,english)?.let(memory::start);return}
        val scrub=scene.timeScale!=null && (id.startsWith("time/preview/")||id.startsWith("time/commit/")||id=="time/cancel")
        val gestureTravel = raw.startsWith("gesture/") && (
            id.startsWith("nav/") || id == "overview/open" ||
            id == "overview/back" && scene.shot == WorldInterfaceShot.OVERVIEW ||
            id.startsWith("gallery/") && scene.shot == WorldInterfaceShot.GALLERY ||
            id.startsWith("week/") && page == "statistics" && memory.draft.section.isEmpty())
        val spatialHit = scene.acceptsSpatialHit(id) { picked ->
            tourState.workspace?.memories?.buildings?.any { it.id == picked } == true
        }
        val days=if(id.startsWith("day-range/"))id.split('/').drop(1) else emptyList()
        val dateRange=days.size==2 && days.all{day->scene.objects.any{it.id=="day/"+day&&it.role==WorldInterfaceRole.CELL}}
        if(!scrub && !dateRange && !gestureTravel && !spatialHit && scene.objects.none{it.action==id} && !(id=="back"&&memory.draft.section.isNotEmpty()))return
        if (id == "village/plan") { sheets.planning = true; return }
        if (id == "friends/manage") { sheets.friends(); return }
        if(id=="countdown/remove"){memory.draft=countdown.submit(id,"",memory.draft);return}
        countdown.input(id,memory.draft,today)?.let{memory.start(it);return}
        if(id=="style/classic" && page !in setOf("timer","tasks","statistics","settings"))pageSelection.value="timer"
        val source = if (id.startsWith("gallery/") || id.startsWith("building/tap/")) tourState else s
        apply(WorldWorkspaceProjection.activate(id,page,source,currentDraft,runtime,runtime.focusNow()))
        if(id.startsWith("task/")&&memory.draft.returnSection!="plan"&&sharedTask!=null)sharedTask.value=id.substringAfter('/')
    }
    // Local function references compare by declaration, even when their captured
    // scene changed. The render thread's long-lived callback needs the current route.
    val dispatch=remember{java.util.concurrent.atomic.AtomicReference<(String)->Unit>()}
    SideEffect{dispatch.set{if(worldInput)action(it)}}
    val callback=remember{ {id:String->dispatch.get()?.invoke(id);Unit} }
    val onView=remember{ {next:View,controls:WorldInterfaceControls->
        if(surface?.view!==next || surface?.controls!==controls)surface=WorldInputSurface(next,controls)
    } }
    val currentScene = rememberUpdatedState(scene)
    val accessibility=remember(surface,english,worldInput){surface?.takeIf{worldInput}
        ?.let{WorldSceneAccessibility(it.view,it.controls,callback,english){currentScene.value}}}
    DisposableEffect(accessibility){accessibility?.install();onDispose{accessibility?.close()}}
    // Refresh the virtual tree on a settled camera or changed visibility. Animation frames
    // share one notification window so a screen reader can finish speaking its current node.
    LaunchedEffect(accessibility,foreground){
        val reader=accessibility?:return@LaunchedEffect
        val active=surface?:return@LaunchedEffect
        val manager=context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        var previous:List<WorldInterfaceTarget> = emptyList()
        while(foreground){
            delay(450)
            if(manager.isEnabled){
                val next=active.controls.interfaceTargets()
                if(next!=previous){previous=next;reader.changed()}
            }
        }
    }
    BackHandler(enabled=memory.edit!=null||post.route.isNotEmpty()||memory.draft.section.isNotEmpty()||page!="timer"||interaction.cameraMoved||
        movingClock||s.reportPool!=null||(memory.draft.armed&&s.timer?.surface==TimerSurface.IDLE)){action("gesture/back")}
    LaunchedEffect(s.receipts,memory.draft.pending){
        s.receipts.firstOrNull{it.id==memory.draft.pending}?.let{receipt->
            memory.confirmNote(receipt.id,receipt.saved)
            apply(WorldWorkspaceProjection.reconcile(s,memory.draft))
        }
    }
    LaunchedEffect(s.preferencesSaving,s.message){
        if(!s.preferencesSaving && s.message!=null){
            if(backdrop.requestedNarrative!=s.preferences.worldDisplayMode)backdrop.requestedNarrative=null
            if(backdrop.requestedBackdrop!=s.preferences.singleBuildingBackdrop)backdrop.requestedBackdrop=null
        }
    }
    LaunchedEffect(s.ready,frameReady,foreground,openingReleased){
        if(s.ready&&frameReady&&openingReleased&&foreground){
            openingFailed=false
            runtime.onFirstWorkspaceFrame()
            NativeStartupTrace.point("workspace-interactive")
        }
    }
    val feedback=rememberUpdatedState(onInteractive)
    SideEffect{
        backdrop.immersive=true
        backdrop.clipBottom=null
        backdrop.projectionTop=0
        backdrop.corePresented=true
        feedback.value(frameReady&&openingReleased&&s.ready)
    }
    NativeSystemBars(true,darkStatusScrim=false)
    val resting = page == "timer" && currentDraft.section.isEmpty() && !currentDraft.armed &&
        currentDraft.previewMinutes == null && scene.shot == WorldInterfaceShot.QUICK
    WorldUpdateSurfaces(s, updates, updateView, foreground,
        worldInput && resting && !movingClock && !cloudView.choiceRequired && !cloudView.busy &&
            presenting == null && !celebrations.hasMilestone(), brief, showAbout)
    val houses = rememberFriendHouses(cloudView,
        visible = foreground && openingReleased && page == "timer",
        showHouses = cloudView.showFriendHouses && s.preferences.worldDisplayMode == "settlement",
        focusing = s.timer?.surface == TimerSurface.FOCUS, poll = !sheets.visible,
        clock = { cloud.focusNow() ?: System.currentTimeMillis() }, refresh = cloud::refreshFriends,
    ) { id ->
        if (worldInput && !movingClock && s.reportPool == null && !s.busy) sheets.friends(id)
    }
    sheets.Provide(s, runtime, cloud, cloudView, construction, houses) {
    Box(Modifier.fillMaxSize()){
        val fullWorld=Modifier.fillMaxSize().onSizeChanged{size->backdrop.projectionHeight=size.height}
        val currentOutline=cachedOpening?.takeIf{!s.ready||it.view.matches(startupScene,openingQuality,openingLook)}
        val preparedOutline=preparedOpening?.takeIf{it.belongsTo(openingStamp)&&it.view.matches(startupScene,openingQuality,openingLook)}
        viewport(WorkspaceViewport(true,true,false,quality,fullWorld,renderScene,callback,onView,
            {frameReady=it},{openingFailed=true},{geometryReady=it},inputEnabled=worldInput,
            openingPose=if(openingReleased)null else currentOutline,rememberedOpening=rememberedOpening))
        fun retryWorld(){openingFailed=false;backdrop.retryWorld()}
        if(!openingReleased) WorldOpeningLayer(currentOutline,preparedOutline,
            geometryReady=geometryReady&&!openingFailed,frameReady=frameReady&&s.ready&&!openingFailed,
            foreground=foreground,reduceMotion=LocalNativeUi.current.reduceMotion,
            english=english,onSettings = if (s.ready && page == "timer" && pageDepth == WorldPageDepth.WORLD &&
                activeSheet == null && !floating && (openingFailed || startupScene.shot != WorldInterfaceShot.REPORT &&
                    startupScene.objects.none { it.id == "cancel/prepared" })) {
                { travel("settings") }
            } else null,
            showReadouts=s.ready&&pageDepth==WorldPageDepth.WORLD&&activeSheet==null,
            onRetry=if(openingFailed)::retryWorld else null,
            onHandoff={openingReleased=true})
        if (s.ready && pageDepth == WorldPageDepth.WORLD && activeSheet == null &&
            !floating && !openingFailed && !changingWorld && !holdGalleryExit) {
            WorldScreenInk(worldScene, surface?.controls, s.preferences.fontStyle, !openingReleased, worldInput, earlyClock) {
                if (earlyClock || worldInput || page == "study" && it == "gesture/back") action(it)
            }
        }
        if (choice && activeSheet == null) key(routeKey) {
            WorldFloatingChoices(scene, surface?.controls, ::action)
        }
        if (quickPlan && activeSheet == null) {
            WorldQuickPlan(s, currentDraft, runtime::focusNow, surface?.controls, { action("gesture/back") }) { edited ->
                apply(WorldWorkspaceProjection.activate("plan/save", page, s, edited, runtime, runtime.focusNow()))
            }
        }
        val settingsPage = settings?.takeIf { s.ready && page == "settings" && currentDraft.section.isEmpty()
            && post.route.isEmpty() && request == null }
        val report=s.reportPool?.takeIf{scene.shot==WorldInterfaceShot.REPORT&&request==null}
        val originalPage: (@Composable () -> Unit)? = when {
            currentDraft.section == "goal" && request == null -> ({
                val goal = s.workspace?.todayGoal
                if (goal != null) {
                    NativePageScroll {
                        com.blockcolc.preview.ui.NativeStepper(
                            if (english) "Daily goal" else "今日目标", goal.target, 0, 20,
                            enabled = !s.busy && currentDraft.pending == null
                        ) { action(if (it > goal.target) "goal/up" else "goal/down") }
                        if (currentDraft.message.isNotBlank()) androidx.compose.material3.Text(currentDraft.message)
                    }
                }
            })
            settingsPage!=null -> ({
                NativePageState("world/settings",settingsScroll,settingsMemory) { settingsPage { sheets.account = true } }
            })
            report!=null -> ({
                NativePageScroll {
                    NativeReportPanel(report,reportRequest.busy||s.busy,false,onSubmit={ draft ->
                        reportRequest.submit{runtime.submitReport(draft,it)}
                    },interactive=openingReleased)
                    NativeRequestError(reportRequest)
                }
            })
            s.ready && page=="statistics" && currentDraft.section.isEmpty() && post.route.isEmpty() &&
                request==null -> ({
                NativePageState("world/statistics",statisticsScroll,statisticsMemory) {
                    val last=currentDraft.endDay?:today.toString()
                    val first=currentDraft.startDay?:last
                    NativeStatisticsPage(s,runtime,first to last,onOpenGallery={action("gallery/open")},
                        onOpenPeriod={ buildingId ->
                            val id = if (buildingId == null) "gallery/period" else "gallery/period/$buildingId"
                            apply(WorldWorkspaceProjection.activate(id,page,s,memory.draft,runtime,runtime.focusNow()))
                        }, onViewMonument = { id ->
                            apply(WorldWorkspaceProjection.activate("building/tap/$id", page, tourState, memory.draft, runtime, runtime.focusNow()))
                        }){a,b->
                        apply(WorldWorkspaceProjection.activate("day-range/$a/$b",page,s,memory.draft,runtime,runtime.focusNow()))
                    }
                }
            })
            else -> null
        }
        WorldFrostedPage(if(holdGalleryExit)WorldPageDepth.WORLD else pageDepth,routeKey,scene,backdrop,request,memory.text,memory::updateText,::action,
            changingWorld=changingWorld, controls=surface?.controls,
            retryWorld=if(openingReleased&&openingFailed)::retryWorld else null,
            clarity=s.preferences.focusGlassTransparency,
            editIssue = if (request?.kind == "text") currentDraft.message else "",
            content = originalPage)
    }
    }
}
