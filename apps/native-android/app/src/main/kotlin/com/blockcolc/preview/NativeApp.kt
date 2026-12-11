package com.blockcolc.preview

import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.*
import com.blockcolc.preview.ui.*
import com.blockcolc.preview.world.WorldWorkspaceScreen
import com.blockcolc.preview.world.WorldOpeningLook
import com.blockcolc.preview.world.automaticQuality
import com.blockcolc.preview.world.WorkspaceViewport
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.blockcolc.preview.world.NativeWorldHost
import com.blockcolc.preview.world.NativeWorldInteractionState
import com.blockcolc.storage.PlanMode
import com.blockcolc.audio.*
import com.blockcolc.preview.environment.NativeEnvironmentSession
import com.blockcolc.preview.environment.NativeRealWeatherController
import com.blockcolc.world.NativeWorldDebug
import com.blockcolc.preview.resources.NativeResourceController
import com.blockcolc.preview.updates.NativeUpdateController
import com.blockcolc.updates.UpdateView
import com.blockcolc.preview.blueprints.NativeBlueprintImport
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.coroutines.resume
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Keep the selected surface through Activity recreation and storage reloads,
// but use preferences for a new process instead of restoring yesterday's tab.
private val NATIVE_UI_PROCESS=java.util.UUID.randomUUID().toString()
private typealias WorkspaceStyleContent = @Composable (@Composable ()->Unit)->Unit
private val LocalWorkspaceStyle=staticCompositionLocalOf<WorkspaceStyleContent>{{classic->classic()}}
internal val LocalSelectedFocusTask=staticCompositionLocalOf<MutableState<String?>?>{null}

/** The default native application. P1/P2 diagnostic routes remain explicit
 * Activity extras; no synthetic 25-building fixture is loaded into a workspace. */
@Composable fun NativeApp(runtime:PreviewRuntime,loadingOverride:NativeLoadingChoice?=null,initialWorldDebug:NativeWorldDebug?=null,coldCacheTag:String?=null){
    var interactive by remember(runtime){mutableStateOf(false)}
    // The selected workspace reports when its real controls can accept input.
    ReportDrawnWhen{interactive}
    var snapshot by remember{mutableStateOf(runtime.latest.forWorkspace())}
    DisposableEffect(runtime){val unsubscribe=runtime.subscribe{snapshot=it.forWorkspace()};onDispose{unsubscribe()}}
    val loadingChoice=remember(runtime,loadingOverride){loadingOverride?:NativeLoadingChoice()}
    val context=LocalContext.current
    val openingCache=remember(context.applicationContext){com.blockcolc.preview.world.WorldOpeningCache.get(context)}
    val diskOpening by produceState<com.blockcolc.preview.world.WorldOpeningArt?>(null,openingCache){
        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){openingCache.read()}
    }
    val openingStamp by runtime.openingStamp.collectAsState()
    val prefs=snapshot.preferences
    val openingLook=WorldOpeningLook.from(prefs.worldDisplayMode,prefs.singleBuildingBackdrop)
    val openingQuality=if(prefs.lightingQuality=="auto")remember(context){automaticQuality(context)}else prefs.lightingQuality
    val openingArt=diskOpening?.takeIf{it.belongsTo(openingStamp)&&it.view.look==openingLook&&it.view.quality==openingQuality}
    val resources=snapshot.uiResources
    if(resources==null){
        if(snapshot.preferences.interfaceStyle=="immersive"){
            MaterialTheme{com.blockcolc.preview.world.WorldOpeningLayer(openingArt)}
            return
        }
        if(snapshot.error==null){
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
            return
        }
        MaterialTheme{Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),contentAlignment=Alignment.Center){
            Column(horizontalAlignment=Alignment.CenterHorizontally){Text("blockcolc");snapshot.error?.let{Text(it)}}
        }}
        return
    }
    val pageSelection=rememberSaveable(key="native-page-$NATIVE_UI_PROCESS"){mutableStateOf("timer")}
    val minimalSelection=rememberSaveable(key="native-minimal-$NATIVE_UI_PROCESS"){mutableStateOf<Boolean?>(null)}
    val backdrop=remember(runtime){NativeBackdrop().apply{corePresented=false}}
    DisposableEffect(backdrop){onDispose{backdrop.close()}}
    val worldInteraction=remember(runtime){NativeWorldInteractionState()}
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)runtime.import(uri)}
    val onImport={importer.launch(arrayOf("application/json","application/octet-stream","text/plain"))}
    NativeTheme(snapshot.preferences,resources){
        CompositionLocalProvider(LocalNativeLoading provides loadingChoice,com.blockcolc.preview.world.LocalColdWorldCacheTag provides coldCacheTag){
            if(!snapshot.ready&&snapshot.preferences.interfaceStyle!="immersive"&&snapshot.error==null&&!snapshot.refreshRequired){
                NativeLoadingScene(LocalNativeUi.current.text("正在读取本机记录"),Modifier.fillMaxSize(),stageKind="storage",progress=0.22f)
            }else if(snapshot.ready&&snapshot.setupRequired&&snapshot.error==null&&!snapshot.refreshRequired){
                NativeFirstUse(snapshot,runtime,onImport){interactive=true}
            }else NativeReadyApp(snapshot,runtime,backdrop,worldInteraction,pageSelection,minimalSelection,onImport,initialWorldDebug,openingArt){interactive=it}
        }
    }
}

/** First use is a complete route before a project or restored workspace
 * exists. There is no world, timer or background tab behind its dialogs. */
@Composable private fun NativeFirstUse(s:WorkspaceUiState,runtime:PreviewRuntime,onImport:()->Unit,onInteractive:()->Unit){
    val ui=LocalNativeUi.current
    val cloudContext=LocalContext.current
    val cloud=remember(runtime){NativeCloudController.get(cloudContext,runtime)}
    var cloudView by remember(cloud){mutableStateOf(cloud.snapshot())}
    var accountOpen by remember{mutableStateOf(false)}
    DisposableEffect(cloud){val remove=cloud.subscribe{cloudView=it};onDispose{remove()}}
    LaunchedEffect(cloud){cloud.start()}
    var editor by remember{mutableStateOf<ProjectEditor?>(null)}
    NativeSystemBars(false)
    SideEffect{onInteractive()}
    LaunchedEffect(Unit){NativeStartupTrace.point("workspace-interactive")}
    Surface(Modifier.fillMaxSize().testTag("workspace-ready"),color=MaterialTheme.colorScheme.background){
        if(editor!=null)Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()){
            NativeProjectEditor(editor,s,runtime){editor=null}
        }
    }
    val choices=editor==null&&s.importSummary==null&&s.backupImportIssue==null&&!accountOpen
    NativeSheet(true.takeIf{choices},{ui.text("开始建造你的世界")},{},dismissible=false,initiallyExpanded=true){
        Text(ui.text("首次使用可以创建任务。有旧记录时，选本地备份或登录原有账户。"),style=MaterialTheme.typography.bodyMedium)
        NativeAction(ui.text("创建大型任务"),{editor=ProjectEditor()},Modifier.fillMaxWidth(),enabled=!s.busy,icon="plus")
        Text(ui.text("大型任务按小任务推进，习惯任务按专注轮次建造。"),style=MaterialTheme.typography.bodySmall)
        NativeAction(ui.text("创建习惯任务"),{editor=ProjectEditor(initialHabit=true)},Modifier.fillMaxWidth(),enabled=!s.busy,primary=false,icon="repeat")
        NativeAction(ui.text("恢复备份"),onImport,Modifier.fillMaxWidth(),pending=s.busy,primary=false,icon="import")
        NativeAction(if(ui.language=="en")"Sign in & restore cloud"else"登录账户并恢复云端",{accountOpen=true},Modifier.fillMaxWidth(),primary=false,icon="cloud")
        s.message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    }
    NativeBackupConfirmation(s,runtime::confirmImport,onImport)
    NativeCloudPanels(cloud,cloudView,accountOpen,false,{accountOpen=false},{})
}

