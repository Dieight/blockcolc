package com.blockcolc.preview.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.CommittedWorldInput
import com.blockcolc.preview.resources.ResourceWorldSelection
import com.blockcolc.preview.ui.NativeBackdrop
import com.blockcolc.preview.ui.NativePresentedWindow
import com.blockcolc.world.NativeAtmosphereFacts
import com.blockcolc.world.ImmersiveCameraCue
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceSite
import com.blockcolc.world.WorldInterfaceCompiler
import com.blockcolc.world.WorldInterfaceAnchor
import com.blockcolc.world.WorldInterfacePackets
import com.blockcolc.world.ImmersiveShot
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeHousePicks
import com.blockcolc.world.NativeInteriorItem
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.SourceWorldColor
import com.blockcolc.world.filament.NativeWorldView

/** UI-thread controller; immutable facts cross to the worker, GPU ownership
 * stays in NativeWorldView. A failed build keeps the prior rendered world. */
internal class NativeWorldHostOwner(
    context: Context,
    private val interaction: NativeWorldInteractionState = NativeWorldInteractionState(),
    coldCacheTag: String? = null,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val compactGeometry = BuildConfig.BUILD_TYPE != "benchmark" ||
        (context as? android.app.Activity)?.intent?.getBooleanExtra("p4UncompactedGeometry", false) != true
    private val session = NativeWorldSession(
        context,
        { main.post(it) },
        java.io.File(context.cacheDir, if (coldCacheTag != null) "p4-cold-$coldCacheTag" else "native-world"),
        compactGeometry = compactGeometry,
    )
    private var view: NativeWorldView? = null
    private var database: String? = null
    private var spatial: String? = null
    private var closed = false
    private var active = false
    private var target: CommittedWorldInput? = null
    private var quality = "cinematic"
    private var visible = false
    private var keepPreparingHidden = false
    var settlementChanging by mutableStateOf(false)
        private set
    var qualityChanging by mutableStateOf(false)
        private set
    private var preparationAllowed = true
    private var worldColor = SourceWorldColor()
    private var selected: String? = null
    private var resetVersion = 0L
    private val appContext=context.applicationContext
    private var labelFont="system"
    private val districtWorker=java.util.concurrent.Executors.newSingleThreadExecutor{task->Thread(task,"blockcolc-district")}
    private var districtTask:java.util.concurrent.Future<*>?=null
    private var districtEpoch=0L
    private var placingDistrict=false
    private var pendingReadout=false
    private fun cancelDistrictPlacement(){
        districtEpoch++;districtTask?.cancel(true);districtTask=null;placingDistrict=false;pendingReadout=false
    }
    private var districtScene:WorldInterfaceScene?=null
    private var districtPick=com.blockcolc.world.NativeWorldPickIndex.EMPTY
    private var placedViewport=0 to 0
    private var placedMeshes=listOf<com.blockcolc.world.NativePacketSource>()
    private var placedPick:com.blockcolc.world.NativeWorldPickIndex?=null
    private var districtLivestock=listOf<com.blockcolc.world.AnimalPoint>()
    private data class FacadeSurvey(val index:com.blockcolc.world.NativeWorldPickIndex,val building:String,val aspect:Double,val meshes:List<com.blockcolc.world.NativePacketSource>)
    @Volatile private var cachedFacade:Pair<FacadeSurvey,Double>?=null
    private var terrainGround: com.blockcolc.world.NativePrecipitationGround? = null
    private var districtSun:com.blockcolc.world.generation.BlockPoint?=null
    private var districtMeshes=listOf<com.blockcolc.world.NativePacketSource>()
    private data class InkPreparation(val camera:com.blockcolc.world.NativeSceneCamera,val width:Int,val height:Int,
        val picking:com.blockcolc.world.NativeWorldPickIndex,val room:com.blockcolc.world.NativePacketSource?,
        val pose:com.blockcolc.world.NativeInteriorPose?,val ground:com.blockcolc.world.NativePrecipitationGround?,
        val meshes:List<com.blockcolc.world.NativePacketSource>,val lightSky:Boolean)
    private var cachedInk:Pair<InkPreparation,com.blockcolc.world.WorldInkPlacement>?=null
    private var districtLightSky:Boolean?=null
    private var districtBuilding:String?=null
    private var arrivalBearing:Double?=null
    private var statisticsBearing:Double?=null
    private var districtAnchor:WorldInterfaceAnchor?=null
    private var districtPaper:Boolean?=null
    private var districtGround:com.blockcolc.world.NativePrecipitationGround?=null
    private var districtRoom:com.blockcolc.world.NativePacketSource?=null
    private val roomPickCompiler=com.blockcolc.world.NativeWorldPickCompiler()
    private var districtPackets:WorldInterfacePackets?=null
    var restoreOpeningPose:WorldOpeningArt?=null
    var rememberedOpening:WorldInterfaceScene?=null
    var rememberedOpeningLook=WorldOpeningLook.SETTLEMENT
    private var districtOpeningStamp:WorldOpeningStamp?=null
    private var districtWorldIdentity:WorldRequestIdentity?=null
    private var districtOpeningLook=WorldOpeningLook.SETTLEMENT
    private var districtOpeningQuality="cinematic"
    var onInterfaceAction:(String)->Unit={}
    var onInterfaceFailure:()->Unit={}
    var interfaceReady by mutableStateOf(false);private set
    var interfacePrepared by mutableStateOf(false);private set
    fun interfaceScene(value:WorldInterfaceScene?,buildingId:String?,font:String){
        if(closed||value==districtScene&&buildingId==districtBuilding&&labelFont==font)return
        labelFont=font
        if (value == null || districtScene == null ||
            (value.site == WorldInterfaceSite.STUDY) != (districtScene?.site == WorldInterfaceSite.STUDY)) {
            interfaceReady=false
            interfacePrepared=false
        }
        if(value==null || districtScene==null)arrivalBearing=null
        val old=districtScene
        val gallery=com.blockcolc.world.WorldInterfaceShot.GALLERY
        val exhibitChanged=value?.shot==gallery && old?.buildingId!=value.buildingId
        if(value!=null && old!=null && (value.site!=old.site || value.shot!=old.shot || exhibitChanged)){
            val incoming = view?.outdoorUserBearing ?: districtPackets?.layout?.framing?.anchor?.bearing ?: arrivalBearing
            if (value.shot == gallery && old.shot != gallery) statisticsBearing = incoming
            arrivalBearing=when{
                old.shot==gallery && value.shot!=gallery -> statisticsBearing
                value.shot==gallery -> incoming ?: Math.toRadians(52.0)
                // An index above the overview must not turn the valley behind the reader.
                old.shot == com.blockcolc.world.WorldInterfaceShot.OVERVIEW && value.site == WorldInterfaceSite.STATISTICS -> incoming
                old.site == WorldInterfaceSite.STATISTICS && value.shot == com.blockcolc.world.WorldInterfaceShot.OVERVIEW -> incoming
                else -> view?.outdoorUserBearing
            }
            cancelDistrictPlacement();view?.beginInterfaceTravel(value)
        }
        districtScene=value;districtBuilding=buildingId
        if(value==null){
            cancelDistrictPlacement();districtPackets=null;districtAnchor=null;view?.worldInterface(null)
        }else prepareDistrict(force=true)
    }
    private fun prepareDistrict(force:Boolean=false){
        if(!active||closed)return
        val value=districtScene?:return
        if((value.site==WorldInterfaceSite.STUDY)!=(study.roomScene!=null))return
        val camera=study.roomCamera?:return
        val building=if(value.shot==com.blockcolc.world.WorldInterfaceShot.GALLERY)
            study.roomTargets.firstOrNull{it.id==value.buildingId && !it.id.startsWith("reward:")}
                ?.let { com.blockcolc.world.WorldDistrictTour.constructed(it, districtPick) }
            else com.blockcolc.world.WorldDistrictTour.building(value.site,districtBuilding,study.roomTargets)?.let { selected ->
                if(value.shot in setOf(com.blockcolc.world.WorldInterfaceShot.QUICK,com.blockcolc.world.WorldInterfaceShot.ARMED,
                        com.blockcolc.world.WorldInterfaceShot.FOCUS)) com.blockcolc.world.WorldDistrictTour.constructed(selected,districtPick) else selected
            }
        // A start or deadline update may reuse the exact geometry while
        // changing the committed timer and its startup shot.
        val frameStamp=target?.takeIf{it.sceneIdentity==districtWorldIdentity}?.let{
            WorldOpeningStamp(it.identity.database,it.identity.replacementGeneration,it.document.sha256)
        }?:districtOpeningStamp
        val frameQuality=districtOpeningQuality
        val frameLook=districtOpeningLook
        val resume=rememberedOpening?.takeIf{it.shot.isOpeningShot()&&rememberedOpeningLook==frameLook}
        val openingBearing=restoreOpeningPose?.takeIf{
            it.belongsTo(frameStamp)&&it.view.matches(value,frameQuality,frameLook)&&it.fits(width.toFloat(),projectionHeight.toFloat())&&
                it.view.physicalBuilding==WorldOpeningView.buildingKey(building?.id)
        }?.view?.bearing
        val manual=arrivalBearing?:openingBearing
        val grazers=districtLivestock
        val meshes=districtMeshes
        val preferred=com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,study.roomTargets,study.roomScene?.pose,value.shot,manual)
        val ground=if(study.roomScene==null)terrainGround else null
        val anchor=com.blockcolc.world.WorldDistrictTour.visibleOverview(value,preferred,camera,study.roomTargets,width.toDouble()/projectionHeight.coerceAtLeast(1),ground)
        val roomSource=study.roomScene?.source
        val viewport=width to projectionHeight
        val metrics = appContext.resources.displayMetrics
        val area = view?.interfaceArea?.takeIf { it.width == width && it.height == projectionHeight }
            ?: com.blockcolc.world.WorldSafeArea(width, projectionHeight, metrics.density,
                fontScale = appContext.resources.configuration.fontScale)
        val realWorld=districtPick
        val pose=study.roomScene?.pose
        val town=study.roomTargets
        val lightSky=value.shot==com.blockcolc.world.WorldInterfaceShot.OVERVIEW || com.blockcolc.world.WorldInkPlacement.lightSky(environment.atmosphere)
        val samePlacement=placedMeshes==meshes && placedViewport==viewport && placedPick===realWorld && districtAnchor==anchor && districtPaper==camera.paper && ground===districtGround && roomSource===districtRoom && districtLightSky==lightSky
        if(placingDistrict && samePlacement){
            pendingReadout=pendingReadout||force
            return
        }
        if(!force && samePlacement)return
        placedViewport=viewport;placedPick=realWorld;placedMeshes=meshes
        districtGround=ground;districtRoom=roomSource;districtLightSky=lightSky
        districtAnchor=anchor;districtPaper=camera.paper
        // A gallery may need to lift over the preceding roof. Do not first commit an
        // unsurveyed pose, especially with animations disabled.
        if(districtPackets!=null && value.shot!=com.blockcolc.world.WorldInterfaceShot.GALLERY){
            val ratio=viewport.first.toDouble()/viewport.second.coerceAtLeast(1)
            val known=building?.let{b->cachedFacade?.takeIf{it.first==FacadeSurvey(realWorld,b.id,ratio,meshes)}?.second}
            val preview=if(manual==null && value.site==WorldInterfaceSite.CLOCK && known!=null)
                com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,town,pose,value.shot,known) else anchor
            view?.aimInterface(com.blockcolc.world.WorldInterfaceArchitecture.layout(value.copy(objects=emptyList()),preview).framing)
        }
        val ticket=++districtEpoch
        districtTask?.cancel(true)
        placingDistrict=true;pendingReadout=false
        // Lighting can be sampled while terrain and the GPU upload are in flight.
        // Survey a fresh camera against the light the user will actually see.
        // A cached or manually chosen view remains stable throughout the shot.
        val sun = environment.atmosphere?.sun?.sunPosition?.let { p ->
            val length = kotlin.math.sqrt(p.x*p.x + p.y*p.y + p.z*p.z)
            if (length > 1e-6) com.blockcolc.world.generation.BlockPoint(p.x/length,p.y/length,p.z/length) else null
        } ?: districtSun
        val queuedAt=System.nanoTime()
        districtTask=districtWorker.submit{
            val started=System.nanoTime()
            runCatching{
                val roomPick=roomSource?.let{roomPickCompiler.prepare(listOf(it),true)}?:com.blockcolc.world.NativeWorldPickIndex.EMPTY
                val occlusion=com.blockcolc.world.WorldInterfaceOcclusion(ground,roomPick)
                val preparation=InkPreparation(camera,viewport.first,viewport.second,realWorld,roomSource,pose,ground,meshes,lightSky)
                val ink=cachedInk?.takeIf{it.first==preparation}?.second?:com.blockcolc.world.WorldInkPlacement(camera,town,pose,viewport.first,viewport.second,realWorld,occlusion,if(roomSource==null)meshes else listOf(roomSource),lightSky).also{cachedInk=preparation to it}
                val beforeSurvey=System.nanoTime()
                if(openingBearing!=null&&building!=null){
                    val ratio=viewport.first.toDouble()/viewport.second
                    cachedFacade=FacadeSurvey(realWorld,building.id,ratio,meshes) to openingBearing
                }
                val address=if(manual==null && building!=null && value.site==WorldInterfaceSite.CLOCK && viewport.first>0 && viewport.second>0){
                    val ratio=viewport.first.toDouble()/viewport.second
                    val key=FacadeSurvey(realWorld,building.id,ratio,meshes)
                    val heading=cachedFacade?.takeIf{it.first==key}?.second?:com.blockcolc.world.WorldDistrictTour.facadeBearing(camera,building,town,realWorld,grazers,ratio,occlusion,sun,meshes).also{cachedFacade=key to it}
                    com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,town,pose,value.shot,heading)
                }else anchor
                val surveyNs=System.nanoTime()-beforeSurvey
                val frame = ink.cameraFrame(value, address, area)
                WorldInterfacePackets(frame, WorldInterfaceCompiler.emptyStructure, WorldInterfaceCompiler.emptyReadout,
                    occlusion, meshes.find { it.owner == "building:" + building?.id },
                    com.blockcolc.world.WorldInterfaceCost(placeNs = System.nanoTime() - beforeSurvey - surveyNs,
                        queueNs = started - queuedAt, surveyNs = surveyNs), lightSky)
            }.onSuccess{result->main.post{
                if(!closed&&ticket==districtEpoch){
                    districtPackets=result
                    interfacePrepared=true
                    view?.worldInterface(result)
                    if(frameStamp!=null&&resume!=null){
                        val cache=WorldOpeningCache.get(appContext)
                        if(resume.shot==value.shot&&resume.buildingId==value.buildingId){
                            cache.prepare(frameStamp,frameQuality,frameLook,result.layout,meshes)
                        } else if(roomSource==null){
                            val facade=com.blockcolc.world.WorldDistrictTour.building(WorldInterfaceSite.CLOCK,resume.buildingId,town)?.let{
                                if(resume.shot==com.blockcolc.world.WorldInterfaceShot.REST)it
                                else com.blockcolc.world.WorldDistrictTour.constructed(it,realWorld)
                            }
                            cache.prepare(frameStamp,frameQuality,frameLook,resume,viewport.first,viewport.second,facade?.id,meshes){
                                val occlusion=com.blockcolc.world.WorldInterfaceOcclusion(ground)
                                val ratio=viewport.first.toDouble()/viewport.second
                                val bearing=facade?.let{com.blockcolc.world.WorldDistrictTour.facadeBearing(camera,it,town,realWorld,grazers,ratio,occlusion,sun,meshes)}
                                val anchor=com.blockcolc.world.WorldDistrictTour.anchor(WorldInterfaceSite.CLOCK,camera,facade,town,null,resume.shot,bearing)
                                val ink=com.blockcolc.world.WorldInkPlacement(camera,town,null,viewport.first,viewport.second,realWorld,occlusion,meshes,lightSky)
                                ink.cameraFrame(resume,anchor)
                            }
                        }
                    }
                    placingDistrict=false
                    if(pendingReadout){pendingReadout=false;prepareDistrict(force=true)}
                }
            }}.onFailure{e->main.post{if(!closed&&ticket==districtEpoch){
                placingDistrict=false;pendingReadout=false
                android.util.Log.e("BlockcolcWorld","District geometry preparation failed",e)
                onInterfaceFailure()
            }}}
        }
    }
    private var immersiveCue: ImmersiveCameraCue? = null
    private var reduceCameraMotion = false
    fun direct(cue: ImmersiveCameraCue?, reduceMotion: Boolean) {
        if (closed || cue == immersiveCue && (cue == null || reduceMotion == reduceCameraMotion)) return
        immersiveCue = cue
        reduceCameraMotion = reduceMotion
        if (hasScene) {
            view?.direct(cue, reduceMotion)
            if (cue == null) view?.navigate(selected)
        }
    }
    var openingTarget: String? = null
    var onBuildingPicked: (String) -> Unit = {}
    private var openingConsumed = false
    var opening by mutableStateOf(true)
        private set

    private var buildingCondition: Int? = null
    private var outlineVisibility = "current"
    private var resourceSelection: ResourceWorldSelection? = ResourceWorldSelection()
    private var narrative = WorldDisplayNarrative.SETTLEMENT
    private var singleBackdrop = SingleBuildingBackdrop.MAQUETTE
    private var singleOwnerId: String? = null
    private var darkTheme = false

    private var width = 0
    private var height = 0
    private var projectionHeight = 0
    private var projectionTop = 0
    private var projectionEpoch = 0L
    private var backdrop: NativeBackdrop? = null
    private var clipBottom: Int? = null

    private var nextSoundField=SettlementSoundField.EMPTY
    private var soundField=SettlementSoundField.EMPTY
    private var source:String?=null
    fun audio(primary:String?) {
        if(source==primary)return
        source=primary
        attachListener()
    }

    private fun attachListener() {
        val selected=source
        val field=soundField
        val host=view
        if (selected==null || field===SettlementSoundField.EMPTY) {
            host?.sceneListener(null)
            com.blockcolc.audio.AmbientAudioHost.scene()
            return
        }
        host?.sceneListener { x,z,radius,heading,indoor ->
            val mix=field.mix(selected,x,z,radius,heading,indoor)
            main.post {
                if (!closed && host===view && source==selected && field===soundField) {
                    com.blockcolc.audio.AmbientAudioHost.scene(mix.left,mix.right,mix.rain)
                }
            }
        }
    }

    private var nextNeighbourhood=Neighbourhood.EMPTY
    var harbour by mutableStateOf(-1L to Neighbourhood.EMPTY)
        private set
    private var houseSelection: Pair<NativeHousePicks, (Int) -> Unit>? = null

    suspend fun showNeighbours(id: Long, layout: Neighbourhood, lights: List<VisitorLight>, open: (Int) -> Unit) {
        if (layout === Neighbourhood.EMPTY || lights.isEmpty() && houseSelection == null) return
        val next = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            GuestHouses.prepare(layout, lights)
        }
        if (!closed && id == pendingPresentation && id == harbour.first) {
            houseSelection = if (next.picks === NativeHousePicks.EMPTY) null else next.picks to open
            view?.neighbours(id, next.source, next.solids, next.picks)
        }
    }

    private var pendingPresentation = -1L
    private var pendingView: NativeGeneratedScene? = null
    private var epoch = 0L
    private var recreateNeeded = false

    private val study = StudyRoomCoordinator(
        context = context,
        main = main,
        isClosed = { closed },
        currentView = { view },
        currentSelection = { resourceSelection },
        currentDimensions = { width to projectionHeight },
        onRoomChanged = { prepareDistrict() },
    )
    private val environment = WorldEnvironmentSampler(
        main = main,
        isClosed = { closed },
        isActive = { active },
        pendingPresentation = { pendingPresentation },
        currentView = { view },
    )

    val roomLoading: Boolean get() = study.roomLoading
    val roomError: Boolean get() = study.roomError

    fun interior(value: Boolean, items: List<NativeInteriorItem>) = study.setInterior(value, items)
    fun retryRoom() = study.retry()

    var targetIds by mutableStateOf<List<String>>(emptyList())
        private set

    private data class PreparationKey(
        val request: WorldRequestIdentity,
        val environment: String,
        val quality: String,
        val buildingCondition: Int?,
        val outlines: String,
        val resources: ResourceWorldSelection,
        val narrative: WorldDisplayNarrative = WorldDisplayNarrative.SETTLEMENT,
        val singleBackdrop: SingleBuildingBackdrop = SingleBuildingBackdrop.MAQUETTE,
        val singleOwnerId: String? = null,
        val darkSurface: Boolean = false,
        val durationDigest: String? = null,
        val immersiveInterface: Boolean = false,
    )

    private var queued by mutableStateOf<PreparationKey?>(null)
    private var pendingKey: PreparationKey? = null
    private var residentKey by mutableStateOf<PreparationKey?>(null)
    private val paperResources = ResourceWorldSelection()

    // An interactive retained scene can still belong to the previous commit.
    // Only its own GPU acknowledgement makes the requested scene current.
    fun presentedAppearance(
        environment: String?,
        quality: String,
        narrative: WorldDisplayNarrative = this.narrative,
        singleBackdrop: SingleBuildingBackdrop = this.singleBackdrop,
    ): Boolean = residentKey?.let {
        it.environment == environment &&
            it.quality == quality &&
            it.narrative == narrative &&
            (narrative != WorldDisplayNarrative.SINGLE || it.singleBackdrop == singleBackdrop)
    } == true

    fun currentScene(
        input: CommittedWorldInput?,
        quality: String,
        condition: Int?,
        outlines: String,
        resources: ResourceWorldSelection?,
        narrative: WorldDisplayNarrative = WorldDisplayNarrative.SETTLEMENT,
        singleBackdrop: SingleBuildingBackdrop = SingleBuildingBackdrop.MAQUETTE,
        singleOwnerId: String? = null,
        darkSurface: Boolean = false,
    ): Boolean = input != null && hasScene && !loading && !error && !roomLoading && !roomError && residentKey == queued &&
        (if (quality == "paper") paperResources else resources)?.let {
            residentKey == PreparationKey(
                input.sceneIdentity,
                input.environmentStyle,
                quality,
                condition,
                outlines,
                it,
                narrative,
                singleBackdrop,
                singleOwnerId,
                if (narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE) darkSurface else false,
                input.duration?.digest,
                districtScene != null,
            )
        } == true

    var viewKey by mutableStateOf<Long?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set
    var hasScene by mutableStateOf(false)
        private set
    var loadProgress by mutableFloatStateOf(0.18f)
        private set
    var singleSwitching by mutableStateOf(false)
        private set

    fun projectionWindow(height: Int, top: Int, target: NativeBackdrop?) {
        backdrop = target
        if (projectionHeight == height && projectionTop == top) return
        val first = projectionHeight <= 0
        projectionHeight = height
        projectionTop = top
        presentProjection()
        if (first && height > 0 && active && queued == null) main.post { if (!closed) request(this.target, visible, quality) }
        if (!first) {
            study.onViewportChanged()
            if (districtScene != null) prepareDistrict()
        }
    }

    private fun presentProjection() {
        backdrop?.presentedWindow = null
        val ticket = ++projectionEpoch
        val current = view ?: return
        val window = NativePresentedWindow(width, projectionHeight, projectionTop)
        current.projectionWindow(window.height, window.top, window.width) {
            if (!closed && ticket == projectionEpoch && view === current) backdrop?.presentedWindow = window
        }
    }

    fun clip(value: Int?) {
        clipBottom = value
        view?.visibleRegion(value)
    }

    // `visible` already includes the route and Activity lifecycle. `active` is
    // updated by the later request effect; gating here on its previous value
    // left a retained world without glass after returning from Settings.
    fun backdrop(target: NativeBackdrop?, visible: Boolean, bounds: Rect) {
        target?.configure(view, visible && !error, bounds)
    }

    fun resize(width: Int, height: Int) {
        val firstSize = this.width <= 0 || this.height <= 0
        val widthChanged = this.width != width
        this.width = width
        this.height = height
        if (widthChanged && projectionHeight > 0) presentProjection()
        if (firstSize && width > 0 && height > 0) main.post { if (!closed && active && queued == null) request(target, visible, quality) }
        if (!firstSize && widthChanged) {
            study.onViewportChanged()
            if (districtScene != null) prepareDistrict()
        }
    }

    fun createView(context: Context, key: Long): NativeWorldView {
        return com.blockcolc.preview.NativeStartupTrace.measure("world-view-create", benchmark = true) { createViewNow(context, key).also(::connectDistrict) }
    }

    private fun startEnvironment(presentation: Long) {
        // The packet already contains the initial atmosphere. Avoid restaging
        // a changed sample while the visible cold-start camera is gliding.
        if (opening) return
        environment.start(
            presentation = presentation,
            isMaquette = narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE,
            darkForMaquette = darkTheme,
        )
    }

    private fun createViewNow(context: Context, key: Long): NativeWorldView {
        check(!closed && key == viewKey && view == null)
        val input = checkNotNull(pendingView)
        // Same signed performance build, with the stock renderer as control.
        val stockShadows = BuildConfig.BUILD_TYPE == "benchmark" &&
            (context as? android.app.Activity)?.intent?.getBooleanExtra("p4StockShadows", false) == true
        val next = NativeWorldView.generated(
            context,
            input,
            { generation, revision, presentation ->
                if (!closed && key == viewKey && active && presentation == pendingPresentation && queued == pendingKey &&
                    target?.sceneIdentity?.let { it.replacementGeneration == generation && it.revision == revision } == true
                ) {
                    residentKey = pendingKey
                    harbour = presentation to nextNeighbourhood
                    soundField=nextSoundField
                    attachListener()
                    backdrop?.presentedWorld = pendingKey?.request
                    loading = false
                    hasScene = true
                    loadProgress = 1f
                    singleSwitching = false
                    settlementChanging = false
                    qualityChanging = false
                    pendingKey?.request?.let { interaction.scene(it.database, it.replacementGeneration, targetIds) }
                    if (visible) playOpening()
                    com.blockcolc.preview.NativeStartupTrace.point("world-presented")
                    if (visible) startEnvironment(presentation) else view?.pause()
                }
            },
            { status ->
                if (!closed && key == viewKey && status == "NATIVE_PREPARED") {
                    if (loading) loadProgress = maxOf(loadProgress, 0.86f)
                    com.blockcolc.preview.NativeStartupTrace.point("world-renderer-prepared")
                    immersiveCue?.let { view?.direct(it, reduceCameraMotion) }
                }
                if (!closed && key == viewKey && status == "NATIVE_SUBMITTED") {
                    if (loading) loadProgress = maxOf(loadProgress, 0.90f)
                    com.blockcolc.preview.NativeStartupTrace.point("world-first-submitted")
                }
                if (!closed && key == viewKey && status == "NATIVE_INTERIOR_ERROR") study.onInteriorError()
                // A callback from a retired engine must not mark its successor as
                // broken. A fatal renderer cannot be repaired by updateGenerated.
                if (!closed && key == viewKey && (status.startsWith("ERROR:") || status == "NATIVE_UPDATE_ERROR")) {
                    environment.stop()
                    opening = false
                    study.clearLoading()
                    singleSwitching = false
                    recreateNeeded = true
                    residentKey = null
                    pendingKey = null
                    queued = null
                    loading = false
                    error = true
                    if (districtScene != null) { interfaceReady = false; onInterfaceFailure() }
                }
            },
            { generation, revision, presentation, id ->
                val resident = residentKey?.request
                if (!closed && key == viewKey && active && hasScene && !loading && !error && !interaction.indoors &&
                    interaction.resetVersion == resetVersion && interaction.selected == selected &&
                    presentation == pendingPresentation && resident == target?.sceneIdentity &&
                    resident?.replacementGeneration == generation && resident.revision == revision && id in targetIds
                ) {
                    val timerOnly = immersiveCue?.let { it.shot == ImmersiveShot.FOCUS || it.shot == ImmersiveShot.REPORT }
                        ?: (backdrop?.immersive == true)
                    if (timerOnly) interaction.focusWithoutMemory(id)
                    else {
                        interaction.pick(id)
                        onBuildingPicked(id)
                    }
                }
            },
            optimizeRendering = !stockShadows,
            measuredWidth = width,
            measuredHeight = height,
            onCameraMoved = { main.post { if (!closed) interaction.markCameraMoved() } },
            onWorldTap = { main.post { if (!closed) interaction.recordWorldTap() } },
            onHousePicked = { presentation, picks, slot ->
                val selectedHouse = houseSelection
                if (!closed && key == viewKey && active && hasScene && !loading && !error && !interaction.indoors &&
                    presentation == pendingPresentation && presentation == harbour.first &&
                    residentKey?.request == target?.sceneIdentity && selectedHouse != null && selectedHouse.first === picks
                ) selectedHouse.second(slot)
            },
        )
        view = next
        study.attachToView(next)
        presentProjection()
        next.visibleRegion(clipBottom)
        pendingView = null
        next.navigate(selected)
        if (!openingConsumed) next.prepareOpening(openingTarget)
        next.worldColor(worldColor)
        if (active) next.resume()
        return next
    }

    fun navigate(id: String?, version: Long, animate: Boolean = false) {
        if (closed) return
        val reset = version != resetVersion
        val changed = id != selected
        selected = id
        resetVersion = version
        if (immersiveCue != null && !reset && (!changed || immersiveCue?.buildingId == id)) return
        view?.navigate(id, reset, animate = animate && !reset && changed, reduceMotion = immersiveCue != null && reduceCameraMotion)
    }

    private fun connectDistrict(next:NativeWorldView) {
        next.onInterfaceAction=onInterfaceAction@{action->
            if (closed || !active || error || view !== next) return@onInterfaceAction
            val scene = districtScene
            val allowed = action.startsWith("gesture/") ||
                action.startsWith("day-range/") && scene?.site == com.blockcolc.world.WorldInterfaceSite.STATISTICS ||
                action.startsWith("time/") && scene?.timeScale != null ||
                action.startsWith("furniture/") && study.roomScene?.items?.any { "furniture/" + it.id == action } == true ||
                scene?.acceptsSpatialHit(action) { it in targetIds } == true ||
                scene?.objects?.any { it.action == action } == true
            if (allowed) onInterfaceAction(action)
        }
        next.onInterfacePresented={if(!closed&&view===next&&districtScene!=null)interfaceReady=true}
        districtPackets?.let(next::worldInterface)
        if(immersiveCue!=null){
            if(!openingConsumed)next.prepareOpening(openingTarget,stationary=true)
            immersiveCue?.let{next.direct(it,reduceCameraMotion)}
            prepareDistrict()
        }
    }

    fun color(value: SourceWorldColor) {
        if (closed || worldColor == value) return
        worldColor = value
        view?.worldColor(value)
    }

    fun atmosphere(value: NativeAtmosphereFacts?) {
        val before = environment.atmosphere
        if (closed || !environment.setAtmosphere(value)) return
        if (districtScene != null && com.blockcolc.world.WorldInkPlacement.lightSky(before) != com.blockcolc.world.WorldInkPlacement.lightSky(value)) {
            prepareDistrict()
        }
        if (active && hasScene && residentKey == queued) startEnvironment(pendingPresentation)
    }

    private fun playOpening() {
        if (openingConsumed) {
            immersiveCue?.let { view?.direct(it, reduceCameraMotion) }
            return
        }
        val key = viewKey
        openingConsumed = true
        selected = openingTarget?.takeIf { it in targetIds }
        interaction.focusWithoutMemory(selected)
        val cue = immersiveCue
        if (cue != null) {
            opening = false
            view?.direct(cue, reduceCameraMotion)
        } else view?.playOpening(selected) {
            if (!closed && key == viewKey) {
                opening = false
                com.blockcolc.preview.NativeStartupTrace.point("world-opening-finished")
                if (visible && active && hasScene && !error && residentKey != null && residentKey == queued) {
                    startEnvironment(pendingPresentation)
                }
            }
        }
    }

    fun request(
        input: CommittedWorldInput?,
        visible: Boolean,
        quality: String,
        buildingCondition: Int? = this.buildingCondition,
        outlineVisibility: String = this.outlineVisibility,
        resourceSelection: ResourceWorldSelection? = this.resourceSelection,
        allowPreparation: Boolean = this.preparationAllowed,
        prepareHidden: Boolean = this.keepPreparingHidden,
        narrative: WorldDisplayNarrative = this.narrative,
        singleBackdrop: SingleBuildingBackdrop = this.singleBackdrop,
        singleOwnerId: String? = this.singleOwnerId,
        darkSurface: Boolean = this.darkTheme,
    ) {
        check(Looper.myLooper() == Looper.getMainLooper())
        require(buildingCondition == null || buildingCondition in 0..10000)
        val outlines = com.blockcolc.world.NativeOutlineVisibility.fromWire(outlineVisibility)
        if (closed) return
        val changedSettlement = target != null && input != null && (
            target?.environmentStyle != input.environmentStyle ||
                this.narrative != narrative ||
                (narrative == WorldDisplayNarrative.SINGLE && this.singleBackdrop != singleBackdrop)
            )
        val updatedOpeningState = input != null && input.identity != target?.identity && input.sceneIdentity == target?.sceneIdentity
        val changedQuality = target != null && this.quality != quality
        val switchingSingle = narrative == WorldDisplayNarrative.SINGLE && this.narrative == WorldDisplayNarrative.SINGLE &&
            hasScene && !changedSettlement && !changedQuality && this.singleOwnerId != null && singleOwnerId != null &&
            this.singleOwnerId != singleOwnerId
        if (this.buildingCondition != buildingCondition) environment.invalidateApplied()
        if (changedSettlement) settlementChanging = true
        if (changedQuality) qualityChanging = true
        if (changedSettlement || changedQuality) error = false
        if (switchingSingle) singleSwitching = true
        val resourcesChanged = this.resourceSelection != resourceSelection
        if (resourcesChanged) study.onResourcesChanged()
        this.target = input
        this.quality = quality
        this.buildingCondition = buildingCondition
        this.outlineVisibility = outlineVisibility
        this.resourceSelection = resourceSelection
        preparationAllowed = allowPreparation
        if (resourcesChanged) study.refreshIfIndoors()
        this.narrative = narrative
        this.singleBackdrop = singleBackdrop
        this.singleOwnerId = singleOwnerId
        this.darkTheme = darkSurface
        val wasActive = active
        val wasVisible = this.visible
        this.visible = visible
        keepPreparingHidden = prepareHidden
        active = visible || prepareHidden && (settlementChanging || qualityChanging) && !error
        if (!active) {
            if (wasActive) {
                cancelDistrictPlacement()
                session.cancelPending()
                environment.stop()
                singleSwitching = false
                queued = null
                if (residentKey == null) pendingPresentation = -1
                view?.pause()
            }
            return
        }
        if (!wasActive) prepareDistrict(force = true)
        if (!wasActive || visible && !wasVisible) view?.resume()
        if (input == null) return
        val changingAppearance = settlementChanging || qualityChanging
        if (changingAppearance) {
            loading = true
            loadProgress = 0.18f
        }
        if (!allowPreparation && !hasScene) {
            loading = true
            return
        }
        val selectedResources = if (quality == "paper") paperResources else resourceSelection ?: run {
            loading = !hasScene || changingAppearance
            return
        }
        val facts = environment.atmosphere?.takeIf {
            narrative == WorldDisplayNarrative.SINGLE || it.inputs.ocean == (input.environmentStyle == "ocean-island")
        } ?: run {
            loading = !hasScene || changingAppearance
            return
        }
        // CPU preparation may finish before the first Compose measurement.
        // Do not fit the initial camera to an arbitrary fallback aspect ratio.
        if (width <= 0 || height <= 0 || projectionHeight <= 0) {
            loading = !hasScene || changingAppearance
            return
        }
        val effectiveDark = narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE && darkSurface
        val includeInterface = districtScene != null
        val key = PreparationKey(
            input.sceneIdentity,
            input.environmentStyle,
            quality,
            buildingCondition,
            outlineVisibility,
            selectedResources,
            narrative,
            singleBackdrop,
            singleOwnerId,
            effectiveDark,
            input.duration?.digest,
            includeInterface,
        )
        if (queued == key) {
            if (updatedOpeningState && includeInterface) prepareDistrict(force = true)
            return
        }
        if (hasScene && view != null && !recreateNeeded && !error && residentKey == key && pendingKey == key) {
            queued = key
            loading = false
            loadProgress = 1f
            singleSwitching = false
            settlementChanging = false
            qualityChanging = false
            if (visible) {
                playOpening()
                startEnvironment(pendingPresentation)
            } else {
                view?.pause()
            }
            return
        }
        environment.stop()
        queued = key
        loading = !hasScene || changingAppearance
        if (loading) loadProgress = 0.18f
        error = false
        val tier = when (quality) {
            "paper" -> NativeLightingQuality.PAPER
            "performance" -> NativeLightingQuality.LOW
            "balanced" -> NativeLightingQuality.BALANCED
            else -> NativeLightingQuality.HIGH
        }
        val aspect = width.toDouble() / projectionHeight
        val priorSpatial = spatial
        session.request(
            input.sceneIdentity,
            input.document,
            WorldTerrainOptions(
                rendering = WorldRenderOptions(
                    facts.time,
                    zone = facts.inputs.zone,
                    quality = tier,
                    aspect = aspect,
                    worldColor = worldColor,
                    weather = facts.inputs.weather,
                    coordinates = facts.inputs.coordinates,
                    atmosphere = facts,
                    outlines = outlines,
                    narrative = narrative,
                    singleBackdrop = singleBackdrop,
                    singleOwnerId = singleOwnerId,
                    darkSurface = effectiveDark,
                    immersiveInterface = includeInterface,
                ),
                buildingCondition = buildingCondition,
                resourceSelection = selectedResources,
                duration = input.duration,
            ),
            onReady = { prepared ->
                if (!closed && active && queued == key && target?.sceneIdentity == prepared.identity) {
                    val frame = checkNotNull(prepared.frame)
                    val changedDatabase = database != prepared.identity.database
                    pendingKey = key
                    nextNeighbourhood=frame.neighbourhood
                    nextSoundField=frame.soundField
                    pendingPresentation = frame.scene.presentationIdentity
                    targetIds = frame.scene.orbitTargets.map { it.id }
                    terrainGround = frame.precipitationContext.ground.takeIf { includeInterface }
                    districtPick=frame.scene.picking
                    val openingStamp=WorldOpeningStamp(prepared.identity.database,prepared.identity.replacementGeneration,prepared.sourceSha)
                    // A committed phase can change the opening even when scene preparation reuses every mesh.
                    val openingChanged=includeInterface&&districtOpeningStamp!=openingStamp
                    districtWorldIdentity=prepared.identity
                    districtOpeningStamp=openingStamp
                    districtOpeningLook=WorldOpeningLook.from(key.narrative,key.singleBackdrop)
                    districtOpeningQuality=key.quality
                    districtSun=frame.scene.environment.sky?.sunDirection
                    districtMeshes=if(includeInterface)frame.scene.sources.filter{it.layer==com.blockcolc.world.NativePacketLayer.STATIC && it.world!=null} else emptyList()
                    districtLivestock=frame.scene.animals?.initial?.agents?.filter{it.kind=="land"}?.map{it.position}.orEmpty()
                    study.onSceneCameraUpdated(
                        frame.scene.camera, frame.scene.orbitTargets, terrainGround,
                        if (terrainGround == null) null else districtMeshes.firstOrNull { it.owner == "world" },
                    )
                    environment.adoptFrame(frame)
                    prepareDistrict(force = openingChanged)
                    if (changedDatabase || narrative == WorldDisplayNarrative.SETTLEMENT && spatial != frame.spatialKey) loading = true
                    val animateSingleArrival = narrative == WorldDisplayNarrative.SINGLE &&
                        priorSpatial != null && priorSpatial.startsWith("single:") && priorSpatial != frame.spatialKey
                    if (view == null || changedDatabase || recreateNeeded) {
                        viewKey = null
                        view?.close()
                        view = null
                        hasScene = false
                        backdrop?.presentedWorld = null
                        loading = true
                        if (openingConsumed) opening = false
                        pendingView = frame.scene
                        database = prepared.identity.database
                        recreateNeeded = false
                        viewKey = ++epoch
                    } else {
                        view!!.updateGenerated(frame.scene, spatial != frame.spatialKey, animateSingleArrival = animateSingleArrival)
                        view!!.worldColor(worldColor)
                    }
                    spatial = frame.spatialKey
                }
            },
            onFailure = { failure ->
                if (!closed && active && queued == key && target?.sceneIdentity == input.sceneIdentity) {
                    loading = false
                    singleSwitching = false
                    error = true
                    queued = null
                    android.util.Log.e("BlockcolcP3", "Native world preparation failed", failure)
                    if (districtScene != null) { interfaceReady = false; onInterfaceFailure() }
                }
            },
            onProgress = { fraction -> if (!closed && queued == key) loadProgress = maxOf(loadProgress, fraction) },
        )
    }

    fun pausePresentation() {
        if (!closed && active) request(target, false, quality, prepareHidden = false)
    }

    fun retry() {
        queued = null
        error = false
        request(target, visible, quality)
    }

    override fun close() {
        if (source != null) audio(null)
        if (closed) return
        closed = true
        houseSelection = null
        nextNeighbourhood = Neighbourhood.EMPTY
        harbour = -1L to Neighbourhood.EMPTY
        cancelDistrictPlacement()
        districtWorker.shutdownNow()
        terrainGround = null
        study.close()
        environment.close()
        session.close()
        viewKey = null
        pendingView = null
        view?.close()
        view = null
    }
}
