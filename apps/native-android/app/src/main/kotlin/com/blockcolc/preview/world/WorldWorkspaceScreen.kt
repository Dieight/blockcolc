package com.blockcolc.preview.world

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.blockcolc.presentation.TimerSurface
import com.blockcolc.preview.*
import com.blockcolc.preview.ui.NativeBackdrop
import com.blockcolc.preview.ui.NativeSystemBars
import com.blockcolc.preview.ui.friendLiveStatus
import com.blockcolc.world.*
import com.blockcolc.world.filament.NativeWorldView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal data class WorkspaceViewport(
    val visible:Boolean, val retain:Boolean, val cover:Boolean, val quality:String, val modifier:Modifier,
    val scene:WorldInterfaceScene?=null, val onAction:(String)->Unit={}, val onView:(NativeWorldView)->Unit={},
    val onReady:(Boolean)->Unit={}, val onFailure:()->Unit={}
)

internal class WorldWorkspaceMemory(private val newNote:MutableState<TextFieldValue>) {
    var draft by mutableStateOf(WorldWorkspaceDraft())
    var edit by mutableStateOf<WorldHostAction?>(null)
    var text by mutableStateOf("")
    fun start(request:WorldHostAction) {
        edit=request
        text=if(request.id=="text/note-add" && request.initial.isEmpty())newNote.value.text else request.initial
    }
    fun updateText(value:String){
        text=value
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
    viewport:@Composable (WorkspaceViewport)->Unit, memory:WorldWorkspaceMemory
) {
    val context=LocalContext.current
    val cloud=remember(runtime){NativeCloudController.get(context,runtime)}
    var cloudView by remember(cloud){mutableStateOf(cloud.snapshot())}
    DisposableEffect(cloud){val stop=cloud.subscribe{cloudView=it};onDispose{stop()}}
    LaunchedEffect(s.ready){if(s.ready)cloud.start()}
    LaunchedEffect(cloud,foreground){cloud.foreground(foreground)}
    val post=remember(runtime){WorldPostOffice()}
    var view by remember{mutableStateOf<NativeWorldView?>(null)}
    val page by pageSelection
    val english=s.preferences.language=="en"
    val sites=listOf("timer","tasks","statistics","friends","study","settings")
    val movingClock=s.timer?.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST)
    var now by remember{mutableLongStateOf(runtime.focusNow())}
    LaunchedEffect(movingClock,foreground,page){
        now=runtime.focusNow()
        while(movingClock && foreground && page=="timer"){
            delay(1000L-now.mod(1000));now=runtime.focusNow()
        }
    }
    LaunchedEffect(foreground,page,cloudView.account?.optString("id")){
        if(page=="friends"&&foreground&&cloudView.account?.optBoolean("friendsEnabled")==true){
            while(true){cloud.refreshFriends();delay(10000)}
        }
    }
    LaunchedEffect(post.friendId,cloudView.account?.optString("id")){
        val account=cloudView.account?.optString("id")?:return@LaunchedEffect
        val id=post.friendId.takeIf{it.isNotEmpty()}?:return@LaunchedEffect
        if(cloudView.friends.none{it.optString("id")==id&&it.optString("status")=="accepted"})return@LaunchedEffect
        try{post.history=cloud.friendHistory(account,id)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){post.historyError=true}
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
    val base=remember(page,s,memory.draft,now,friends,cloudView.account){
        WorldWorkspaceProjection.scene(page,s,memory.draft,now,friends,cloudView.account?.optBoolean("friendsEnabled")==true)
    }
    val request=memory.edit
    val scene=when {
        request!=null->{
            val display=if(request.id=="cloud/password")"•".repeat(memory.text.length.coerceAtMost(8)) else memory.text
            base.copy(title=request.label,objects=listOf(
                WorldInterfaceObject("input",WorldInterfaceRole.DISPLAY,request.label,display),
                WorldInterfaceObject("input/save",WorldInterfaceRole.ACTION,if(english)"Save" else "保存",action="input/save"),
                WorldInterfaceObject("input/cancel",WorldInterfaceRole.ACTION,if(english)"Cancel" else "取消",action="input/cancel")))
        }
        post.route.isNotEmpty()->post.scene(base,cloudView,english)
        else->base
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
        memory.draft=outcome.draft
        val host=outcome.host?:return
        when(host.kind){
            "page"->travel(host.id)
            "text"->memory.start(host)
            "file-import"->onImport()
            "file-export"->onExport()
            "import-confirm"->runtime.confirmImport(true)
            "import-cancel"->runtime.confirmImport(false)
            "friend"->post.enter(host.id)
            "account"->post.enter()
            "building"->{
                val target=s.workspace?.memories?.buildings?.firstOrNull{it.projectId==host.id}?.id?:host.id
                interaction.exitInterior()
                interaction.focusWithoutMemory(target)
                travel("timer")
            }
            "room-item"->view?.focusFurniture(host.id)
        }
    }
    fun saveInput(){
        val input=memory.edit?:return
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
        val primary=if(s.reportPool!=null)"report/save" else if(movingClock)"open/end" else "start"
        val id=when(raw){
            "gesture/next","gesture/previous"->{
                if(memory.edit!=null||post.route.isNotEmpty())return
                val delta=if(raw=="gesture/next")1 else -1
                "nav/"+sites[(sites.indexOf(page)+delta+sites.size)%sites.size]
            }
            "gesture/primary"->if(memory.edit!=null)"input/save" else primary
            "gesture/detail"->when(page){
                "timer"->if(movingClock)"open/end" else "open/plan"
                "tasks"->"open/projects"
                "statistics"->"open/totals"
                "friends"->"account/open"
                "study"->"open/achievements"
                else->"settings/appearance"
            }
            "gesture/back"->when{
                memory.edit!=null->"input/cancel"
                post.route.isNotEmpty()->"cloud/back"
                memory.draft.section.isNotEmpty()->"back"
                else->"nav/timer"
            }
            else->raw
        }
        if(id=="input/save"){saveInput();return}
        if(id=="input/cancel"){memory.dismiss();return}
        if(id.startsWith("cloud/")){post.activate(id,cloud,cloudView,english)?.let(memory::start);return}
        if(scene.objects.none{it.action==id} && !(id=="back"&&memory.draft.section.isNotEmpty()))return
        if(id=="style/classic" && page !in setOf("timer","tasks","statistics","settings"))pageSelection.value="timer"
        apply(WorldWorkspaceProjection.activate(id,page,s,memory.draft,runtime,runtime.focusNow()))
    }
    val dispatch=rememberUpdatedState<(String)->Unit>(::action)
    val callback=remember{ {id:String->dispatch.value(id)} }
    val onView=remember{ {next:NativeWorldView->if(view!==next)view=next} }
    val accessibility=remember(view){view?.let{WorldSceneAccessibility(it,callback)}}
    DisposableEffect(accessibility){accessibility?.install();onDispose{accessibility?.close()}}
    LaunchedEffect(scene.site,scene.objects.map{it.id to it.action}){accessibility?.changed()}
    BackHandler(enabled=memory.edit!=null||post.route.isNotEmpty()||memory.draft.section.isNotEmpty()||page!="timer"){action("gesture/back")}
    LaunchedEffect(s.receipts,memory.draft.pending){
        s.receipts.firstOrNull{it.id==memory.draft.pending}?.let{receipt->
            memory.confirmNote(receipt.id,receipt.saved)
            apply(WorldWorkspaceProjection.reconcile(s,memory.draft))
        }
    }
    var frameReady by remember{mutableStateOf(false)}
    LaunchedEffect(s.ready,frameReady,foreground){
        if(s.ready&&frameReady&&foreground){
            runtime.onFirstWorkspaceFrame()
            NativeStartupTrace.point("workspace-interactive")
        }
    }
    val feedback=rememberUpdatedState(onInteractive)
    SideEffect{backdrop.corePresented=true;feedback.value(frameReady&&s.ready)}
    NativeSystemBars(true,darkStatusScrim=false)
    Box(Modifier.fillMaxSize()){
        viewport(WorkspaceViewport(true,true,false,s.preferences.lightingQuality,Modifier.fillMaxSize(),scene,callback,onView,
            {frameReady=it},{runtime.updatePreferences{it.copy(interfaceStyle="classic")}}))
        if(request!=null)WorldIme(request,memory.text,memory::updateText,::saveInput)
    }
}