@Composable private fun NativeReadyApp(snapshot:WorkspaceUiState,runtime:PreviewRuntime,backdrop:NativeBackdrop,worldInteraction:NativeWorldInteractionState,
    pageSelection:MutableState<String>,minimalSelection:MutableState<Boolean?>,onImport:()->Unit,initialWorldDebug:NativeWorldDebug?,
    openingArt:com.blockcolc.preview.world.WorldOpeningArt?,onInteractive:(Boolean)->Unit){
    // Attach observers to the verified workspace. Optional library reads and
    // update checks wait until the workbench has crossed its first draw frame.
    val context=LocalContext.current
    val resources=LocalNativeUi.current.resources
    val audio=remember(context.applicationContext){NativeAudioController.get(context)}
    val realWeather=remember(context.applicationContext){NativeRealWeatherController.get(context)}
    val resourcePacks=remember(context.applicationContext){NativeResourceController.get(context)}
    val updates=remember(context.applicationContext){NativeUpdateController.get(context)}
    var updateView by remember(updates){mutableStateOf(updates.snapshot())}
    DisposableEffect(updates){val unsubscribe=updates.subscribe{updateView=it};onDispose{unsubscribe();updates.closeAbout()}}
    val blueprintImport=remember(context.applicationContext){NativeBlueprintImport.get(context)}
    DisposableEffect(blueprintImport){onDispose{blueprintImport.cancelParsing()}}
    var resourceLibrary by remember(resourcePacks){mutableStateOf(resourcePacks.snapshot())}
    DisposableEffect(resourcePacks){val unsubscribe=resourcePacks.subscribe{resourceLibrary=it};onDispose{unsubscribe()}}
    val weatherLease=remember{Any()}
    var weatherView by remember(realWeather){mutableStateOf(realWeather.snapshot())}
    DisposableEffect(realWeather){realWeather.acquire(weatherLease);val unsubscribe=realWeather.subscribe{weatherView=it}
        onDispose{unsubscribe();realWeather.release(weatherLease)}}
    var worldDebug by remember{mutableStateOf(initialWorldDebug?:NativeWorldDebug())}
    val environment=remember(runtime,audio){NativeEnvironmentSession.get(context,runtime,audio).also{it.debug(worldDebug)}}
    LaunchedEffect(environment,worldDebug){environment.debug(worldDebug)}
    val environmentLease=remember{Any()}
    var atmosphere by remember(environment){mutableStateOf(environment.latest)}
    val initialAtmosphereReady=initialWorldDebug==null||!initialWorldDebug.enabled||
        atmosphere?.inputs?.let{it.timeMinutes==initialWorldDebug.timeMinutes&&it.weather==initialWorldDebug.weather.override}==true
    DisposableEffect(environment){environment.acquire(environmentLease);val unsubscribe=environment.subscribe{atmosphere=it}
        onDispose{unsubscribe();environment.release(environmentLease)}}
    var audioLibrary by remember(audio){mutableStateOf(audio.snapshot())}
    var audioPlayback by remember(audio){mutableStateOf(AmbientAudioHost.snapshot())}
    DisposableEffect(audio){val unsubscribe=audio.subscribe{audioLibrary=it};val stopPlayback=AmbientAudioHost.subscribe{audioPlayback=it}
        onDispose{unsubscribe();stopPlayback()}}
    LaunchedEffect(backdrop,resourcePacks,audio){
        snapshotFlow{backdrop.corePresented}.first{it}
        resourcePacks.refresh()
        audio.refresh()
    }
    val lifecycle=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle}
    var foreground by remember(lifecycle){mutableStateOf(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)?:true)}
    DisposableEffect(audio,lifecycle,environment,realWeather,updates){
        fun setForeground(value:Boolean){foreground=value;audio.foreground(value);environment.foreground(environmentLease,value);realWeather.foreground(weatherLease,value)
            if(backdrop.corePresented)updates.foreground(value)}
        setForeground(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)?:true)
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_START)setForeground(true)else if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)setForeground(false)}
        lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer);setForeground(false)}
    }
    LaunchedEffect(foreground,snapshot.ready,snapshot.workspace?.settings?.birthday,snapshot.workspace?.settings?.timeZone,snapshot.generation){
        while(foreground&&snapshot.ready){runtime.observeBirthday();delay(30000)}
    }
    LaunchedEffect(snapshot.ready,snapshot.preferences.ambience,snapshot.preferences.language){if(snapshot.ready){val value=snapshot.preferences.ambience
        audio.configure(AudioSelection(value.enabled,value.primary,value.rainEnabled,value.volume,snapshot.preferences.language))}}
    LaunchedEffect(snapshot.ready,snapshot.preferencesReadFailed,snapshot.preferences.realWeatherEnabled,snapshot.preferences.language){
        if(snapshot.ready){if(snapshot.preferencesReadFailed)realWeather.preferencesUnavailable()
            else realWeather.configure(snapshot.preferences.realWeatherEnabled,snapshot.preferences.language)}
    }
    var askWeatherPermission by remember{mutableStateOf(false)}
    val weatherPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){realWeather.permissionsChanged()}
    LaunchedEffect(askWeatherPermission,snapshot.preferences.realWeatherEnabled,snapshot.preferencesSaving,weatherView.clearing,weatherView.clearFailed){
        if(askWeatherPermission&&snapshot.preferences.realWeatherEnabled&&!snapshot.preferencesSaving&&!weatherView.clearing&&!weatherView.clearFailed){
            askWeatherPermission=false
            if(!realWeather.permissionGranted())
                weatherPermission.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION,android.Manifest.permission.ACCESS_FINE_LOCATION))
        }
    }
    val audioImporter=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)audio.importAudio(uri){item->
        runtime.updatePreferences{it.copy(ambience=it.ambience.copy(primary=item.id))}}}
    val resourceImporter=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)resourcePacks.import(uri)}
    val blueprintImporter=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)blueprintImport.import(uri)}
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)runtime.export(uri)}
    val current by rememberUpdatedState(snapshot)
    val currentAtmosphere by rememberUpdatedState(atmosphere)
    val worldAtmosphereReady by rememberUpdatedState(initialAtmosphereReady)
    val currentResources by rememberUpdatedState(resourceLibrary.selection)
    val currentCondition by rememberUpdatedState(worldDebug.buildingCondition)
    val states=rememberSaveableStateHolder()
    val noteInput=rememberSaveable(snapshot.generation,stateSaver=androidx.compose.ui.text.input.TextFieldValue.Saver){
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue())
    }
    val reportInput=rememberSaveable(snapshot.generation,stateSaver=reportDraftSaver()){mutableStateOf(ReportDraft(""))}
    val focusTask=rememberSaveable(snapshot.generation,snapshot.activeProject){mutableStateOf<String?>(null)}
    val worldMemory=remember(runtime,snapshot.generation){com.blockcolc.preview.world.WorldWorkspaceMemory(noteInput,reportInput)}
    // SurfaceView's window callbacks belong to the hierarchy that first
    // attached it. Keep a viewport through pages, and mount a fresh native
    // hierarchy when the workspace changes its presentation style.
    val viewport=remember(runtime,worldInteraction,snapshot.preferences.interfaceStyle){
        movableContentOf<WorkspaceViewport>{ spec ->
            val c=current.preferences.worldColorAdjustment
                 val darkTheme=androidx.compose.material3.MaterialTheme.colorScheme.background.luminance()<.5f
                 val details=current.workspace?.takeIf{it.details==WorkspaceDetails.READY}
                 val memories=details?.memories
                val labels=remember(memories,current.preferences.language){memories?.buildings?.associate{it.id to if(it.cycleNumber==null)it.title else resources.text(current.preferences.language,"{0} · 第 {1} 座",it.title,it.cycleNumber)}.orEmpty()+memories?.rewards?.associate{
                    it.id to (it.title?:resources.text(current.preferences.language,when(it.kind){WorldAssetKind.BIRTHDAY->"生日蛋糕";WorldAssetKind.HOLIDAY->"节日奖励";else->"每日奖励"}))}.orEmpty()}
                 val room=remember(details?.achievements){details?.achievements?.let{RoomPresentationProjection.from(it)}}
                 val latestSnapshot by rememberUpdatedState(current)
                 val worldPickSwitch=rememberNativeRequest(current)
                 NativeWorldHost(runtime,spec.visible&&(spec.scene!=null||worldAtmosphereReady),spec.quality,spec.modifier,com.blockcolc.world.SourceWorldColor(c.saturation,c.brightness,c.contrast),currentAtmosphere,currentCondition,current.preferences.constructionOutlineVisibility,worldInteraction,
                     if(memories==null)current.projects.associate{it.id to it.title}else labels,currentResources,
                     room=room,retainSurface=spec.retain,coverVisible=spec.cover,
                     interfaceScene=spec.scene,onInterfaceView={view->spec.onView(view,view)},onInterfaceAction=spec.onAction,
                     onReady=spec.onReady,onInterfaceFailure=spec.onFailure,showBuiltinHud=false,onInterfacePrepared=spec.onPrepared,
                     inputEnabled=spec.inputEnabled,
                     worldDisplayMode=current.preferences.worldDisplayMode,
                     singleBuildingBackdrop=current.preferences.singleBuildingBackdrop,
                     activeProjectId=current.activeProject,
                     darkTheme=darkTheme,
                     holdConstructionUpdates=current.timer?.extensionStartedAt!=null,
                     onBuildingPicked={pickedId->
                         val current=latestSnapshot
                         val activeFlow=current.timer?.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST,TimerSurface.WAITING,TimerSurface.REPORT)||current.reportPool!=null
                         if(pageSelection.value=="timer"&&current.preferences.worldDisplayMode=="settlement"&&!activeFlow&&!current.busy&&!worldPickSwitch.busy&&current.planId==null){
                             val targetProjectId=current.workspace?.memories?.buildings
                                 ?.find{it.id==pickedId&&it.status!="monument"}?.projectId
                                 ?:current.projects.find{it.id==pickedId&&it.status in setOf("active","paused")}?.id
                             if(targetProjectId!=null&&targetProjectId!=current.activeProject&&
                                 current.projects.any{it.id==targetProjectId&&it.status in setOf("active","paused")}){
                                 worldPickSwitch.submit{runtime.dispatch(WorkspaceMutation.SwitchProject(targetProjectId),it)}
                             }
                         }
                     }, restoreOpeningPose=spec.openingPose, rememberedOpening=spec.rememberedOpening)
        }
    }
    val exportBackup = { exporter.launch("blockcolc-backup.json") }
    val audioSettings: @Composable () -> Unit = {
        NativeAudioSettings(snapshot.preferences,snapshot.preferencesSaving,audioLibrary,audioPlayback,runtime::updatePreferences,
            onImport={audioImporter.launch(arrayOf("audio/*"))},onDelete={id->audio.remove(id){runtime.savePreferences{prefs->
                if(prefs.ambience.primary==id)prefs.copy(ambience=prefs.ambience.copy(primary="forest-birds",enabled=false))else prefs}}},
            onPlay=audio::play,onPause=audio::pause,onRetry=audio::retry,onRefresh=audio::refresh,preferenceError=snapshot.message)
    }
    val weatherSettings: @Composable () -> Unit = {
        NativeWeatherSettings(snapshot.preferences.realWeatherEnabled,snapshot.preferencesSaving,weatherView,
            onEnabled={value->askWeatherPermission=value;runtime.updatePreferences{it.copy(realWeatherEnabled=value)}},
            onRetry={if(weatherView.clearFailed)realWeather.retry()else if(snapshot.preferences.realWeatherEnabled&&!realWeather.permissionGranted())
                weatherPermission.launch(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION,android.Manifest.permission.ACCESS_FINE_LOCATION))
            else realWeather.retry()})
    }
    val notificationSettings: @Composable () -> Unit = {
        if(LocalNativePageActive.current)NativeNotificationSettings(snapshot.preferences.language,runtime::openSystemSettings)
    }
    val debugSettings: @Composable () -> Unit = { NativeWorldDebugSettings(worldDebug,{worldDebug=it},runtime.celebrations::preview) }
    val resourceSettings: @Composable () -> Unit = {
        NativeResourceSettings(resourceLibrary,onImport={resourceImporter.launch(arrayOf("application/zip","application/x-zip-compressed","application/java-archive","application/x-java-archive","application/octet-stream"))},
            onRefresh=resourcePacks::refresh,onRetry=resourcePacks::retry,onOriginal=resourcePacks::original,onSelect=resourcePacks::select,onDelete=resourcePacks::remove)
    }
    val blueprintSettings: @Composable () -> Unit = {
        NativeBlueprintSettings(snapshot,runtime,blueprintImport){blueprintImporter.launch(arrayOf("application/octet-stream","application/gzip","application/x-gzip","*/*"))}
    }
    val presentStyle:WorkspaceStyleContent={classic->
        if(snapshot.preferences.interfaceStyle=="immersive"){
            states.SaveableStateProvider("world"){
                val portal = remember(runtime,snapshot.generation){com.blockcolc.preview.ui.NativeSheetPortal()}
                CompositionLocalProvider(com.blockcolc.preview.ui.LocalNativeSheetPortal provides portal){
                var about by rememberSaveable { mutableStateOf(false) }
                var tutorial by rememberSaveable { mutableStateOf(false) }
                var tutorialReturn by remember { mutableStateOf<String?>(null) }
                val cloud = remember(runtime) { NativeCloudController.get(context, runtime) }
                var cloudSnapshot by remember(cloud) { mutableStateOf(cloud.snapshot()) }
                DisposableEffect(cloud) {
                    val detach = cloud.subscribe { cloudSnapshot = it }
                    onDispose { detach() }
                }
                WorldWorkspaceScreen(snapshot,runtime,worldInteraction,pageSelection,foreground,backdrop,
                    onImport,exportBackup,onInteractive,viewport,worldMemory,openingArt,settings={onAccount->
                        NativeSettingsPage(snapshot,runtime,{tutorial=true},{about=true},onImport,exportBackup,
                            audioSettings,weatherSettings,debugSettings,resourceSettings,notificationSettings,blueprintSettings,
                            cloudSettings={NativeCloudSettings(cloudSnapshot,onAccount)},
                            updateSettings={ NativeBetaSetting(updates) },showPageTitle=false)
                    })
                NativeTutorial(tutorial,replay=true,onPage={destination->
                    if(tutorialReturn==null)tutorialReturn=pageSelection.value
                    pageSelection.value=destination
                },onHidden={
                    tutorialReturn?.let{pageSelection.value=it}
                    tutorialReturn=null
                }){tutorial=false}
                NativeAboutSheet(about,updateView,updates){about=false}
                NativeBackupConfirmation(snapshot,runtime::confirmImport,onImport)
                }
            }
        }else states.SaveableStateProvider("classic",classic)
    }
    CompositionLocalProvider(LocalSharedNewNote provides noteInput,LocalSharedReportDraft provides reportInput,
        LocalSelectedFocusTask provides focusTask,LocalWorkspaceStyle provides presentStyle){
    val countdown=rememberCountdownPreference()
    CompositionLocalProvider(LocalNativeBackdrop provides backdrop,LocalNativeAtmosphere provides atmosphere,LocalDateCountdownPreference provides countdown){
        NativeWorkspace(snapshot,runtime,worldInteraction,updates,updateView,foreground,pageSelection,minimalSelection,onInteractive=onInteractive,
            onImport=onImport,
            onExport=exportBackup,onConfirmImport=runtime::confirmImport,
            audioSettings=audioSettings,weatherSettings=weatherSettings,notificationSettings=notificationSettings,
            debugSettings=debugSettings,resourceSettings=resourceSettings,blueprintSettings=blueprintSettings,
            worldHost={visible,retain,cover,quality,modifier->viewport(WorkspaceViewport(visible,retain,cover,quality,modifier))})
        }
    }
}

@Composable private fun NativeBetaSetting(updates:NativeUpdateController) {
    val ui=LocalNativeUi.current
    var beta by remember(updates){mutableStateOf(updates.betaEnabled())}
    NativeToggle(ui.text("加入 Beta 测试"),value=beta,trailing={
        NativeInfoAction(ui.text("加入 Beta 测试"),ui.text("检查更新时包含测试版。退出后只检查正式版，已安装的版本会保留。"))
    }){beta=it;updates.selectBeta(it)}
}

@Composable private fun NativeWorkspace(s:WorkspaceUiState,runtime:PreviewRuntime,worldInteraction:NativeWorldInteractionState,updates:NativeUpdateController,updateView:UpdateView,foreground:Boolean,pageSelection:MutableState<String>,minimalSelection:MutableState<Boolean?>,onInteractive:(Boolean)->Unit,onImport:()->Unit,onExport:()->Unit,onConfirmImport:(Boolean)->Unit,
    worldHost:@Composable (Boolean,Boolean,Boolean,String,Modifier)->Unit,audioSettings:@Composable ()->Unit,weatherSettings:@Composable ()->Unit,debugSettings:@Composable ()->Unit,resourceSettings:@Composable ()->Unit,notificationSettings:@Composable ()->Unit,blueprintSettings:@Composable ()->Unit) = LocalWorkspaceStyle.current classicContent@ {
    val ui=LocalNativeUi.current
    val cloudContext=LocalContext.current
    val cloud=remember(runtime){NativeCloudController.get(cloudContext,runtime)}
    var cloudView by remember(cloud){mutableStateOf(cloud.snapshot())}
    var accountOpen by rememberSaveable{mutableStateOf(false)}
    var friendsOpen by rememberSaveable{mutableStateOf(false)}
    DisposableEffect(cloud){val remove=cloud.subscribe{cloudView=it};onDispose{remove()}}
    LaunchedEffect(s.ready){if(s.ready)cloud.start()}
    LaunchedEffect(cloud,foreground){cloud.foreground(foreground)}
    NativeCloudPanels(cloud,cloudView,accountOpen,friendsOpen,{accountOpen=false},{friendsOpen=false})
    val backdrop=LocalNativeBackdrop.current
    var everReady by remember{mutableStateOf(false)}
    var workspaceShown by remember{mutableStateOf(false)}
    val worldReady=backdrop?.ready==true
    val worldOpening=backdrop?.opening==true
    LaunchedEffect(worldReady){if(worldReady)everReady=true}
    var pagesPrepared by remember{mutableStateOf(setOf("timer",pageSelection.value))}
    var page by pageSelection
    val uiPrefs=remember(cloudContext){cloudContext.getSharedPreferences("native-ui",android.content.Context.MODE_PRIVATE)}
    var launchedFromMinimal by rememberSaveable{
        mutableStateOf(if(uiPrefs.contains("focus_entry_minimal"))uiPrefs.getBoolean("focus_entry_minimal",false)else null)
    }
    var launchedPlanId by rememberSaveable{mutableStateOf(uiPrefs.getString("focus_entry_plan",null))}
    fun recordFocusLaunch(fromMinimal:Boolean){
        launchedFromMinimal=fromMinimal
        launchedPlanId=null
        uiPrefs.edit().putBoolean("focus_entry_minimal",fromMinimal).remove("focus_entry_plan").apply()
    }
    LaunchedEffect(s.planId,s.timer?.surface){
        val pid=s.planId
        if(pid!=null&&s.timer?.surface==TimerSurface.FOCUS&&launchedFromMinimal!=null&&launchedPlanId==null){
            launchedPlanId=pid
            uiPrefs.edit().putString("focus_entry_plan",pid).apply()
        }
    }
    val protectionNotice=s.timer?.integrityNotice
    val interruption=protectionNotice?.takeIf{it.stopped}
    var handledInterruption by rememberSaveable{mutableStateOf<String?>(null)}
    val returning=interruption?.takeUnless{it.sessionId==handledInterruption}
    val recordedMinimal=returning?.let{notice->
        val knownPlan=launchedPlanId
        if(knownPlan==null||notice.sessionId.startsWith("session:$knownPlan:"))launchedFromMinimal else null
    }
    val minimal=if(returning!=null){
        resolveFocusInterruptionMinimal(recordedMinimal,returning.returnsToMinimal,s.preferences.minimalMode)
    }else minimalSelection.value?:s.preferences.minimalMode
    SideEffect{
        if(returning!=null){
            minimalSelection.value=minimal
            handledInterruption=returning.sessionId
            page="timer"
        }else if(minimalSelection.value==null)minimalSelection.value=s.preferences.minimalMode
    }
    var settledPage by rememberSaveable{mutableStateOf(page)}
    var motionPage by remember{mutableStateOf("timer")}
    val pageTravel=remember{Animatable(1f)}
    var swipeTarget by remember{mutableStateOf<String?>(null)}
    val swipeOffset=remember{mutableFloatStateOf(0f)}
    var swipeSettling by remember{mutableStateOf(false)}
    val routeScope=rememberCoroutineScope()
    var swipeJob by remember{mutableStateOf<kotlinx.coroutines.Job?>(null)}
    val pageMoving=page!=settledPage||swipeTarget!=null
    fun clearSwipe(){swipeJob?.cancel();swipeJob=null;swipeSettling=false;swipeTarget=null;swipeOffset.floatValue=0f}
    val showSyncIssue=page=="timer"&&cloudView.account!=null&&cloudView.syncIssue!=null
    LaunchedEffect(showSyncIssue){if(showSyncIssue)clearSwipe()}
    val pageOrder=listOf("timer","tasks","statistics","settings")
    val pageDirection=if(pageOrder.indexOf(page)>=pageOrder.indexOf(settledPage))1f else -1f
    val pageFocus=androidx.compose.ui.platform.LocalFocusManager.current
    val pageKeyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(page){pageFocus.clearFocus();pageKeyboard?.hide()}
    LaunchedEffect(page,ui.reduceMotion){
        if(page!=settledPage){clearSwipe();pageTravel.snapTo(0f);motionPage=page;pageTravel.animateTo(1f,tween(if(ui.reduceMotion)0 else 280,easing=FastOutSlowInEasing));settledPage=page}
    }

    var selectedTask by LocalSelectedFocusTask.current?:rememberSaveable(s.activeProject){mutableStateOf<String?>(null)}
    var editor by remember{mutableStateOf<PlanEditorModel?>(null)}
    var projectEditor by remember{mutableStateOf<ProjectEditor?>(null)}
    var titleEditor by remember{mutableStateOf<TitleEditor?>(null)}
    var goal by rememberSaveable{mutableStateOf(false)};var manual by rememberSaveable{mutableStateOf(false)}
    var tutorial by rememberSaveable{mutableStateOf(false)};var about by rememberSaveable{mutableStateOf(false)}
    var tutorialReturnPage by rememberSaveable{mutableStateOf<String?>(null)}
    var tutorialReturnMinimal by rememberSaveable{mutableStateOf<Boolean?>(null)}
    var heldReport by remember(s.generation){mutableStateOf<ReportPool?>(null)}
    var delivered by remember(s.generation){mutableStateOf(false)}
    val submit=rememberNativeRequest(s){delivered=true}
    LaunchedEffect(s.generation){editor=null;projectEditor=null;titleEditor=null;goal=false;manual=false}
    LaunchedEffect(interruption?.sessionId){if(interruption!=null)manual=false}
    LaunchedEffect(delivered){if(delivered){delay(2000);heldReport=null;delivered=false}}
    val context=LocalContext.current
    val lifecycle=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle}
    DisposableEffect(lifecycle){
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP){heldReport=null;delivered=false}}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer);heldReport=null;delivered=false}
    }
    val pool=heldReport?:s.reportPool
    val ongoing=s.timer?.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST,TimerSurface.WAITING,TimerSurface.REPORT)||pool!=null
    val immersive=(minimal&&page=="timer")||ongoing
    val worldVisible=s.ready&&s.error==null&&!s.refreshRequired&&projectEditor==null&&(immersive||page=="timer"||swipeTarget=="timer"||pageMoving&&settledPage=="timer")
    // Readiness gates the first workspace only. After showing the workbench,
    // even retrying a failed first scene must not revoke the saved controls.
    // World replacements keep their own bounded loading/error surface.
    // This boundary belongs to the mounted workspace, not each world revision.
    // First-use dialogs must not depend on a world needing its first project.
    val startupOpen=workspaceShown||s.ready||s.error!=null||s.refreshRequired
    val corePresented=backdrop?.corePresented!=false
    LaunchedEffect(startupOpen,foreground){
        if(startupOpen&&foreground&&backdrop?.corePresented==false){
            // The first callback starts the core's layout/draw frame. The
            // next callback follows it; world and history can then use the CPU.
            withFrameNanos{};withFrameNanos{};backdrop.corePresented=true
            NativeStartupTrace.point("workspace-core-frame-crossed")
        }
    }
    LaunchedEffect(corePresented,s.ready,foreground,runtime){
        if(corePresented&&s.ready&&foreground)runtime.onFirstWorkspaceFrame()
    }
    SideEffect{onInteractive(startupOpen)}
    LaunchedEffect(startupOpen){if(startupOpen){workspaceShown=true;NativeStartupTrace.point("workspace-interactive")}}
    val canPresentUpdate=s.ready&&s.error==null&&!s.refreshRequired&&!s.busy&&!s.setupRequired&&!s.tutorialPending&&!ongoing&&projectEditor==null&&editor==null&&s.importSummary==null&&s.backupImportIssue==null
    val automaticUpdates=s.ready&&!s.preferencesReadFailed&&s.preferences.autoCheckUpdates
    LaunchedEffect(corePresented,automaticUpdates,s.preferences.language,canPresentUpdate){
        if(corePresented)updates.configure(automaticUpdates,canPresentUpdate,s.preferences.language)
    }
    LaunchedEffect(corePresented){if(corePresented)updates.foreground(foreground)}
    LaunchedEffect(updateView.notice,canPresentUpdate){if(canPresentUpdate&&updates.claimNotice(updateView.notice))about=true}
    LaunchedEffect(s.preferences.minimalMode){if(!s.preferences.minimalMode)minimalSelection.value=false}
    LaunchedEffect(ongoing){if(ongoing)page="timer"}
    LaunchedEffect(immersive){worldInteraction.closeMemory()}
    val pageIdentity="${s.roomContext}/${s.generation}"
    val timerScroll=key("$pageIdentity/scroll/timer"){rememberScrollState()}
    val tasksScroll=key("$pageIdentity/scroll/tasks"){rememberScrollState()}
    val statisticsScroll=key("$pageIdentity/scroll/statistics"){rememberScrollState()}
    val settingsScroll=key("$pageIdentity/scroll/settings"){rememberScrollState()}
    val timerMemory=key("$pageIdentity/memory/timer"){rememberSaveable(saver=NativePageMemory.Saver){NativePageMemory()}}
    val tasksMemory=key("$pageIdentity/memory/tasks"){rememberSaveable(saver=NativePageMemory.Saver){NativePageMemory()}}
    val statisticsMemory=key("$pageIdentity/memory/statistics"){rememberSaveable(saver=NativePageMemory.Saver){NativePageMemory()}}
    val settingsMemory=key("$pageIdentity/memory/settings"){rememberSaveable(saver=NativePageMemory.Saver){NativePageMemory()}}

    var worldHeight by remember{mutableIntStateOf(0)}
    val density=LocalDensity.current
    var displayedMinimal by remember{mutableStateOf(minimal)}
    var displayedImmersive by remember{mutableStateOf(immersive)}
    val timerOverSky=page=="timer"&&!displayedImmersive&&!pageMoving&&!(s.preferences.worldDisplayMode=="single"&&s.preferences.singleBuildingBackdrop=="maquette")
    NativeSystemBars(displayedImmersive,darkStatusScrim=timerOverSky)
    var modeMotion by remember{mutableStateOf(false)}
    var lastPageInteraction by remember{mutableLongStateOf(0L)}
    var pageTouchActive by remember{mutableStateOf(false)}
    LaunchedEffect(foreground){if(!foreground)pageTouchActive=false}
    LaunchedEffect(corePresented,worldReady,worldOpening,foreground,s.busy,modeMotion,lastPageInteraction,pageTouchActive,page,pageMoving){
        // Start with idle opportunities after the usable core's first frame,
        // while the world is still preparing. A tap mounts its target directly
        // and cancels this optional work; opening/route motion also takes priority.
        if(!corePresented||!foreground||worldReady&&worldOpening||s.busy||modeMotion||pageTouchActive||pageMoving)return@LaunchedEffect
        for(key in listOf("tasks","statistics","settings"))if(key !in pagesPrepared){
            val quiet=250-(android.os.SystemClock.uptimeMillis()-lastPageInteraction)
            if(quiet>0)delay(quiet)
            awaitNativePageIdle()
            pagesPrepared=pagesPrepared+key
            withFrameNanos{}
        }
    }
    var motionForeground by remember{mutableStateOf(true)}
    var viewportHeight by remember{mutableIntStateOf(0)}
    var viewportWidth by remember{mutableIntStateOf(0)}
    var navigationHeight by remember{mutableIntStateOf(0)}
    val currentViewport by rememberUpdatedState(IntSize(viewportWidth,viewportHeight))
    val currentNavigationHeight by rememberUpdatedState(navigationHeight)
    fun routeX(key:String):Float {
        val target=swipeTarget
        if(target!=null&&!immersive){
            val offset=swipeOffset.floatValue.roundToInt().toFloat()
            return when(key){settledPage->offset;target->offset+if(pageOrder.indexOf(target)>pageOrder.indexOf(settledPage))viewportWidth.toFloat()else -viewportWidth.toFloat();else->0f}
        }
        if(!pageMoving||immersive||key!=page&&key!=settledPage)return 0f
        // Read animation state inside graphicsLayer, rather than recomposing
        // the retained pages on every navigation frame.
        val progress=if(motionPage==page)pageTravel.value else 0f
        val offset=(-pageDirection*viewportWidth*progress).roundToInt().toFloat()
        return if(key==page)offset+pageDirection*viewportWidth else offset
    }

    fun finishSwipe(velocity:Float,cancel:Boolean=false){
        val target=swipeTarget?:return
        val direction=if(pageOrder.indexOf(target)>pageOrder.indexOf(settledPage))-1 else 1
        val commit=!cancel&&(kotlin.math.abs(swipeOffset.floatValue)>viewportWidth*.24f||velocity*direction>700f)
        swipeSettling=true
        swipeJob=routeScope.launch{
            val motion=Animatable(swipeOffset.floatValue)
            motion.animateTo(if(commit)direction*viewportWidth.toFloat()else 0f,tween(if(ui.reduceMotion)0 else 200,easing=FastOutSlowInEasing)){swipeOffset.floatValue=value}
            if(commit){page=target;settledPage=target;motionPage=target;pageTravel.snapTo(1f)}
            swipeTarget=null;swipeOffset.floatValue=0f;swipeSettling=false;swipeJob=null
        }
    }
    LaunchedEffect(foreground,immersive){if(!foreground||immersive){clearSwipe();settledPage=page;motionPage=page;pageTravel.snapTo(1f)}}

    val wideTimer=viewportWidth>viewportHeight||with(density){viewportWidth.toDp()}>=720.dp
    val safeSides=WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val sidePadding=safeSides.asPaddingValues()
    val layoutDirection=LocalLayoutDirection.current
    val safeLeft=sidePadding.calculateLeftPadding(layoutDirection)
    val safeRight=sidePadding.calculateRightPadding(layoutDirection)
    val pageBackground=MaterialTheme.colorScheme.background
    fun wideWorldWidth(total:androidx.compose.ui.unit.Dp)=safeLeft+(total-safeLeft-safeRight).coerceAtLeast(0.dp)*WIDE_WORLD_FRACTION
    val swipeWorldEdge=with(density){wideWorldWidth(viewportWidth.toDp()).toPx()}
    val currentNormalWidth by rememberUpdatedState(if(wideTimer)swipeWorldEdge.roundToInt() else viewportWidth)
    val normalReferenceHeight=if(navigationHeight>0&&viewportHeight>0)((viewportHeight-navigationHeight)*(if(wideTimer)1f else NORMAL_WORLD_FRACTION)).toInt().coerceAtLeast(1) else worldHeight
    var lastModeSize by remember{mutableStateOf(IntSize.Zero)}
    var modeFrame by remember{mutableStateOf<NativeModeFrame?>(null)}
    var timerPanelTop by remember{mutableIntStateOf(0)}
    val panelAlpha=remember{Animatable(1f)}
    val modeFrameAlpha=remember{Animatable(0f)}
    val glassConsumers=backdrop?.glassConsumers?:0
    SideEffect{backdrop?.requested=(immersive&&!ui.reduceTransparency&&android.os.Build.VERSION.SDK_INT>=31)||modeMotion||glassConsumers>0}
    DisposableEffect(lifecycle){val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)motionForeground=false else if(event==androidx.lifecycle.Lifecycle.Event.ON_START)motionForeground=true};lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer)}}
    LaunchedEffect(minimal,immersive,worldVisible,worldReady,motionForeground,ui.reduceMotion,viewportWidth){
        val size=IntSize(viewportWidth,viewportHeight)
        val resized=lastModeSize!=IntSize.Zero&&lastModeSize.width!=size.width;lastModeSize=size
        suspend fun settle(){
            displayedMinimal=minimal
            displayedImmersive=immersive
            panelAlpha.snapTo(1f)
            modeFrameAlpha.snapTo(0f)
            modeFrame=null
            modeMotion=false
        }
        if(!worldVisible||!worldReady||!motionForeground||ui.reduceMotion||resized||displayedImmersive==immersive){
            settle()
        }else{
            modeMotion=true
            val modeStarted=android.os.SystemClock.uptimeMillis()
            fun modeTrace(phase:String){if(BuildConfig.NATIVE_DIAGNOSTICS)android.util.Log.i("BlockcolcMode","phase=$phase entering=$immersive elapsedMs=${android.os.SystemClock.uptimeMillis()-modeStarted}")}
            try{
                val bounds=backdrop?.bounds
                val bottom=if(displayedImmersive)viewportHeight else normalReferenceHeight
                val frozen=coroutineScope{
                    val capture=async{withTimeoutOrNull(180){backdrop?.snapshot()}}
                    panelAlpha.animateTo(0f,tween(130,easing=FastOutSlowInEasing))
                    capture.await()
                }
                if(frozen!=null&&bounds!=null){
                    modeFrame=NativeModeFrame(frozen.asImageBitmap(),IntSize(bounds.width.roundToInt(),bounds.height.roundToInt()),bottom)
                    modeFrameAlpha.snapTo(1f)
                }else modeFrameAlpha.animateTo(1f,tween(80,easing=FastOutSlowInEasing))
                modeTrace(if(frozen==null)"scene-copy-unavailable"else"source-captured")
                displayedMinimal=minimal
                displayedImmersive=immersive
                withFrameNanos{}
                val presented=withTimeoutOrNull(750){
                    snapshotFlow{
                        val height=currentViewport.height
                        val wanted=if(immersive)height else ((height-currentNavigationHeight)*(if(wideTimer)1f else NORMAL_WORLD_FRACTION)).toInt()
                        val width=if(immersive)currentViewport.width else currentNormalWidth
                        wanted>0&&backdrop?.presentedWindow==NativePresentedWindow(width,wanted,0)
                    }.first{it}
                }
                modeTrace(if(presented==true)"projection-presented"else"projection-timeout")
                coroutineScope{
                    val fade=launch{modeFrameAlpha.animateTo(0f,tween(330,easing=FastOutSlowInEasing))}
                    panelAlpha.animateTo(1f,tween(360,easing=FastOutSlowInEasing))
                    fade.join()
                }
                modeTrace("motion-complete")
            }catch(error:kotlinx.coroutines.CancellationException){throw error}
            catch(error:Exception){modeTrace("fallback-${error.javaClass.simpleName}");if(BuildConfig.NATIVE_DIAGNOSTICS)android.util.Log.w("BlockcolcMode","Frame capture failed",error);settle()}
            finally{modeMotion=false;modeFrame=null}
        }
    }
    SideEffect{backdrop?.clipBottom=if(displayedImmersive)null else normalReferenceHeight.coerceAtLeast(1);backdrop?.immersive=displayedImmersive
        backdrop?.projectionHeight=if(displayedImmersive)viewportHeight else normalReferenceHeight
        backdrop?.projectionTop=0
    }
    BackHandler(enabled=immersive&&!ongoing){minimalSelection.value=false}
    BackHandler(enabled=!immersive&&page=="timer"&&worldInteraction.memory!=null){worldInteraction.closeMemory()}
    Box(Modifier.fillMaxSize().testTag(if(startupOpen)"workspace-ready"else"workspace-preparing")){
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
      BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent{if(pagesPrepared.size<4)lastPageInteraction=android.os.SystemClock.uptimeMillis();false}.pointerInput(Unit){
          awaitPointerEventScope{while(true){val event=awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
              if(pagesPrepared.size<4){pageTouchActive=event.changes.any{it.pressed};lastPageInteraction=android.os.SystemClock.uptimeMillis()}
          }}
      }.nativePageSwipe(enabled=foreground&&startupOpen&&!immersive&&!showSyncIssue&&!modeMotion&&!s.busy&&projectEditor==null&&editor==null&&!goal&&!manual&&!tutorial&&!about&&!accountOpen&&!friendsOpen&&s.importSummary==null&&s.backupImportIssue==null&&page==settledPage&&!swipeSettling,
          excluded={point->point.x<with(density){24.dp.toPx()}||point.x>viewportWidth-with(density){24.dp.toPx()}||point.y>=viewportHeight-navigationHeight||page=="timer"&&(if(wideTimer)point.x<swipeWorldEdge else point.y<normalReferenceHeight)},
          onStart={dx->
              val target=pageOrder.getOrNull(pageOrder.indexOf(settledPage)+if(dx<0)1 else -1)
              if(target==null)false else{swipeTarget=target;pagesPrepared=pagesPrepared+target;true}
          },onDrag={dx->swipeTarget?.let{target->swipeOffset.floatValue=if(pageOrder.indexOf(target)>pageOrder.indexOf(settledPage))dx.coerceIn(-viewportWidth.toFloat(),0f)else dx.coerceIn(0f,viewportWidth.toFloat())}},
          onEnd={finishSwipe(it)},onCancel={if(!swipeSettling)finishSwipe(0f,true)})
        .onSizeChanged{viewportHeight=it.height;viewportWidth=it.width}){
                 val wideWorld=wideWorldWidth(maxWidth)
                 if(corePresented)worldHost(worldVisible&&!pageMoving,s.ready&&s.error==null&&!s.refreshRequired&&projectEditor==null&&!immersive&&(page!="timer"||pageMoving),
                    worldVisible,s.preferences.lightingQuality,
                    // Keep the separately composited SurfaceView stationary.
                    // Sliding the ordinary pages over it avoids native surface
                    // placement transactions on every navigation frame, and
                    // keeps its touch coordinates at the real screen origin.
                     Modifier.fillMaxHeight().width(if(wideTimer&&!displayedImmersive)wideWorld else maxWidth).clipToBounds().drawWithContent{
                         clipRect(bottom=if(displayedImmersive)size.height else normalReferenceHeight.toFloat().coerceAtLeast(1f)){this@drawWithContent.drawContent()}
                     })
                 else if(worldVisible){
                     val worldSize=when{
                         immersive->Modifier.fillMaxHeight()
                         normalReferenceHeight>0->Modifier.height(with(density){normalReferenceHeight.toDp()})
                         else->Modifier.fillMaxHeight(NORMAL_WORLD_FRACTION)
                     }
                     val loading=ui.text("正在建造世界")
                     NativeLoadingScene(loading,Modifier.width(if(wideTimer&&!immersive)wideWorld else maxWidth).then(worldSize).semantics{
                         contentDescription=ui.text("聚落世界");stateDescription=loading
                     },embedded=true,progress=0.34f)
                 }
        if(modeMotion)NativeModeWorldCover(modeFrame,modeFrameAlpha.asState(),MaterialTheme.colorScheme.background,Modifier.fillMaxSize())
        // The transition cover consumes touch. Hide covered controls from
        // accessibility too, rather than advertising actions that cannot fire.
        // Measure/preload the real pages while the opaque loader is visible,
        // without painting their glass, weather and text beneath that loader.
        // The separate SurfaceView above continues building and presenting.
        Column(Modifier.fillMaxSize().imePadding().drawWithContent{if(startupOpen)drawContent()}.then(if(startupOpen&&!modeMotion)Modifier else Modifier.clearAndSetSemantics{})){
            Box(Modifier.weight(1f).clipToBounds().drawWithContent{
                drawContent()
                if(pageMoving&&!displayedImmersive){
                    val left=safeLeft.toPx()
                    val right=safeRight.toPx()
                    // The safe gutters stay at the display edges during the slide.
                    val leftOpacity=if(wideTimer&&worldVisible){
                        (-routeX("timer")/swipeWorldEdge.coerceAtLeast(1f)).coerceIn(0f,1f)
                    }else 1f
                    if(left>0f)drawRect(pageBackground,size=androidx.compose.ui.geometry.Size(left,size.height),alpha=leftOpacity)
                    if(right>0f)drawRect(pageBackground,topLeft=androidx.compose.ui.geometry.Offset(size.width-right,0f),size=androidx.compose.ui.geometry.Size(right,size.height))
                }
            }){
                if(s.refreshRequired)NativePageScroll(Modifier.windowInsetsPadding(safeSides).statusBarsPadding()){
                    val refresh=rememberNativeRequest(s)
                    Text(ui.text("记录已保存，页面暂未更新。"),style=MaterialTheme.typography.titleMedium)
                    NativeAction(ui.text("重试显示"),{refresh.submit{runtime.refreshWorkspace(it)}},pending=refresh.busy,enabled=!s.busy)
                    NativeRequestError(refresh)
                }else if(s.error!=null)NativePageScroll(Modifier.windowInsetsPadding(safeSides).statusBarsPadding()){
                    NativeHeading(ui.text("本地记录需要恢复"),ui.text("原文件已保留，请选择备份恢复。"))
                    NativeAction(ui.text("重试"),{runtime.start()},pending=s.busy,primary=false)
                    NativeAction(ui.text("恢复备份"),onImport,pending=s.busy)
                    s.message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                }else if(s.ready){
                    val timerVisible=projectEditor==null&&(immersive||page=="timer"||swipeTarget=="timer"||pageMoving&&settledPage=="timer")
                    val timerActive=timerVisible&&(page=="timer"||immersive)&&startupOpen&&foreground&&!pageMoving
                    val hasRoom=s.workspace?.takeIf{it.details==WorkspaceDetails.READY}?.achievements!=null
                    val friendsFocusing=remember(cloudView.friends){cloudView.friends.any{it.optString("status")=="accepted"&&friendLiveStatus(it,runtime.focusNow()).focusing}}
                    Box(Modifier.fillMaxSize().graphicsLayer{alpha=if(timerVisible)1f else 0f;translationX=routeX("timer")}.then(if(timerActive)Modifier else Modifier.clearAndSetSemantics{}).layout{measurable,constraints->val measured=measurable.measure(constraints);layout(measured.width,measured.height){if(timerVisible)measured.place(0,0)}}){key("$pageIdentity/timer"){NativePageActivation(timerActive){NativePageState("$pageIdentity/timer",timerScroll,timerMemory){NativeTimerPage(s,runtime,displayedMinimal,displayedImmersive,pool,submit.busy,delivered,submit.error,selectedTask,
                        onMinimal={minimalSelection.value=it},onAdjust={editor=it},onManual={manual=true},onCreate={projectEditor=ProjectEditor()},
                        onSubmit={draft->if(!submit.busy&&!delivered){heldReport=pool;submit.submit{runtime.submitReport(draft,it)}}},onWorldHeight={if(!displayedImmersive)worldHeight=it},memory=worldInteraction.memory,onCloseMemory=worldInteraction::closeMemory,panelVisibility=panelAlpha.asState(),active=timerActive,onPanelTop={timerPanelTop=it},wide=wideTimer,wideWorld=wideWorld,
                        minimalFriends=if(cloudView.account?.optBoolean("friendsEnabled")==true)({shown->NativeMinimalFriends(cloudView,shown&&foreground&&!friendsOpen,cloud::refreshFriends)}) else null,
                        clockNow=runtime::focusNow,worldInteraction=worldInteraction,hasRoom=hasRoom,onSelectTask={selectedTask=it},onFocusLaunch=::recordFocusLaunch,
                        onWorldStyle={runtime.updatePreferences{it.copy(interfaceStyle="immersive")}})}}}}
                    for(preparedPage in pagesPrepared.filter{it!="timer"})key(preparedPage){
                        val activePage=projectEditor==null&&!immersive&&page==preparedPage&&startupOpen&&foreground&&!pageMoving
                        var held by remember{mutableStateOf(s)}
                        if(activePage&&held!==s)held=s
                        val placedPage=projectEditor==null&&!immersive&&(page==preparedPage||swipeTarget==preparedPage||pageMoving&&settledPage==preparedPage)
                        Box(Modifier.fillMaxSize().graphicsLayer{alpha=if(placedPage)1f else 0f;translationX=routeX(preparedPage);clip=true}
                            .background(MaterialTheme.colorScheme.background).windowInsetsPadding(safeSides).statusBarsPadding()
                            .then(if(activePage)Modifier else Modifier.clearAndSetSemantics{}).layout{measurable,constraints->val measured=measurable.measure(constraints);layout(measured.width,measured.height){if(placedPage)measured.place(0,0)}}){
                            key("$pageIdentity/$preparedPage"){NativePageActivation(activePage){NativePageState("$pageIdentity/$preparedPage",when(preparedPage){"tasks"->tasksScroll;"statistics"->statisticsScroll;else->settingsScroll},when(preparedPage){"tasks"->tasksMemory;"statistics"->statisticsMemory;else->settingsMemory}){when(preparedPage){
                                "tasks"->NativeTasksPage(held,runtime,{projectEditor=ProjectEditor()},{goal=true},{titleEditor=it},{_,task->selectedTask=task;page="timer"},{projectEditor=ProjectEditor(nextHabit=true)},onView={worldInteraction.pick(it);page="timer"},onFriends={friendsOpen=true},friendsEnabled=cloudView.account?.optBoolean("friendsEnabled")==true,friendsFocusing=friendsFocusing)
                                "statistics"->NativeStatisticsPage(held,runtime)
                                "settings"->NativeSettingsPage(held,runtime,{tutorial=true},{about=true},onImport,onExport,audioSettings,weatherSettings,debugSettings,resourceSettings,notificationSettings,blueprintSettings,
                                    cloudSettings={NativeCloudSettings(cloudView){accountOpen=true}},updateSettings={NativeBetaSetting(updates)})
                            }}}}
                        }
                    }
                    if(projectEditor!=null)Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(safeSides).statusBarsPadding()){
                        NativeProjectEditor(projectEditor,s,runtime){projectEditor=null}
                    }
                }
            }
            if(showSyncIssue&&!displayedImmersive)Spacer(Modifier.fillMaxWidth().onSizeChanged{navigationHeight=it.height}
                .navigationBarsPadding().height(68.dp))
            else if(!displayedImmersive){
                val navBorder=MaterialTheme.colorScheme.outlineVariant
                Row(Modifier.fillMaxWidth().onSizeChanged{navigationHeight=it.height}.background(MaterialTheme.colorScheme.surface)
                .drawWithContent{drawContent();drawLine(navBorder,androidx.compose.ui.geometry.Offset.Zero,androidx.compose.ui.geometry.Offset(size.width,0f),1.dp.toPx())}
                .windowInsetsPadding(safeSides).navigationBarsPadding(),horizontalArrangement=Arrangement.SpaceEvenly){
                for((key,label,icon)in listOf(Triple("timer","计时","clock"),Triple("tasks","任务","tasks"),Triple("statistics","统计","chart"),Triple("settings","设置","gear"))){
                    var motion by remember{mutableIntStateOf(0)}
                    val tint=if(page==key)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    val interaction=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
                    Column(Modifier.weight(1f).height(68.dp).semantics{contentDescription=ui.text(label);selected=page==key;role=Role.Tab}.clickable(enabled=!s.busy,interactionSource=interaction,indication=null){
                        if(page!=key)NativeTactileAudio.tick(cloudContext,1120f)
                        motion++;clearSwipe();projectEditor=null;pagesPrepared=pagesPrepared+key;page=key
                    }.nativePressMotion(interaction,!s.busy).drawWithContent{
                        drawContent();if(page==key)drawRect(tint,androidx.compose.ui.geometry.Offset(size.width/2-1.5.dp.toPx(),size.height-9.dp.toPx()),androidx.compose.ui.geometry.Size(3.dp.toPx(),3.dp.toPx()))
                    }.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterVertically)){
                        NativeMotionGlyph(icon,motion,color=tint)
                        val visibleLabel=if(key=="statistics"&&ui.language=="en"&&LocalDensity.current.fontScale>1.3f)"Stats"else ui.text(label)
                        Text(visibleLabel,Modifier.fillMaxWidth().padding(horizontal=4.dp).testTag("navigation-label-$key"),color=tint,style=MaterialTheme.typography.labelSmall,
                            maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }}
        }
        if(showSyncIssue)NativeSyncIssueBanner(cloud,cloudView,Modifier.align(Alignment.BottomCenter))
        if(modeMotion)Box(Modifier.fillMaxSize().testTag("mode-transition").pointerInput(Unit){
            awaitPointerEventScope{while(true)awaitPointerEvent().changes.forEach{it.consume()}}
        })
        if(!startupOpen)NativeLoadingScene(ui.text("正在建造世界"),Modifier.fillMaxSize().pointerInput(Unit){
            awaitPointerEventScope{while(true)awaitPointerEvent().changes.forEach{it.consume()}}
        })
        if(!displayedImmersive&&!(page=="timer"&&!pageMoving))Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
            .background(MaterialTheme.colorScheme.background))
      }
    }
    val celebrationReady=worldReady&&(immersive||page=="timer")&&startupOpen&&s.timer?.surface!=TimerSurface.FOCUS
    NativeCelebrationOverlay(runtime.celebrations,foreground,celebrationReady)
    val bannerGap=with(density){12.dp.roundToPx()}
    val bannerInset=WindowInsets.safeDrawing.getTop(density)+bannerGap
    val bannerAnchor=if(timerPanelTop>0&&!wideTimer)timerPanelTop else viewportHeight-navigationHeight
    var bannerHeight by remember{mutableIntStateOf(0)}
    val bannerVisible=foreground&&startupOpen&&page=="timer"&&!modeMotion&&displayedImmersive==immersive
    NativeFocusIntegrityBanner(protectionNotice,bannerVisible,Modifier.align(Alignment.TopCenter)
        .offset{IntOffset(0,(bannerAnchor-bannerHeight-bannerGap).coerceAtLeast(bannerInset))}
        .padding(horizontal=20.dp).onSizeChanged{bannerHeight=it.height})
    }
    if(!startupOpen)return@classicContent
    NativePlanEditor(editor,s,runtime){editor=null}
    NativeTitleEditor(titleEditor,s,runtime){titleEditor=null}
    NativeGoalEditor(goal,s,runtime){goal=false}
    NativeManualEditor(manual,s,runtime,onStylePicker={
        manual=false
        runtime.updatePreferences{it.copy(interfaceStyle="immersive")}
    }){manual=false}
    val achievementSafe=foreground&&startupOpen&&!s.busy&&!s.refreshRequired&&s.error==null&&!s.setupRequired&&!s.tutorialPending&&!ongoing&&!modeMotion&&
        !manual&&!goal&&!tutorial&&!about&&editor==null&&projectEditor==null&&titleEditor==null&&s.importSummary==null&&s.backupImportIssue==null
    val completion=runtime.celebrations.completion()
    var completionClosing by remember{mutableStateOf(false)}
    fun closeCompletion(){if(!completionClosing){completionClosing=true;runtime.celebrations.closeCompletion()}}
    val completionShown=completion?.takeIf{achievementSafe&&worldReady&&page=="timer"}
    LaunchedEffect(completionShown){if(completionShown!=null)NativeTactileAudio.chime(cloudContext)}
    NativeSheet(completionShown,{ui.text("主体建筑完成")},::closeCompletion,onHidden={completionClosing=false}){notice->
        val colors=MaterialTheme.colorScheme
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Box(Modifier.size(36.dp).border(1.dp,colors.primary).background(colors.surfaceVariant),contentAlignment=Alignment.Center){
                PixelGlyph("cube",Modifier.size(20.dp),colors.primary)
            }
            Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                NativeText(ui.text("已落成纪念建筑"),NativeTextRole.CAPTION,color=colors.primary)
                Text(notice.title,style=MaterialTheme.typography.headlineMedium,color=colors.onBackground)
            }
        }
        NativeSeparator()
        Text(ui.text("这项长期工作已经在聚落中留下完整建筑。"),style=MaterialTheme.typography.bodyLarge,color=colors.onSurfaceVariant)
        NativeAction(ui.text(if(minimal)"留在此刻"else"回到聚落"),::closeCompletion,Modifier.fillMaxWidth(),tag="BUILD")
    }
    key(s.generation,runtime.committedWorld?.identity?.database){
        NativeAchievementUnlock(s.workspace?.achievements.orEmpty(),runtime,achievementSafe&&completion==null&&!completionClosing,page=="statistics",s.achievementAttention)
    }
    val tutorialVisible=(tutorial||s.tutorialPending)&&startupOpen&&!ongoing&&!s.setupRequired&&
        editor==null&&projectEditor==null&&s.importSummary==null&&s.backupImportIssue==null&&!accountOpen
    NativeTutorial(tutorialVisible,replay=tutorial,onPage={destination->
        if(tutorialReturnPage==null){
            tutorialReturnPage=page
            tutorialReturnMinimal=minimalSelection.value
        }
        if(minimalSelection.value==true)minimalSelection.value=false
        clearSwipe()
        pagesPrepared=pagesPrepared+destination
        page=destination
    },onHidden={
        tutorialReturnMinimal?.let{minimalSelection.value=it}
        tutorialReturnPage?.let{page=it}
        tutorialReturnPage=null
        tutorialReturnMinimal=null
    }){
        tutorial=false
        if(s.tutorialPending)runtime.finishTutorial()
    }
    NativeBackupConfirmation(s,onConfirmImport,onImport)
    NativeAboutSheet(about,updateView,updates){about=false}
}

private data class BackupSheetContent(val summary:String?,val issue:BackupImportIssue?)
@Composable private fun NativeBackupConfirmation(s:WorkspaceUiState,onConfirmImport:(Boolean)->Unit,onImport:()->Unit){
    val ui=LocalNativeUi.current
    fun tr(zh:String,en:String)=if(ui.language=="en")en else zh
    val immersed=LocalNativeSheetPortal.current!=null
    @Composable fun action(label:String,trigger:()->Unit,commit:Boolean=false,icon:String="check",danger:Boolean=false){
        if(immersed){
            val colors=MaterialTheme.colorScheme
            TextButton(trigger,enabled=!s.busy,contentPadding=PaddingValues(horizontal=0.dp,vertical=10.dp),
                colors=ButtonDefaults.textButtonColors(contentColor=if(danger)colors.error else colors.primary)){
                if(commit&&s.busy)NativeBusy(Modifier.padding(end=8.dp))
                else PixelGlyph(icon,Modifier.padding(end=8.dp).size(16.dp))
                Text(label,style=MaterialTheme.typography.bodyLarge)
            }
        }else NativeAction(label,trigger,Modifier.fillMaxWidth(),enabled=commit||!s.busy,
            pending=commit&&s.busy,primary=!commit||danger,danger=danger,icon=icon)
    }
    val model=if(s.importSummary==null&&s.backupImportIssue==null)null else BackupSheetContent(s.importSummary,s.backupImportIssue)
    NativeSheet(model,{if(it.issue==null)ui.text("恢复备份")else tr("导入未完成","Import not completed")},{onConfirmImport(false)},!s.busy,editing=true){state->
        if(state.issue==null){
            Text(checkNotNull(state.summary))
            action(ui.text("确认恢复"),{onConfirmImport(true)},commit=true,danger=true)
        }else{
            val reason=when(state.issue){
                BackupImportIssue.MEMORY->tr("可用内存不足，请稍后重试。","Not enough memory. Please try again.")
                BackupImportIssue.READ->tr("无法读取文件，请重新选择。","The file could not be read. Select it again.")
                BackupImportIssue.CHECKSUM->tr("备份校验不一致，文件可能不完整。","The backup checksum does not match; the file may be incomplete.")
                BackupImportIssue.VERSION->tr("暂不支持这个备份版本。","This backup version is not supported yet.")
                BackupImportIssue.LIMIT->tr("备份超过 100 MiB 上限。","The backup exceeds the 100 MiB limit.")
                BackupImportIssue.BUSY->tr("上一项操作仍在完成，请稍后重试。","Another operation is finishing. Please try again.")
                else->tr("备份内容未通过校验。","The backup contents did not pass validation.")
            }
            Text(reason,color=MaterialTheme.colorScheme.error)
            Text(tr("本次导入未替换当前记录。","This import has not replaced your records."))
            if(state.summary!=null)action(tr("重试恢复","Retry restore"),{onConfirmImport(true)},commit=true)
            action(tr("重新选择文件","Choose another file"),{onConfirmImport(false);onImport()},icon="plus")
        }
    }
}

private data class TutorialStep(val page:String,val title:String,val description:String)

@Composable private fun NativeTutorial(open:Boolean,replay:Boolean,onPage:(String)->Unit,onHidden:()->Unit,onClose:()->Unit){
    val ui=LocalNativeUi.current
    val lesson=remember(replay){
        val intro=if(replay)listOf(TutorialStep("settings","首次使用","首次使用可以创建任务。有旧记录时，选本地备份或登录原有账户。"))else emptyList()
        intro+listOf(
            TutorialStep("timer","滑动调整计时时长","上下滑动时间直接累加轮次，达今日剩余目标时磁吸提醒；轻点上方双线切换固定轮次与结束时间。"),
            TutorialStep("timer","单体建筑与双背景","轻点顶部项目标题切换大任务，轻点下方当前推进栏切换小任务；在设置中开启单体建筑后，还可任选建筑展台或真实天光。"),
            TutorialStep("tasks","把任务建成世界","大任务对应建筑，小任务的推进决定施工；习惯任务按轮次积累。"),
            TutorialStep("timer","专注、休息与汇报","专注时双击面板下方空白显示结束按钮，再双击可收起。休息后双击时间继续。提前完成或中止后，由你确认再开始。"),
            TutorialStep("timer","极简与便签","开启极简后左右滑动面板，查看便签、统计和好友；在时钟上上下滑动设定结束时间，再双击时间开始专注。"),
            TutorialStep("timer","世界的两种复位","复位视角仍围绕所选建筑；地图按钮返回整个聚落的总览。"),
            TutorialStep("timer","窗前的小书房","切换室内视角，从窗前看同一个聚落。成就解锁的摆设会自动放进书房。"),
            TutorialStep("statistics","回看每一天","点选或拖选热力图查看投入，展开纪念建筑和成就。"),
            TutorialStep("settings","让记录留在本机","设置可搜索并定位，恢复和导出备份，调整世界、字体、天气与声音。"),
            TutorialStep("settings","账户、同步与好友","账户可选，离线照常专注。登录后同步记录与设备偏好；导入的材质和音频留在本机。好友能看见什么，由你单独决定；其他设备可查看或接管计划。"),
        )
    }
    val navigate by rememberUpdatedState(onPage)
    val scroll=rememberScrollState()
    NativeSheet(true.takeIf{open},{ui.text("新手教程")},onClose,onHidden=onHidden,blurBackground=false,contentScroll=scroll){
        var index by rememberSaveable{mutableIntStateOf(0)}
        val step=lesson[index.coerceIn(0,lesson.lastIndex)]
        LaunchedEffect(open,step){
            if(open){scroll.scrollTo(0);navigate(step.page)}
        }
        val pageLabel=when(step.page){"tasks"->"任务";"statistics"->"统计";"settings"->"设置";else->"计时"}
        val colors=MaterialTheme.colorScheme
        NativeText("${ui.text(pageLabel)} · ${index+1} / ${lesson.size}",NativeTextRole.CAPTION,color=colors.primary,accent=true)
        Text(ui.text(step.title),style=MaterialTheme.typography.titleLarge,color=colors.onBackground)
        Text(ui.text(step.description),style=MaterialTheme.typography.bodyLarge,color=colors.onSurfaceVariant)
        if(step.title=="专注、休息与汇报"){
            var practiced by rememberSaveable{mutableStateOf(false)}
            NativeText(ui.text("在下方试一试。这里只是演示，不会开始或结束真实专注。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
            Box(Modifier.fillMaxWidth().heightIn(min=96.dp).border(1.dp,colors.outlineVariant).background(colors.background).padding(12.dp),contentAlignment=Alignment.Center){
                if(practiced)NativeText(ui.text("已学会唤出结束入口"),NativeTextRole.BODY,color=colors.primary)
                else NativeFocusExitControl(true,{practiced=true})
            }
        }
        if(step.title=="世界的两种复位"){
            var result by rememberSaveable{mutableStateOf<String?>(null)}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                NativeIconAction(ui.text("重置视角"),"reset",{result="视角已复位，仍围绕所选建筑"})
                NativeIconAction(ui.text("重置地图"),"map",{result="已返回整个聚落的总览"})
            }
            result?.let{NativeText(ui.text(it),NativeTextRole.CAPTION,color=colors.primary)}
        }
        Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
            if(index>0)NativeAction(ui.text("上一页"),{index--},Modifier.weight(1f),primary=false,icon="back")
            NativeAction(ui.text(if(index>=lesson.lastIndex)"开始使用" else "下一页"),{if(index>=lesson.lastIndex)onClose()else index++},Modifier.weight(1.4f))
        }
    }
}

/** Idle is a scheduling opportunity, not a timer bypass. The active launch
 * effect cancels/removes this handler on background, loading or interaction. */
private suspend fun awaitNativePageIdle()=kotlinx.coroutines.suspendCancellableCoroutine<Unit>{continuation->
    val queue=android.os.Looper.myQueue()
    val idle=android.os.MessageQueue.IdleHandler{if(continuation.isActive)continuation.resume(Unit);false}
    queue.addIdleHandler(idle)
    continuation.invokeOnCancellation{queue.removeIdleHandler(idle)}
}
