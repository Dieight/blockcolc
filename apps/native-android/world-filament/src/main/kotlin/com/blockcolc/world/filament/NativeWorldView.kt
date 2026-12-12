package com.blockcolc.world.filament

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import android.widget.FrameLayout
import com.blockcolc.world.CameraFrame
import com.blockcolc.world.NativeConstructionArrival
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeInteriorCompiler
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeOrbitFrame
import com.blockcolc.world.NativeOrbitTarget
import com.blockcolc.world.NativePacketSource
import com.blockcolc.world.NativePickGate
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.NativeSceneEnvironment
import com.blockcolc.world.NativeViewportWindow
import com.blockcolc.world.NativeWorldNavigation
import com.blockcolc.world.WorldDurationTouch
import com.blockcolc.world.WorldInkHandoff
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldOrbitTouch
import com.blockcolc.world.WorldInterfacePackets
import com.blockcolc.world.WorldInterfaceCompiler
import com.blockcolc.world.WorldInterfaceTarget
import com.blockcolc.world.WorldInterfaceRole
import com.blockcolc.world.WorldInterfaceSite
import com.blockcolc.world.ImmersiveCameraCue
import com.blockcolc.world.NativeWorldPickIndex
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.SourceCamera
import com.blockcolc.world.SourceLighting
import com.blockcolc.world.SourcePost
import com.blockcolc.world.SourceWorldColor
import com.blockcolc.world.WorldRuntimeClock
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import org.json.JSONObject
import java.io.File
import kotlin.math.*

class NativeWorldView(
    context: Context,
    private val fixture: String,
    private val projectionOnly: Boolean,
    private val cullingEnabled: Boolean,
    private val surfaceEffects: Boolean,
    private val shadowsEnabled: Boolean,
    private val colorProbe: Boolean,
    private val surfaceOptics: Boolean,
    private val nightReflections: Boolean,
    private val fogEnabled: Boolean,
    private val runtimeEnabled: Boolean,
    private val weatherOnly: Boolean,
    private val animalOnly: Boolean,
    private val animalProbe: String?,
    private val benchmarkRun: String?,
    private val skyProbe: Boolean,
    private val moonProbe: Boolean,
    private val initialConstruction: Int? = null,
    generatedInput: NativeGeneratedScene? = null,
    private val generatedFrame: ((Long, Long, Long) -> Unit)? = null,
    private val generatedSelection: ((Long, Long, Long, String) -> Unit)? = null,
    private val fixedGeneratedCamera: Boolean = false,
    private val optimizeRendering: Boolean = false,
    private val onCameraMoved: (() -> Unit)? = null,
    private val onWorldTap: (() -> Unit)? = null,
    private val status: (String) -> Unit,
) : FrameLayout(context), Choreographer.FrameCallback, com.blockcolc.world.WorldInterfaceControls {
    companion object {
        fun preview(context: Context, input: NativeGeneratedScene, reducedMotion: Boolean, onFrame: (Long, Long, Long) -> Unit, status: (String) -> Unit) = NativeWorldView(
            context = context, fixture = "native-blueprint-preview", projectionOnly = false, cullingEnabled = true, surfaceEffects = true, shadowsEnabled = true, colorProbe = false,
            surfaceOptics = true, nightReflections = true, fogEnabled = true, runtimeEnabled = !reducedMotion && runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 26) android.animation.ValueAnimator.areAnimatorsEnabled()
                else android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            }.getOrDefault(false), weatherOnly = false, animalOnly = false, animalProbe = null, benchmarkRun = null,
            skyProbe = false, moonProbe = false, generatedInput = input, generatedFrame = onFrame, status = status,
        )

        fun generated(
            context: Context,
            input: NativeGeneratedScene,
            onFrame: (Long, Long, Long) -> Unit,
            status: (String) -> Unit,
            onSelection: ((Long, Long, Long, String) -> Unit)? = null,
            fixedCamera: Boolean = false,
            optimizeRendering: Boolean = true,
            onCameraMoved: (() -> Unit)? = null,
            onWorldTap: (() -> Unit)? = null,
        ) = NativeWorldView(
            context = context, fixture = "native-generated", projectionOnly = false, cullingEnabled = true, surfaceEffects = true, shadowsEnabled = true, colorProbe = false,
            surfaceOptics = true, nightReflections = true, fogEnabled = true, runtimeEnabled = true, weatherOnly = false, animalOnly = false, animalProbe = null, benchmarkRun = null,
            skyProbe = false, moonProbe = false, generatedInput = input, generatedFrame = onFrame, generatedSelection = onSelection, fixedGeneratedCamera = fixedCamera,
            optimizeRendering = optimizeRendering, onCameraMoved = onCameraMoved, onWorldTap = onWorldTap, status = status,
        )
    }

    private enum class SceneMotion { FALLING, CONTACT, FINISHED_BUILDING, DEPARTING, ARRIVING }

    private class ScenePlayback(
        val input: NativeGeneratedScene,
        val arrival: NativeConstructionArrival?,
        val resetCamera: Boolean,
    ) {
        var stage = if (arrival != null) SceneMotion.FALLING else SceneMotion.DEPARTING
            private set
        var previousFrame: Long? = null
        var contactFrame: Long? = null
        private var visibleNanos = 0L

        fun enter(next: SceneMotion) {
            stage = next
            visibleNanos = 0L
        }

        fun frame(timestamp: Long): Long {
            previousFrame?.let { visibleNanos += (timestamp - it).coerceIn(0L, 100_000_000L) }
            previousFrame = timestamp
            return visibleNanos / 1_000_000L
        }
    }

    private val generatedMode = !BuildConfig.NATIVE_DIAGNOSTICS || generatedInput != null
    private var pendingGenerated = generatedInput
    private var generatedOwners = emptyMap<String, String>()
    private var scenePlayback: ScenePlayback? = null
    private var generatedSingleModel: com.blockcolc.world.NativeSingleModel? = null
    private var constructionFrames = 0L
    private var constructionContactFrames = 0L
    private var holdContactForCapture = false

    /** Instrumentation may sample both sides of the real handoff even when
     * a slow emulator's PixelCopy takes longer than the contact interval. */
    fun holdConstructionContactForCapture(hold: Boolean) {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        render.post { holdContactForCapture = hold; requestFrame() }
    }
    private var generatedGeneration = -1L
    private var generatedRevision = -1L
    private var pendingGeneratedFrame: Triple<Long, Long, Long>? = null
    private var generatedSubmittedFrames = 0L
    private var stormMotionAllowed = platformMotionAllowed()
    private var immersiveStill = false
    private var firstGpuFenceElapsedNs=0L
    private var generatedSubmittedNs = 0L
    private var generatedAdoptionStartedNs = 0L
    private var generatedAdoptionEndedNs = 0L
    @Volatile private var nativeWindowChanges = 0
    @Volatile private var nativeWindowDetaches = 0
    @Volatile private var nativeWindowResizes = 0
    @Volatile private var nativeWindowRetirements = 0
    @Volatile private var nativeWindowRetirementFailures = 0
    @Volatile private var longestWindowRetirementNs = 0L
    private val surfaceLease = RenderSurfaceLease()
    @Volatile private var generatedPresentation = -1L
    private var generatedEnvironmentVersion = -1L
    private var generatedEnvironmentUpdates = 0L
    private var generatedEnvironmentFailures = 0L
    private var generatedPost: SourcePost? = null
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("blockcolc-native-world").apply { start() }
    private val render = Handler(thread.looper)
    private val fences = FramePresentationFences(main, render)
    private val lightingRig = WorldLightingRig()
    private val touchController = WorldTouchGestureController(context)
    private val immersiveSurface = generatedInput?.sources?.any { it.owner == PacketOwners.INTERFACE } == true
    private val surface=SurfaceView(context).apply {
        if (immersiveSurface && android.os.Build.VERSION.SDK_INT >= 34) {
            setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT)
        }
    }
    private var surfaceCreations = 0
    private var firstSurfaceCreatedElapsedNs = 0L
    private var surfaceSizeChanges = 0
    private var surfaceDestructions = 0
    private var surfaceRemounts = 0
    private var layoutGeneration = 0
    private var remountedForLayout = false
    private val holderEvents = object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) {
            if (surfaceCreations++ == 0) firstSurfaceCreatedElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
        }
        override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) { surfaceSizeChanges++ }
        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) { surfaceDestructions++ }
    }
    private val helper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: com.google.android.filament.View? = null
    private var camera: Camera? = null
    private var swap: SwapChain? = null
    private var packets: PacketRenderer? = null
    private var colorPipeline: NativeColorPipeline? = null
    private var desiredGlassRegions: List<com.blockcolc.world.NativeGlassRegion> = emptyList()
    private var frameQueue: WorldFrameQueue? = null
    private var gestureChangedCamera = false
    private var cameraEntity = 0
    @Volatile private var active = false
    private var failed = false
    @Volatile private var closed = false
    private var submitted = false
    private var frameRequested = false
    private val clock = WorldRuntimeClock()
    private var lastDrawNs = 0L
    private var cameraDirty = true
    private var logicalHeight = 960.0
    @Volatile private var focused = false
    private var orbit: OrbitMeasurement? = null
    private var orbitStart = 0.0
    private var pendingOwnerReport: JSONObject? = null
    private var firstFrameResources: JSONObject? = null
    private var businessRevision = -1L
    private var businessProgress = 10000
    private var pendingBusinessReport: JSONObject? = null
    private var runtimeSampleId = 0
    private val target = DoubleArray(3)
    private var radius = 24.0
    private var fitted = 24.0
    private var pitch = .6
    private var azimuth = 0.0
    private var fov = 40.0
    private var sourceCamera: SourceCamera? = null
    private var navigation: NativeWorldNavigation? = null
    @Volatile private var hasWorldInterface=false
    private var interfacePackets:WorldInterfacePackets?=null
    private data class InkHit(val projection:com.blockcolc.world.WorldScreenProjection,val top:Int,
                              val packets:WorldInterfacePackets,val world:NativeWorldPickIndex,val targets:List<WorldInterfaceTarget>) {
        fun visibleBuildingAt(x: Float, y: Float): String? {
            val ray = projection.ray(x.toDouble(),y.toDouble()-top)
            val hit = world.pick(ray) ?: return null
            val word = packets.layout.pick(ray,com.blockcolc.world.WorldInkPlane(projection.frame))
            if (word != null && word.second <= hit.distance) return null
            if (packets.occlusion.blocked(ray,hit.distance) || world.occluded(ray,hit.distance)) return null
            return hit.id
        }
        fun target(x:Float,y:Float,predicate:(String)->Boolean):WorldInterfaceTarget?{
            if(targets.none{predicate(it.id) && x in it.left..it.right && y in it.top..it.bottom})return null
            val ray=projection.ray(x.toDouble(),y.toDouble()-top)
            val hit=packets.layout.pick(ray,com.blockcolc.world.WorldInkPlane(projection.frame))?:return null
            if(!predicate(hit.first.id) || packets.occlusion.blocked(ray,hit.second) || world.occluded(ray,hit.second) ||
                (world.pick(ray)?.distance?:Double.POSITIVE_INFINITY)<hit.second-.02)return null
            return targets.find{it.id==hit.first.id}
        }
    }
    private data class ScaleDrag(
        val touch: WorldDurationTouch, val bounds: WorldInterfaceTarget,
        val shot: WorldInterfaceShot, val owner: String?
    )
    private data class DayDrag(val hit:InkHit,val first:String,var last:String=first)
    @Volatile private var visibleInk:InkHit?=null
    private var heldScale:ScaleDrag?=null
    private data class GalleryDrag(val track:WorldInterfaceTarget?,val building:String?,val x:Float,val y:Float,
                                   val touch:com.blockcolc.world.WorldGalleryTouch)
    private var heldGallery:GalleryDrag?=null
    private var heldDay:DayDrag?=null
    private var orbitTouch: WorldOrbitTouch? = null
    private var installedInterface=listOf<Long>()
    @Volatile private var projectedInterface:List<WorldInterfaceTarget> = emptyList()
    @Volatile private var settledShot:com.blockcolc.world.WorldInterfaceShot?=null
    @Volatile var outdoorUserBearing:Double?=null
        private set
    /** A read-only query bound to one presented frame; no View access while sampling. */
    fun visibleBuildingProbe(): ((Float, Float) -> String?)? = visibleInk?.let { it::visibleBuildingAt }
    override fun interfaceTargets():List<WorldInterfaceTarget> = projectedInterface
    override fun settledInterfaceShot()=settledShot
    var onInterfaceAction:(String)->Unit = {}
    var onInterfacePresented:()->Unit = {}
    private var interfaceAnnounced=false
    private var revealingDestination=false
    private var inkDeparture:com.blockcolc.world.WorldInkHandoff?=null
    private var pendingInkAdoption=false
    private var keepTimeVisible=false
    private var inkAdoptedAt=0L
    private var awaitingInterfacePlacement=false
    private var travellingToAddress=false
    private var fullInterfaceCost:com.blockcolc.world.WorldInterfaceCost?=null
    private var interfaceUploadNs=0L
    @Volatile private var contourBuildNs=0L
    fun aimInterface(address:com.blockcolc.world.WorldInterfaceFraming){render.post{
        if(closed || failed || !awaitingInterfacePlacement)return@post
        travellingToAddress=true
        navigation?.interfaceFraming(address)
        cameraDirty=true;requestFrame()
    }}
    private var directedShot:com.blockcolc.world.WorldInterfaceShot?=null
    private val contourLight=com.blockcolc.world.WorldContourLight()
    private var changeDaylight=false
    private data class SkyFlight(val presentation:Long,val from:NativeSceneEnvironment,var to:NativeSceneEnvironment,
                                 var firstNs:Long=0L,var step:Int=0)
    private var skyFlight:SkyFlight?=null
    private var lightingFraction=1.0
    private fun directShot(shot:com.blockcolc.world.WorldInterfaceShot?){
        if(shot==directedShot)return
        changeDaylight=shot!=null && directedShot!=null &&
            ((shot==com.blockcolc.world.WorldInterfaceShot.OVERVIEW)!=(directedShot==com.blockcolc.world.WorldInterfaceShot.OVERVIEW))
        directedShot=shot;contourLight.change(shot,System.nanoTime())
        if(shot==null){skyFlight=null;lightingFraction=1.0}
    }
    private fun advanceDaylight(time:Long){
        val flight=skyFlight?:return
        val renderer=packets?:return
        if(flight.presentation!=generatedPresentation){skyFlight=null;lightingFraction=1.0;return}
        if(flight.firstNs==0L)flight.firstNs=time
        val fraction=if(immersiveStill)1.0 else ((time-flight.firstNs)/1_440_000_000.0).coerceIn(0.0,1.0)
        val step=(fraction*12).toInt()
        if(step<=flight.step)return
        flight.step=step;lightingFraction=fraction
        adoptGeneratedEnvironment(renderer,com.blockcolc.world.WorldDaylightFlight.mix(flight.from,flight.to,fraction))
        if(fraction>=1.0)skyFlight=null
    }
    fun beginInterfaceTravel(next: WorldInterfaceScene) { render.post {
        if (closed || failed) return@post
        val shot = next.shot
        val now = System.nanoTime()
        keepTimeVisible = WorldInkHandoff.sharesDuration(interfacePackets?.layout?.scene, next)
        inkDeparture = packets?.let { WorldInkHandoff(now, it.inkVisibility, keepTimeVisible, immersiveStill) }
        pendingInkAdoption=false
        directShot(shot)
        awaitingInterfacePlacement=true;travellingToAddress=false
        settledShot=null
        projectedInterface=emptyList();visibleInk=null;interfaceAnnounced=false
        if (!keepTimeVisible && shot != WorldInterfaceShot.ARMED && shot != WorldInterfaceShot.FOCUS) clearContour()
        invalidatePicks();cameraDirty=true;requestFrame()
    }}
    private var interfaceProjectionDirty=false
    private var lastInterfaceProjection=0L
    private var previousInterfaceFrame:NativeOrbitFrame?=null
    private var previousInterfaceViewport:Triple<Int,Int,Int>?=null
    private fun installInterface(force:Boolean=false) {
        val active=packets ?: return
        if(active.ownerToken(PacketOwners.INTERFACE)==null)return
        val value=interfacePackets
        val sources=listOf(value?.structures?:WorldInterfaceCompiler.emptyStructure,value?.readout?:WorldInterfaceCompiler.emptyReadout)
        val next=sources.map{it.uploadIdentity}
        val changed=sources.filterIndexed{index,source->force || installedInterface.getOrNull(index)!=source.uploadIdentity}
        if(changed.isNotEmpty()){
            val started=System.nanoTime()
            check(active.replaceGeneratedMany(changed,changed.associate{it.owner to checkNotNull(active.ownerToken(it.owner))}).accepted)
            interfaceUploadNs=System.nanoTime()-started
        }
        installedInterface=next
        navigation?.interfaceFraming(value?.layout?.framing)
        if(revealingDestination && inkAdoptedAt==0L){
            inkAdoptedAt=System.nanoTime()
            active.revealWorldInk(com.blockcolc.world.WorldInkHandoff.arrival(navigation?.transitionFraction?:1.0,
                0L,keepTimeVisible,immersiveStill))
        }
        interfaceProjectionDirty=true;cameraDirty=true;requestFrame()
    }
    override fun reframeInterface(){render.post{
        if(closed||failed||interfacePackets==null)return@post
        navigation?.resetView();outdoorUserBearing=navigation?.outdoorUserBearing;cameraDirty=true;requestFrame()
    }}
    fun worldInterface(value:WorldInterfacePackets?){hasWorldInterface=value!=null;render.post{
        if(closed||failed)return@post
        directShot(value?.layout?.scene?.shot)
        val wasWaiting=awaitingInterfacePlacement
        val prior=interfacePackets?.layout?.framing
        val next=value?.layout?.framing
        val switched=prior?.site!=next?.site || prior?.shot!=next?.shot || prior?.anchor!=next?.anchor
        if(switched || wasWaiting){revealingDestination=value!=null;inkAdoptedAt=0L}
        awaitingInterfacePlacement=false;travellingToAddress=false
        if(value!=null && (!value.cost.reused || value.cost.revisited))fullInterfaceCost=value.cost
        if(switched || value==null){visibleInk=null;projectedInterface=emptyList();interfaceAnnounced=false}
        interfacePackets=value
        if(value==null){clearContour();outdoorUserBearing=null;inkDeparture=null;pendingInkAdoption=false;keepTimeVisible=false}
        invalidatePicks()
        if(value!=null && inkDeparture!=null){
            pendingInkAdoption=true
            navigation?.interfaceFraming(value.layout.framing)
            cameraDirty=true;requestFrame()
            return@post
        }
        try{installInterface()}catch(e:Exception){android.util.Log.e("BlockcolcWorld","District adoption failed",e);report("NATIVE_UPDATE_ERROR")}
    }}
    private val contourWorker=java.util.concurrent.ScheduledThreadPoolExecutor(1){job->Thread(job,"blockcolc-facade-contour")}.apply{removeOnCancelPolicy=true}
    private data class ContourKey(val index:NativeWorldPickIndex,val id:String,val camera:NativeOrbitFrame,val w:Int,val h:Int)
    private var contourKey:ContourKey?=null
    private var contourTask:java.util.concurrent.Future<*>?=null
    private var contourDrawn=false
    private fun setContour(source:com.blockcolc.world.NativePacketSource){
        if(source.world==null&&!contourDrawn)return
        val renderer=packets?:return
        val token=renderer.ownerToken(PacketOwners.INTERFACE_CONTOUR)?:return
        if(renderer.replaceGenerated(source,token).accepted){contourDrawn=source.world!=null;requestFrame()}
    }
    private fun clearContour(){
        contourKey=null;contourTask?.cancel(true);contourTask=null
        if(contourDrawn)setContour(WorldInterfaceCompiler.emptyContour)
    }
    private fun updateContour(orbit:NativeWorldNavigation,w:Int,h:Int){
        val layout=interfacePackets?.layout
        val id=layout?.framing?.anchor?.subject?.id
        if(directedShot==com.blockcolc.world.WorldInterfaceShot.FOCUS)return
        if(id==null || currentInterior!=null || layout.scene.shot !in setOf(com.blockcolc.world.WorldInterfaceShot.QUICK,
                com.blockcolc.world.WorldInterfaceShot.ARMED)){clearContour();return}
        if(orbit.transitionActive)return
        val key=ContourKey(pickIndex,id,orbit.frame,w,h)
        if(key==contourKey)return
        clearContour();contourKey=key
        val capture=orbit.projection(w,h)
        val source=interfacePackets?.contourSource
        contourTask=contourWorker.schedule({
            try{
                val start=System.nanoTime()
                val outline=com.blockcolc.world.WorldBuildingContour.trace(key.index,key.id,capture,source)
                contourBuildNs=System.nanoTime()-start
                render.post{if(!closed&&active&&!failed&&contourKey==key)setContour(outline)}
            }catch(interrupted:java.util.concurrent.CancellationException){
                // A new view or camera pose superseded the captured geometry.
            }catch(e:Exception){android.util.Log.w("BlockcolcWorld","Facade contour unavailable",e)}
        },110,java.util.concurrent.TimeUnit.MILLISECONDS)
    }
    private fun publishInterface(){
        val layout=interfacePackets?.layout?:return
        val orbit=navigation?:return
        if(awaitingInterfacePlacement || pendingInkAdoption || revealingDestination && orbit.transitionFraction<(if(keepTimeVisible).72 else .88))return
        val window=NativeViewportWindow.clamped(viewportHeight,presentationTop,if(presentationHeight>0)presentationHeight else viewportHeight)
        val size=Triple(viewportWidth,window.height,presentationTop)
        if(!interfaceProjectionDirty && previousInterfaceFrame==orbit.frame && previousInterfaceViewport==size && (contourKey!=null || !contourDrawn))return
        updateContour(orbit,viewportWidth,window.height)
        val now=System.nanoTime()
        if(!interfaceProjectionDirty&&orbit.transitionActive&&now-lastInterfaceProjection<90_000_000L)return
        lastInterfaceProjection=now
        previousInterfaceFrame=orbit.frame;previousInterfaceViewport=size;interfaceProjectionDirty=false
        projectedInterface=layout.targets(orbit,viewportWidth,window.height,presentationTop,pickIndex,checkNotNull(interfacePackets).occlusion)
        visibleInk=InkHit(orbit.projection(viewportWidth,window.height),presentationTop,checkNotNull(interfacePackets),pickIndex,projectedInterface)
        if(!interfaceAnnounced&&(layout.objects.none{it.obj.action!=null}||projectedInterface.any{it.action.isNotEmpty()})){
            interfaceAnnounced=true;main.post{if(!closed)onInterfacePresented()}
        }
    }
    private var pickIndex = NativeWorldPickIndex.EMPTY
    private var orbitTargets = emptyList<NativeOrbitTarget>()
    private var lastPickMs = 0.0
    private var pickCount = 0L
    private var lastPickId: String? = null
    private var lastPickThread: String? = null
    private val pickGate = NativePickGate()
    private val pickWorker = java.util.concurrent.ScheduledThreadPoolExecutor(1) { task -> Thread(task, "blockcolc-native-pick") }.apply { removeOnCancelPolicy = true }
    private var pickFuture: java.util.concurrent.Future<*>? = null
    private var previousNavigation: NativeOrbitFrame? = null
    private var currentInterior: NativeInteriorScene? = null
    private var departingInterior: NativeInteriorScene? = null
    private var viewportWidth = 720
    private var viewportHeight = 960
    private var physicalViewportReady = false
    private var frame = CameraFrame(.1, 10000.0, 360.0)
    private var presentationHeight = 0
    private var presentationTop = 0
    private var openingPlaying = false
    private var openingFinished: (() -> Unit)? = null
    private var orthographicEyeOffset = 0.0
    private var visibleBottom: Int? = null

    private fun platformMotionAllowed() = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 26) android.animation.ValueAnimator.areAnimatorsEnabled()
        else android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(false)

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        focused = hasWindowFocus
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        visibleRegion(visibleBottom)
        if (h > 0) render.post { logicalHeight = h.toDouble() / resources.displayMetrics.density; cameraDirty = true; requestFrame() }
        layoutGeneration++
        remountedForLayout = false
        if (immersiveSurface && isAttachedToWindow && isShown && windowVisibility == VISIBLE && w > 0 && h > 0 &&
            !surface.holder.surface.isValid) rootView.postInvalidateOnAnimation()
    }

    private fun requestFrame() {
        if (active && !closed && !failed && !frameRequested && surfaceLease.frameTicket() != null) {
            frameRequested = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun sceneDistance(): Double {
        val room = currentInterior ?: return radius
        val bounds = sourceCamera?.visibility ?: return radius
        return max(
            radius,
            sqrt((0..2).sumOf { i ->
                val center = (bounds[0][i] + bounds[1][i]) / 2
                val value = when (i) {
                    0 -> room.pose.eye.x
                    1 -> room.pose.eye.y
                    else -> room.pose.eye.z
                }
                (value - center).pow(2)
            }),
        )
    }

    fun prepareOpening(id: String?, stationary: Boolean = false) {
        render.post {
            if (!closed && !failed) {
                navigation?.prepareOpening(id, stationary || !platformMotionAllowed())
                project()
                cameraDirty = true
            }
        }
    }

    fun playOpening(id: String?, onFinished: () -> Unit) {
        val posted = render.post {
            if (!closed && !failed) {
                // Core actions remain available while the world loads; use the current mode/owner.
                navigation?.prepareOpening(id, !platformMotionAllowed())
                openingFinished = onFinished
                openingPlaying = true
                cameraDirty = true
                requestFrame()
            } else {
                main.post(onFinished)
            }
        }
        if (!posted) main.post(onFinished)
    }

    private fun project(width: Int = viewportWidth, height: Int = viewportHeight) {
        val window = NativeViewportWindow.clamped(height, presentationTop, if (presentationHeight > 0) presentationHeight else height)
        val visibleHeight = window.height
        navigation?.let {
            if (physicalViewportReady) it.resize(width.toDouble() / visibleHeight)
            val current = it.frame
            if (current != previousNavigation) {
                invalidatePicks()
                previousNavigation = current
            }
            target[0] = current.target.x; target[1] = current.target.y; target[2] = current.target.z
            radius = current.distance; fitted = current.fitted; pitch = current.pitch; azimuth = PI / 2 - current.azimuth; fov = current.fov
        }
        val eye = doubleArrayOf(target[0] + radius * cos(pitch) * sin(azimuth), target[1] + radius * sin(pitch), target[2] + radius * cos(pitch) * cos(azimuth))
        frame = sourceCamera?.frame(eye, radius) ?: frame
        if (navigation?.indoors == true) frame = CameraFrame(.025, frame.far, frame.skyRadius)
        val aspect = width.toDouble() / visibleHeight
        orthographicEyeOffset = navigation?.orthographicEyeOffset ?: 0.0
        if (navigation?.orthographic == true) {
            val halfHeight = radius * tan(fov * PI / 360)
            val halfWidth = halfHeight * aspect
            camera?.setProjection(Camera.Projection.ORTHO, -halfWidth, halfWidth, -halfHeight, halfHeight, .1, frame.far + orthographicEyeOffset)
        } else {
            camera?.setProjection(fov, aspect, frame.near, frame.far, Camera.Fov.VERTICAL)
        }
        camera?.setScaling(1.0, window.scaleY)
        camera?.setShift(0.0, window.shiftY)
        packets?.projectFog(navigation?.atmosphericDistance ?: radius, orthographicEyeOffset)
    }

    private fun report(value: String) {
        main.post { status(value) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        layoutGeneration++
        remountedForLayout = false
        if (immersiveSurface && isShown && windowVisibility == VISIBLE) rootView.postInvalidateOnAnimation()
    }
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        if (!immersiveSurface || closed || remountedForLayout || !isShown || width <= 0 || height <= 0 ||
            !surface.isAttachedToWindow || surface.holder.surface.isValid) return
        val generation = layoutGeneration
        remountedForLayout = true
        // Android has already traversed this visible, measured hierarchy. If
        // reparenting lost its Surface callbacks, reattach the holder once
        // after drawing. Filament keeps the existing scene and native lease.
        post {
            if (generation == layoutGeneration && !closed && isShown && surface.isAttachedToWindow &&
                !surface.holder.surface.isValid) {
                surfaceRemounts++
                removeView(surface)
                addView(surface, LayoutParams(-1, -1))
                requestLayout()
                rootView.postInvalidateOnAnimation()
            }
        }
    }
    init {
        try {
            require(!fixedGeneratedCamera || BuildConfig.NATIVE_DIAGNOSTICS) { "A fixed oracle camera is instrumentation-only" }
            Filament.init()
        } catch (error: Throwable) {
            pickWorker.shutdownNow()
            thread.quit()
            throw error
        }
        surface.holder.addCallback(holderEvents)
        if (fixture == "native-blueprint-preview") surface.setZOrderMediaOverlay(true)
        addView(surface, LayoutParams(-1, -1))
        render.post {
            if (closed) return@post
            try {
                initialize()
            } catch (error: Throwable) {
                failed = true
                android.util.Log.e("BlockcolcWorld", "World initialization failed", error)
                report("ERROR: " + error.javaClass.simpleName + ": " + error.message)
            }
        }
        if (BuildConfig.NATIVE_DIAGNOSTICS && !generatedMode) helper.setDesiredSize(720, 960)
        helper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(window: Surface) {
                nativeWindowChanges++
                val ticket = surfaceLease.begin()
                render.post {
                    val e = engine ?: return@post
                    if (closed || failed || !window.isValid) return@post
                    try {
                        if (surfaceLease.acquire(ticket) {
                                fences.cancelAllOnSurfaceDetach(e)
                                swap?.let { e.destroySwapChain(it) }; swap = null
                                swap = e.createSwapChain(window)
                                if (generatedMode && generatedPresentation > 0) pendingGeneratedFrame = Triple(generatedGeneration, generatedRevision, generatedPresentation)
                            }
                        ) requestFrame()
                    } catch (error: Throwable) {
                        failed = true
                        android.util.Log.e("BlockcolcP3", "Surface acquisition failed", error)
                        report("NATIVE_UPDATE_ERROR")
                    }
                }
            }

            override fun onDetachedFromSurface() = retireNativeWindow()

            override fun onResized(width: Int, height: Int) {
                nativeWindowResizes++
                val ticket = surfaceLease.currentTicket() ?: return
                render.post {
                    if (closed || failed || !surfaceLease.isCurrent(ticket)) return@post
                    if (width <= 0 || height <= 0) return@post
                    val safeWidth = width.coerceIn(1, 4096)
                    val safeHeight = height.coerceIn(1, 4096)
                    try {
                        if (safeWidth != viewportWidth || safeHeight != viewportHeight) fences.cancelProjection(engine, clear = false)
                        val pipeline = colorPipeline
                        if (pipeline == null) view?.viewport = Viewport(0, 0, safeWidth, safeHeight) else pipeline.resize(safeWidth, safeHeight)
                        invalidatePicks()
                        physicalViewportReady = true
                        viewportWidth = safeWidth
                        viewportHeight = safeHeight
                        syncRasterSize()
                        project(safeWidth, safeHeight)
                        cameraDirty = true
                        requestFrame()
                    } catch (error: Throwable) {
                        failed = true
                        android.util.Log.e("BlockcolcP3", "Surface resize failed", error)
                        report("NATIVE_UPDATE_ERROR")
                    }
                }
            }
        }
        helper.attachTo(surface)
    }

    /** Android may destroy the Surface immediately after this callback returns.
     * Invalidate queued work first, then synchronously drain ONLY its swap
     * chain on the owning thread. */
    private fun retireNativeWindow() {
        check(Looper.myLooper() == main.looper) { "Surface callbacks must run on the UI thread" }
        val started = System.nanoTime()
        nativeWindowDetaches++
        if (surfaceLease.detach()) {
            val done = java.util.concurrent.CountDownLatch(1)
            val failure = java.util.concurrent.atomic.AtomicReference<Throwable>()
            val retire = Runnable {
                try {
                    surfaceLease.retire {
                        frameRequested = false
                        Choreographer.getInstance().removeFrameCallback(this)
                        fences.cancelAllOnSurfaceDetach(engine)
                        gestureChangedCamera = false
                        engine?.let { e -> swap?.let { e.destroySwapChain(it) }; swap = null; e.flushAndWait() }
                        frameQueue?.clear()
                    }
                } catch (error: Throwable) {
                    failed = true
                    failure.set(error)
                } finally {
                    done.countDown()
                }
            }
            if (Looper.myLooper() == render.looper) {
                retire.run()
            } else {
                check(render.postAtFrontOfQueue(retire)) { "Surface render thread has stopped before retirement" }
                var interrupted = false
                while (true) {
                    try { done.await(); break } catch (_: InterruptedException) { interrupted = true }
                }
                if (interrupted) Thread.currentThread().interrupt()
            }
            failure.get()?.let { error ->
                nativeWindowRetirementFailures++
                android.util.Log.e("BlockcolcP3", "Surface retirement failed", error)
                report("NATIVE_UPDATE_ERROR")
                return
            }
        }
        nativeWindowRetirements++
        longestWindowRetirementNs = max(longestWindowRetirementNs, System.nanoTime() - started)
    }

    private fun initialize() {
        val e = Engine.create(Engine.Backend.OPENGL); engine = e
        val r = e.createRenderer(); renderer = r
        val s = e.createScene(); scene = s
        val v = e.createView(); view = v
        cameraEntity = EntityManager.get().create()
        val c = e.createCamera(cameraEntity); camera = c
        c.setExposure(1f); v.camera = c; v.scene = s; v.setSampleCount(1)
        v.antiAliasing = com.google.android.filament.View.AntiAliasing.NONE
        v.dithering = com.google.android.filament.View.Dithering.NONE
        val generated = pendingGenerated
        val p = PacketRenderer(e, s, context.assets, cullingEnabled, surfaceEffects, surfaceOptics, nightReflections, fogEnabled, initialCloudSeconds = clock.cloudSeconds, initialWeatherElapsedMs = clock.weatherElapsedMs.toFloat())
        packets = p
        if (generated != null && cacheDirectionalShadows(generated)) {
            lightingRig.directionalShadows = DirectionalShadowCache.create(e)
            p.directionalShadows = lightingRig.directionalShadows
            if (lightingRig.directionalShadows != null) frameQueue = WorldFrameQueue(e)
            lightingRig.shadowCamera = generated.camera
        }
        if (!BuildConfig.NATIVE_DIAGNOSTICS) p.loadGenerated(checkNotNull(generated))
        else if (generated != null) p.loadGenerated(generated) else p.load(fixture, projectionOnly)
        if (BuildConfig.NATIVE_DIAGNOSTICS) initialConstruction?.let { progress ->
            require(progress in 0..10000)
            if (progress != 10000) {
                check(p.replaceConstruction(fixture, progress, p.ownerToken("building:complex-0")!!).accepted)
                businessProgress = progress
            }
        }
        val metadata = p.metadata
        val input = metadata.getJSONObject("camera")
        val point = input.getJSONArray("target")
        val eye = input.getJSONArray("position")
        for (i in 0..2) target[i] = point.getDouble(i)
        val dx = eye.getDouble(0) - target[0]; val dy = eye.getDouble(1) - target[1]; val dz = eye.getDouble(2) - target[2]
        radius = sqrt(dx * dx + dy * dy + dz * dz); fitted = input.getDouble("fittedDistance"); pitch = asin(dy / radius); azimuth = atan2(dx, dz); fov = input.getDouble("fov")
        sourceCamera = SourceCamera.read(metadata.getJSONObject("cameraVolume")); project()
        if (generated != null) {
            if (!fixedGeneratedCamera) navigation = NativeWorldNavigation(generated.camera, generated.orbitTargets, generated.camera.aspect)
            pickIndex = generated.picking; orbitTargets = generated.orbitTargets; project()
        }
        if (BuildConfig.NATIVE_DIAGNOSTICS && skyProbe) { pitch = .08; radius = fitted * .9; azimuth = PI / 4; project() }
        if (BuildConfig.NATIVE_DIAGNOSTICS && moonProbe) {
            val moon = p.moonCenter(); for (i in 0..2) target[i] = moon[i]
            val mx = eye.getDouble(0) - target[0]; val my = eye.getDouble(1) - target[1]; val mz = eye.getDouble(2) - target[2]
            radius = sqrt(mx * mx + my * my + mz * mz); pitch = asin(my / radius); azimuth = atan2(mx, mz); fov = 10.0; project()
        }
        if (BuildConfig.NATIVE_DIAGNOSTICS) animalProbe?.let { kind ->
            val pt = p.animalCenter(kind); for (i in 0..2) target[i] = pt[i]; radius = 8.0; pitch = PI / 3; azimuth = PI / 4; fov = 34.0; project()
        }
        if (BuildConfig.NATIVE_DIAGNOSTICS) benchmarkRun?.let { run ->
            require(!colorProbe && !weatherOnly && !animalOnly && animalProbe == null && !skyProbe && !moonProbe) { "Matched orbit cannot use diagnostic-only views" }
            pitch = PI / 6; radius = fitted * .55; project(); orbitStart = azimuth
            orbit = OrbitMeasurement(File(context.filesDir, "p1-orbit-$run.json"), run, fixture, input, runtimeEnabled, metadata.optString("environmentProfile", "legacy-unspecified"), p::diagnostics)
        }
        val lighting = generated?.lighting ?: SourceLighting.read(metadata.getJSONObject("environment"))
        lightingRig.sourceLighting = lighting
        val post = generated?.post ?: SourcePost.read(metadata.getJSONObject("environment").getJSONObject("pipeline"))
        lightingRig.install(e, s, lighting, p.hasSkyBackdrop, shadowsEnabled, sceneDistance(), post.direct)
        colorPipeline = NativeColorPipeline(e, context.assets, v, c, lighting.exposure, colorProbe, post, resources.displayMetrics.density).also { it.glassRegions(desiredGlassRegions) }
        syncRasterSize()
        if (generated != null) {
            generatedPost = post
            generatedOwners = generated.sources.associate { it.owner to it.ownerIdentity }
            generatedSingleModel = generated.singleModel
            generatedGeneration = generated.generation
            generatedRevision = generated.revision
            generatedPresentation = generated.presentationIdentity
            pendingGeneratedFrame = Triple(generated.generation, generated.revision, generated.presentationIdentity)
            pendingGenerated = null
            if (interfacePackets != null) installInterface(true)
            report("NATIVE_PREPARED")
        } else {
            report("P1 prepared · ${p.loadedPackets} real instance packets · custom shader parity pending")
        }
    }

    private fun cacheDirectionalShadows(input: NativeGeneratedScene): Boolean =
        optimizeRendering && shadowsEnabled && input.post.bloom && !input.camera.preview && !input.camera.paper

    fun updateGenerated(input: NativeGeneratedScene, resetCamera: Boolean = false, animateSingleArrival: Boolean = false) {
        render.post {
            if (closed || failed || !generatedMode || input.generation < generatedGeneration || input.generation == generatedGeneration && input.revision < generatedRevision) return@post
            if (packets == null) {
                val newer = pendingGenerated
                if (newer == null || input.generation > newer.generation ||
                    input.generation == newer.generation && input.revision >= newer.revision) pendingGenerated = input
                return@post
            }
            scenePlayback?.let { interrupted ->
                if (input.presentationIdentity == interrupted.input.presentationIdentity) return@post
                clearScenePlayback()
                if (interrupted.input.generation == input.generation &&
                    interrupted.input.revision < input.revision && interrupted.input.presentationIdentity != generatedPresentation
                ) adoptGenerated(interrupted.input, interrupted.resetCamera, false, present = false)
            }
            val sameWorld = input.generation == generatedGeneration && input.camera.paper == (navigation?.orthographic == true)
            if (sameWorld && active && currentInterior == null && !colorProbe && !immersiveStill && platformMotionAllowed()) {
                val arrival = input.constructionArrival?.takeIf { it.previousRevision == generatedRevision }
                if (arrival != null) {
                    // Install the full canonical owner once. Before any frame
                    // can render, lift all of its newly built members. Contact
                    // only resets the offsets; it never swaps building meshes.
                    val target = input.completedSingleBuilding ?: input
                    if (!adoptGenerated(target, resetCamera && target === input, false, present = false)) return@post
                    val started = runCatching { checkNotNull(packets).prepareConstruction(arrival) }
                    if (started.isSuccess) {
                        scenePlayback = ScenePlayback(input, arrival, resetCamera)
                        requestFrame()
                        return@post
                    }
                    packets?.clearConstruction()
                    android.util.Log.w("BlockcolcP3", "Construction motion unavailable", started.exceptionOrNull())
                    if (target === input) {
                        markGeneratedFrame(input)
                        requestFrame()
                        return@post
                    }
                }
                if (generatedSingleModel?.switchesBlueprintTo(input.singleModel) == true) {
                    scenePlayback = ScenePlayback(input, null, resetCamera)
                    invalidatePicks()
                    requestFrame()
                    return@post
                }
            }
            adoptGenerated(input, resetCamera, animateSingleArrival)
        }
    }

    private fun clearScenePlayback() {
        packets?.clearConstruction()
        generatedSingleModel?.let { packets?.scaleSingleModel(it.owner, 1f) }
        scenePlayback = null
    }

    private fun advanceScenePlayback(timestamp: Long) {
        val playback = scenePlayback ?: return
        val input = playback.input
        val elapsed = playback.frame(timestamp)
        if (!stormMotionAllowed || currentInterior != null) {
            clearScenePlayback()
            if (input.presentationIdentity == generatedPresentation) markGeneratedFrame(input)
            else adoptGenerated(input, playback.resetCamera, false)
            return
        }
        when (playback.stage) {
            SceneMotion.FALLING -> {
                val arrival = checkNotNull(playback.arrival)
                packets?.positionConstruction(arrival, elapsed)
                if (elapsed >= arrival.durationMs) playback.enter(SceneMotion.CONTACT)
            }
            SceneMotion.CONTACT -> {
                val shown = playback.contactFrame ?: return
                if (timestamp - shown < 120_000_000L || BuildConfig.NATIVE_DIAGNOSTICS && holdContactForCapture) return
                // A frame of the actual owner at exact contact was submitted.
                packets?.clearConstruction()
                if (input.completedSingleBuilding != null) {
                    playback.enter(SceneMotion.FINISHED_BUILDING)
                } else {
                    scenePlayback = null
                    markGeneratedFrame(input)
                }
            }
            SceneMotion.FINISHED_BUILDING -> if (elapsed >= 470L) playback.enter(SceneMotion.DEPARTING)
            SceneMotion.DEPARTING -> {
                val progress = (elapsed / 210f).coerceAtMost(1f)
                val current = generatedSingleModel
                current?.let { packets?.scaleSingleModel(it.owner, (1f - progress * progress).coerceAtLeast(.015f)) }
                if (progress >= 1f) {
                    if (adoptGenerated(input, playback.resetCamera, false, present = false)) {
                        input.singleModel?.let { packets?.scaleSingleModel(it.owner, .015f) }
                        playback.enter(SceneMotion.ARRIVING)
                    } else clearScenePlayback()
                }
            }
            SceneMotion.ARRIVING -> {
                val remaining = (1f - elapsed / 280f).coerceAtLeast(0f)
                val scale = (1f - remaining * remaining * remaining).coerceAtLeast(.015f)
                input.singleModel?.let { packets?.scaleSingleModel(it.owner, scale) }
                if (remaining == 0f) {
                    scenePlayback = null
                    markGeneratedFrame(input)
                }
            }
        }
    }

    private fun markGeneratedFrame(input: NativeGeneratedScene) {
        pendingGeneratedFrame = Triple(input.generation, input.revision, input.presentationIdentity)
    }

    private fun adoptGenerated(input: NativeGeneratedScene, resetCamera: Boolean, animateSingleArrival: Boolean, present: Boolean = true): Boolean {
        val old = packets ?: return false
        val changed = input.sources.filter { generatedOwners[it.owner] != it.ownerIdentity }
        if (BuildConfig.NATIVE_DIAGNOSTICS) generatedAdoptionStartedNs = System.nanoTime()
        var preparedPost: PreparedColorConfiguration? = null
        var stagedShadows: DirectionalShadowCache? = null
        var committedScene = false
        try {
            val pipeline = checkNotNull(colorPipeline)
            if (input.post != pipeline.configuration) {
                preparedPost = pipeline.prepareConfiguration(input.post)
                preparedPost.commit()
            }
            val local = input.generation == generatedGeneration && input.sources.map { it.owner }.toSet() == generatedOwners.keys && changed.none { it.owner == "world" }
            if (local) {
                val previous = adoptGeneratedEnvironment(old, input.environment, input.camera)
                try {
                    if (changed.isNotEmpty()) check(old.replaceGeneratedMany(changed, changed.associate { it.owner to checkNotNull(old.ownerToken(it.owner)) }, animals = input.animals).accepted)
                } catch (error: Throwable) {
                    try { adoptGeneratedEnvironment(old, previous.uniforms, previous.camera) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                    throw error
                }
            } else {
                val e = checkNotNull(engine); val s = checkNotNull(scene)
                val next = PacketRenderer(e, s, context.assets, cullingEnabled, surfaceEffects, surfaceOptics, nightReflections, fogEnabled, initialCloudSeconds = clock.cloudSeconds, initialWeatherElapsedMs = clock.weatherElapsedMs.toFloat())
                val previousShadows = lightingRig.directionalShadows
                val wantsCache = cacheDirectionalShadows(input)
                if (wantsCache && previousShadows == null) stagedShadows = DirectionalShadowCache.create(e)
                val nextShadows = if (wantsCache) previousShadows ?: stagedShadows else null
                next.directionalShadows = nextShadows
                try {
                    next.loadGenerated(input)
                    lightingRig.install(e, s, input.lighting, next.hasSkyBackdrop, shadowsEnabled, sceneDistance(), input.post.direct)
                } catch (error: Throwable) {
                    try { next.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                    throw error
                }
                packets = next
                committedScene = true
                lightingRig.directionalShadows = nextShadows
                stagedShadows = null
                try { old.close() } catch (error: Throwable) { android.util.Log.w("BlockcolcP3", "Retired generated resources need cleanup", error) }
                if (previousShadows !== nextShadows) {
                    try { previousShadows?.close() } catch (error: Throwable) { android.util.Log.w("BlockcolcP3", "Retired shadow cache needs cleanup", error) }
                    if (nextShadows != null && frameQueue == null) frameQueue = WorldFrameQueue(e)
                }
                colorPipeline?.exposure(input.lighting.exposure)
            }
            navigation?.adopt(input.camera, input.orbitTargets, resetCamera)
            if (animateSingleArrival && !fixedGeneratedCamera) navigation?.playSingleArrival(!platformMotionAllowed())
            if (BuildConfig.NATIVE_DIAGNOSTICS && fixedGeneratedCamera) {
                val camera = input.camera
                for (i in 0..2) target[i] = camera.target[i]
                val dx = camera.position.x - target[0]; val dy = camera.position.y - target[1]; val dz = camera.position.z - target[2]
                radius = sqrt(dx * dx + dy * dy + dz * dz); fitted = camera.fittedDistance; pitch = asin(dy / radius); azimuth = atan2(dx, dz); fov = camera.fov
            }
            (currentInterior ?: departingInterior)?.takeIf { !local || changed.any { it.owner == PacketOwners.INTERIOR } }?.let { room ->
                val active = checkNotNull(packets)
                val token = active.ownerToken(PacketOwners.INTERIOR)
                if (token != null) check(active.replaceGenerated(room.source, token).accepted)
                if (currentInterior != null) navigation?.interior(room.pose)
            }
            invalidatePicks()
            pickIndex = input.picking; orbitTargets = input.orbitTargets
            if (interfacePackets != null) installInterface(force = !local)
            sourceCamera = input.camera.volume
            lightingRig.shadowCamera = input.camera
            generatedPost = input.post
            syncRasterSize()
            preparedPost?.let { if (it.finish() != 0) android.util.Log.w("BlockcolcP3", "Retired color targets need cleanup") }
            preparedPost = null
            generatedOwners = input.sources.associate { it.owner to it.ownerIdentity }
            generatedSingleModel = input.singleModel
            generatedGeneration = input.generation; generatedRevision = input.revision
            fences.cancelPresentation(engine)
            generatedPresentation = input.presentationIdentity
            generatedEnvironmentVersion = -1
            if (BuildConfig.NATIVE_DIAGNOSTICS) generatedAdoptionEndedNs = System.nanoTime()
            pendingGeneratedFrame = null
            if (present) markGeneratedFrame(input)
            cameraDirty = true; requestFrame()
            return true
        } catch (error: Throwable) {
            try { stagedShadows?.close() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            if (committedScene) {
                failed = true
                try { preparedPost?.finish() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
            } else {
                try { preparedPost?.discard() } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                syncRasterSize()
            }
            android.util.Log.e("BlockcolcP3", "Generated scene adoption failed", error)
            report("NATIVE_UPDATE_ERROR")
            return false
        }
    }

    /** Render-thread only camera commands, independent of scene generation. */
    private fun syncRasterSize() {
        colorPipeline?.let { packets?.resize(it.sceneWidth, it.sceneHeight) }
    }

    fun direct(cue: ImmersiveCameraCue?, reduceMotion: Boolean) {
        render.post {
            if (closed || failed || !generatedMode) return@post
            val orbit = navigation ?: return@post
            val limited = reduceMotion || !platformMotionAllowed()
            val still = cue != null && limited
            if (still != immersiveStill) {
                immersiveStill = still
                clock.pause()
                packets?.pauseRuntime()
            }
            orbit.direct(cue, limited)
            project()
            cameraDirty = true
            requestFrame()
        }
    }

    fun navigate(id: String?, reset: Boolean = false, animate: Boolean = false, reduceMotion: Boolean = false) {
        render.post {
            if (closed || failed || !generatedMode) return@post
            val orbit = navigation ?: return@post
            invalidatePicks()
            if (!orbit.indoors) {
                val ok = if (animate && !reset) orbit.flyTo(id, reduceMotion || !platformMotionAllowed()) else orbit.focus(id)
                if (!ok) return@post
            }
            if (reset) orbit.resetView()
            project(); cameraDirty = true; requestFrame()
        }
    }

    /** Lightweight display preference, independent of generation and time. */
    fun interior(input: NativeInteriorScene?, reset: Boolean = false, onPresented: (() -> Unit)? = null) {
        render.post {
            if (closed || failed || !generatedMode) return@post
            val active = packets ?: return@post
            val token = active.ownerToken(PacketOwners.INTERIOR) ?: return@post
            val e = checkNotNull(engine); val s = checkNotNull(scene)
            var stagedLamp = 0
            try {
                fences.beginInteriorUpdate(e)
                val cameraChanged = currentInterior?.pose != input?.pose
                navigation?.interior(input?.pose)
                if (input == null && currentInterior != null && navigation?.crossingRoom == true) {
                    departingInterior = currentInterior
                } else {
                    stagedLamp = input?.let { lightingRig.prepareInteriorLamp(e, it) } ?: 0
                    check(active.replaceGenerated(input?.source ?: NativeInteriorCompiler.empty(), token).accepted)
                    if (stagedLamp != 0) s.addEntity(stagedLamp)
                    lightingRig.retireInteriorLamp(e, s, lightingRig.interiorLamp)
                    lightingRig.interiorLamp = stagedLamp; stagedLamp = 0
                    departingInterior = null
                }
                currentInterior = input
                if (reset) navigation?.resetView()
                invalidatePicks(); project()
                if (cameraChanged) lightingRig.sourceLighting?.let { lightingRig.install(e, s, it, active.hasSkyBackdrop, shadowsEnabled, sceneDistance(), generatedPost?.direct == true) }
                fences.armInteriorPresentation(onPresented)
                cameraDirty = true; requestFrame()
            } catch (error: Throwable) {
                lightingRig.retireInteriorLamp(e, s, stagedLamp)
                android.util.Log.e("BlockcolcWorld", "Study update failed", error)
                report("NATIVE_INTERIOR_ERROR")
            }
        }
    }

    /** Lightweight display preference, independent of generation and time. */
    override fun focusFurniture(id:String){render.post{
        if(closed||failed)return@post
        val room=currentInterior ?: return@post
        val item=room.items.find{it.id==id} ?: return@post
        val eye=room.pose.eye
        val height=if(item.wall).48 else when(id){"cabinet","bookcase","floor-lamp"->.95;else->.26}
        val center=com.blockcolc.world.generation.BlockPoint(eye.x+item.x,
            eye.y-com.blockcolc.world.NativeInteriorBlocks.EYE_HEIGHT+item.y+height,
            eye.z-com.blockcolc.world.NativeInteriorBlocks.VIEW_Z+item.z)
        navigation?.lookAtFurniture(center,immersiveStill||!platformMotionAllowed())
        cameraDirty=true;requestFrame()
    }}

    fun glassRegions(value: List<com.blockcolc.world.NativeGlassRegion>) {
        render.post {
            if (closed || failed) return@post
            try { desiredGlassRegions = value.toList(); colorPipeline?.glassRegions(desiredGlassRegions); requestFrame() }
            catch (error: Throwable) { android.util.Log.e("BlockcolcWorld", "Glass composition failed", error); report("NATIVE_GLASS_ERROR") }
        }
    }

    /** Lightweight display preference, independent of generation and time. */
    fun worldColor(value: SourceWorldColor) {
        render.post {
            if (closed || failed) return@post
            try { colorPipeline?.worldColor(value); generatedPost = generatedPost?.copy(worldColor = value); requestFrame() }
            catch (error: Throwable) { android.util.Log.e("BlockcolcP3", "Native world color adoption failed", error); report("NATIVE_UPDATE_ERROR") }
        }
    }

    private fun adoptGeneratedEnvironment(packets: PacketRenderer, input: NativeSceneEnvironment, camera: NativeSceneCamera? = null): PacketRenderer.GeneratedEnvironment {
        val e = checkNotNull(engine); val s = checkNotNull(scene)
        val previous = packets.updateGeneratedEnvironment(input, camera)
        try {
            val currentLighting = lightingRig.sourceLighting
            if (input.lighting.copy(fog = currentLighting?.fog) != currentLighting || !packets.hasSkyBackdrop && input.directColor != previous.uniforms.directColor) {
                lightingRig.install(e, s, input.lighting, packets.hasSkyBackdrop, shadowsEnabled, sceneDistance(), input.directColor)
            }
            lightingRig.sourceLighting = input.lighting
            colorPipeline?.exposure(input.lighting.exposure)
        } catch (error: Throwable) {
            try {
                packets.updateGeneratedEnvironment(previous.uniforms, previous.camera)
                if (lightingRig.sourceLighting != previous.uniforms.lighting || !packets.hasSkyBackdrop && input.directColor != previous.uniforms.directColor) {
                    lightingRig.install(e, s, previous.uniforms.lighting, packets.hasSkyBackdrop, shadowsEnabled, sceneDistance(), previous.uniforms.directColor)
                }
                lightingRig.sourceLighting = previous.uniforms.lighting
                colorPipeline?.exposure(previous.uniforms.lighting.exposure)
            } catch (rollback: Throwable) { error.addSuppressed(rollback) }
            throw error
        }
        return previous
    }

    /** An independent clock/provider update has no CPU world payload. */
    fun updateEnvironment(
        presentation: Long,
        version: Long,
        environment: NativeSceneEnvironment,
        clouds: NativePacketSource? = null,
        precipitation: NativePacketSource? = null,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        require(version >= 0)
        require(clouds == null || clouds.owner == PacketOwners.CLOUDS && clouds.cloudKey != null)
        require(precipitation == null || precipitation.owner == PacketOwners.PRECIPITATION && precipitation.precipitationKey != null)
        fun result(accepted: Boolean) { if (onResult != null) main.post { onResult(accepted) } }
        val posted = render.post {
            if (closed || failed || !generatedMode || !active || presentation != generatedPresentation || version <= generatedEnvironmentVersion) {
                result(false); return@post
            }
            val current = packets ?: run { result(false); return@post }
            try {
                require(environment.directColor == colorPipeline?.configuration?.direct) { "Environment sample cannot change the active colour path" }
                val changed = listOfNotNull(clouds, precipitation).filter { generatedOwners[it.owner] != it.ownerIdentity }
                for (source in changed) source.validateRuntime(environment)
                val old=current.currentEnvironment
                val tween=old!=null && !immersiveStill && hasWorldInterface &&
                    (changeDaylight || skyFlight?.presentation==presentation)
                val previous=if(tween){
                    if(changeDaylight || skyFlight==null){skyFlight=SkyFlight(presentation,checkNotNull(old),environment);lightingFraction=0.0}
                    else skyFlight?.to=environment
                    null
                }else adoptGeneratedEnvironment(current,environment)
                changeDaylight=false
                try {
                    if (changed.isNotEmpty()) {
                        check(current.replaceGeneratedMany(changed, changed.associate { it.owner to checkNotNull(current.ownerToken(it.owner)) }).accepted)
                        generatedOwners = generatedOwners + changed.associate { it.owner to it.ownerIdentity }
                        if (changed.any { it.owner == PacketOwners.PRECIPITATION }) cameraDirty = true
                    }
                } catch (error: Throwable) {
                    skyFlight = null; lightingFraction = 1.0
                    try { if (previous != null) adoptGeneratedEnvironment(current, previous.uniforms, previous.camera) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                    throw error
                }
                generatedEnvironmentVersion = version; generatedEnvironmentUpdates++; requestFrame(); result(true)
            } catch (error: Throwable) {
                generatedEnvironmentFailures++
                android.util.Log.e("BlockcolcP3", "Native environment adoption failed", error)
                result(false)
            }
        }
        if (!posted) result(false)
    }

    fun generatedDiagnostics(result: (JSONObject) -> Unit) = generatedDiagnostics(true, result)

    fun generatedDiagnostics(includeResources: Boolean, result: (JSONObject) -> Unit) {
        render.post {
            val value = buildWorldGeneratedDiagnostics(
                generatedMode, generatedGeneration, generatedRevision, generatedSubmittedFrames, fences, generatedPresentation,
                constructionFrames, generatedSubmittedNs, generatedAdoptionStartedNs, generatedAdoptionEndedNs,
                failed, closed, active, swap != null, frameRequested, pendingGeneratedFrame?.third,
                generatedEnvironmentVersion, generatedEnvironmentUpdates, generatedEnvironmentFailures,
                clock, packets, colorPipeline, view?.viewport, generatedOwners, currentInterior,
                nativeWindowChanges, nativeWindowDetaches, nativeWindowResizes, nativeWindowRetirements,
                nativeWindowRetirementFailures, longestWindowRetirementNs, surfaceLease.frameTicket(),
                target, radius, fitted, pitch, azimuth, fov, viewportWidth, viewportHeight,
                presentationHeight, presentationTop, includeResources, navigation,
                lastPickMs, pickCount, lastPickId, pickIndex, pickFuture != null, lastPickThread, orbitTargets,
            ).put("sceneMotion", scenePlayback?.stage?.name ?: JSONObject.NULL)
                .put("constructionContactFrames", constructionContactFrames)
                .put("firstGpuFenceElapsedNs", firstGpuFenceElapsedNs)
                .put("sceneMotionEnabled", runtimeEnabled && !immersiveStill)
                .put("sceneSeconds", clock.seconds.toDouble())
                .put("interfaceLighting",lightingRig.sourceLighting?.let{lights->
                    val sun=lights.lights.firstOrNull{it.type=="DirectionalLight"}
                    JSONObject().put("exposure",lights.exposure.toDouble()).put("clearColor",org.json.JSONArray(lights.clearColor))
                        .put("direction",sun?.let{org.json.JSONArray(it.direction)}).put("intensity",sun?.intensity?.toDouble())
                        .put("color",sun?.let{org.json.JSONArray(it.color)})
                })
                .put("interfaceOutline",contourDrawn).put("interfaceContourOpacity",contourLight.sample(System.nanoTime(),immersiveStill).opacity.toDouble())
                .put("interfaceInkVisibility",packets?.inkVisibility?.let{org.json.JSONObject().put("structure",it.structure.toDouble()).put("readout",it.readout.toDouble())})
                .put("interfaceDaylightBlend",lightingFraction).put("interfaceDaylightInFlight",skyFlight!=null)
                .put("interfaceShot",interfacePackets?.layout?.scene?.shot?.name)
                .put("interfaceBuilding",interfacePackets?.layout?.framing?.anchor?.subject?.id?:JSONObject.NULL)
                .put("interfacePlacementMs",fullInterfaceCost?.placeNs?.div(1e6)).put("interfaceShapingMs",fullInterfaceCost?.shapeNs?.div(1e6))
                .put("interfaceSurveyMs",fullInterfaceCost?.surveyNs?.div(1e6)).put("interfaceQueueMs",fullInterfaceCost?.queueNs?.div(1e6))
                .put("interfaceRevisitCache",interfacePackets?.cost?.revisited==true).put("interfaceUploadMs",interfaceUploadNs/1e6).put("interfaceContourMs",contourBuildNs/1e6)
                .put("interfaceNoon",interfacePackets?.layout?.scene?.shot==com.blockcolc.world.WorldInterfaceShot.OVERVIEW)
                .put("interfaceCameraRadius",navigation?.frame?.distance).put("interfaceCameraPitch",navigation?.frame?.pitch)
                .put("interfaceCameraAzimuth",navigation?.frame?.azimuth)
            main.post {
                result(appendViewHierarchyDiagnostics(value, this, surface, helper, presentationHeight, presentationTop)
                .put("surfaceCreations",surfaceCreations).put("surfaceSizeChanges",surfaceSizeChanges).put("surfaceDestructions",surfaceDestructions)
                .put("firstSurfaceCreatedElapsedNs",firstSurfaceCreatedElapsedNs)
                .put("surfaceRemounts",surfaceRemounts)
                )
            }
        }
    }

    fun resume() {
        val motion = platformMotionAllowed()
        render.post { if (!closed) { stormMotionAllowed = motion; active = true; requestFrame() } }
    }

    fun construction(progress: Int, revision: Long) {
        render.post {
            check(!generatedMode) { "Generated scenes use their native owner inputs" }
            if (closed || failed || revision < businessRevision) return@post
            val p = packets ?: return@post
            businessRevision = revision
            if (progress == businessProgress) return@post
            val start = System.nanoTime(); val before = p.diagnostics()
            try {
                val token = p.ownerToken("building:complex-0") ?: error("Missing construction owner")
                val result = p.replaceConstruction(fixture, progress, token); check(result.accepted && result.retirementErrors == 0)
                val after = p.diagnostics()
                val owners = before.getJSONObject("owners"); val next = after.getJSONObject("owners")
                for (key in owners.keys()) if (key != "building:complex-0") check(owners.getJSONArray(key).toString() == next.getJSONArray(key).toString()) { "Business report changed another world owner" }
                businessProgress = progress
                pendingBusinessReport = JSONObject().put("progress", progress).put("revision", revision).put("durationMs", (System.nanoTime() - start) / 1e6).put("before", before).put("after", after)
                android.util.Log.i("BlockcolcP2", "construction:$progress:${(System.nanoTime() - start) / 1e6}"); requestFrame()
            } catch (error: Exception) {
                report("世界更新未完成，记录已经保存：${error.message}")
            }
        }
    }

    fun projectionWindow(height: Int, top: Int, surfaceWidth: Int = 0, onPresented: (() -> Unit)? = null) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (closed || height <= 0) return
        render.post {
            if (!closed) {
                presentationHeight = height; presentationTop = top
                fences.scheduleProjection(engine, surfaceWidth, onPresented)
                project(); cameraDirty = true; requestFrame()
            }
        }
    }

    fun visibleRegion(bottom: Int?) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (closed) return
        visibleBottom = bottom
        if (width <= 0 || height <= 0) return
        val crop = bottom?.let { android.graphics.Rect(0, 0, width, it.coerceIn(0, height)) }
        if (clipBounds != crop) { clipBounds = crop; surface.clipBounds = crop }
    }

    fun copyBackdrop(target: android.graphics.Bitmap, handler: Handler, done: (Boolean) -> Unit): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (android.os.Build.VERSION.SDK_INT < 24 || closed || !surface.isAttachedToWindow || !surface.holder.surface.isValid) return false
        return try {
            android.view.PixelCopy.request(surface, target, { result -> done(result == android.view.PixelCopy.SUCCESS) }, handler)
            true
        } catch (_: IllegalArgumentException) { false }
    }

    fun pause() {
        render.post {
            clearContour()
            invalidatePicks()
            fences.cancelAllOnPause(engine)
            active = false; gestureChangedCamera = false
            clock.pause(); scenePlayback?.previousFrame = null
            navigation?.pauseOpening(); packets?.pauseRuntime()
            frameRequested = false; Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    fun sampleRuntime() {
        render.post {
            if (closed || failed || !submitted) return@post
            val id = ++runtimeSampleId
            writeWorldRuntimeSample(context, fixture, id, runtimeEnabled, clock, weatherOnly, animalOnly, animalProbe, target, radius, pitch, azimuth, fov, frame, packets)
            report("P1 runtime sampled · $fixture · $id")
        }
    }

    fun runOwnerCheck() {
        render.post {
            val p = packets ?: return@post
            if (closed || failed || !submitted) return@post
            executeWorldOwnerCheck(
                context, fixture, p, shadowsEnabled, colorPipeline, colorProbe, runtimeEnabled, clock,
                firstFrameResources, lightingRig.sourceLighting,
                onSuccess = { pendingOwnerReport = it; cameraDirty = true; requestFrame() },
                onFailure = { report("ERROR: owner check: " + it.message) },
            )
        }
    }

    override fun doFrame(timestamp: Long) {
        frameRequested = false
        if (!active || closed || failed) return
        val surfaceTicket = surfaceLease.frameTicket() ?: return
        val e = engine ?: return
        val c = camera ?: return; val r = renderer ?: return; val chain = swap ?: return; val v = view ?: return
        try {
            advanceDaylight(timestamp)
            if (navigation?.advanceCoast(timestamp) == true) {
                outdoorUserBearing = navigation?.outdoorUserBearing
                cameraDirty = true
            }
            val edge=contourLight.sample(timestamp,immersiveStill)
            packets?.lightContour(edge)
            if(directedShot==com.blockcolc.world.WorldInterfaceShot.FOCUS && edge.opacity<=.002f && contourDrawn)clearContour()
            val mayTravel=!awaitingInterfacePlacement || travellingToAddress || navigation?.crossingRoom==true
            if(!mayTravel)navigation?.pauseOpening()
            else if((openingPlaying||navigation?.transitionActive==true)&&navigation?.advanceOpening(timestamp)==true)cameraDirty=true
            if(departingInterior!=null && navigation?.crossingRoom!=true){
                val activePackets=checkNotNull(packets)
                val token=activePackets.ownerToken(PacketOwners.INTERIOR)
                if(token!=null)check(activePackets.replaceGenerated(NativeInteriorCompiler.empty(),token).accepted)
                lightingRig.retireInteriorLamp(e, checkNotNull(scene), lightingRig.interiorLamp)
                lightingRig.interiorLamp = 0; departingInterior = null; cameraDirty = true
            }
            val departing=inkDeparture
            if(departing!=null){
                packets?.revealWorldInk(departing.outgoing(timestamp))
                if(departing.finished(timestamp) && pendingInkAdoption && !awaitingInterfacePlacement){
                    pendingInkAdoption=false;inkDeparture=null
                    installInterface()
                }
            }
            if(revealingDestination && !awaitingInterfacePlacement && !pendingInkAdoption && inkAdoptedAt>0){
                val amount=com.blockcolc.world.WorldInkHandoff.arrival(navigation?.transitionFraction?:1.0,
                    timestamp-inkAdoptedAt,keepTimeVisible,immersiveStill)
                packets?.revealWorldInk(amount)
                if(amount.structure>=1f && amount.readout>=1f){revealingDestination=false;keepTimeVisible=false;interfaceProjectionDirty=true}
            }
            if (openingPlaying && navigation?.openingActive != true) {
                openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
            }
            val sceneMotion = runtimeEnabled && !immersiveStill
            val animated = (sceneMotion && stormMotionAllowed && packets?.hasAnimation == true || scenePlayback != null) && !colorProbe
            val measure = if (BuildConfig.NATIVE_DIAGNOSTICS) orbit else null
            if (measure != null && !measure.completed) { azimuth = orbitStart - measure.angle(System.nanoTime()); cameraDirty = true }
            val paper = navigation?.orthographic == true
            if (animated && !cameraDirty && timestamp - lastDrawNs < (if (paper) 41_000_000L else 32_000_000L)) { requestFrame(); return }
            if (frameQueue?.hasSpace() == false) { requestFrame(); return }
            advanceScenePlayback(timestamp)
            val nightActive = !generatedMode || packets?.hasNightAnimation == true
            if (animated && clock.advance(timestamp, nightActive)) {
                packets?.setRuntime(
                    if (weatherOnly || animalOnly) 0f else clock.seconds,
                    !weatherOnly && !animalOnly && nightActive,
                    if (weatherOnly || animalOnly) 0f else clock.cloudSeconds,
                    if (animalOnly) 0f else clock.weatherElapsedMs.toFloat(),
                    if (weatherOnly || animalOnly) 0f else clock.cascadeSeconds,
                    if (weatherOnly || animalOnly) 0f else clock.weatherElapsedMs.toFloat(),
                    sceneMotion && stormMotionAllowed && !weatherOnly && !animalOnly,
                )
            }
            if (animalProbe != null && runtimeEnabled) {
                val point = packets!!.animalCenter(animalProbe)
                if ((0..2).any { target[it] != point[it] }) { for (i in 0..2) target[i] = point[i]; cameraDirty = true }
            }
            val visibleWindow = NativeViewportWindow.clamped(viewportHeight, presentationTop, if (presentationHeight > 0) presentationHeight else viewportHeight)
            val visibleAspect = viewportWidth.toDouble() / visibleWindow.height
            val visibleLogicalHeight = if (viewportHeight > 0) logicalHeight * (visibleWindow.height.toDouble() / viewportHeight) else logicalHeight
            if (cameraDirty) {
                project()
                val eye = doubleArrayOf(target[0] + radius * cos(pitch) * sin(azimuth), target[1] + radius * sin(pitch), target[2] + radius * cos(pitch) * cos(azimuth))
                packets?.selectLod(eye, target, fov, logicalHeight)
                packets?.updateWeather(eye, target, fov, visibleAspect, frame.near, frame.far, visibleLogicalHeight)
            }
            packets?.advanceAnimals(
                timestamp,
                doubleArrayOf(target[0] + radius * cos(pitch) * sin(azimuth), target[1] + radius * sin(pitch), target[2] + radius * cos(pitch) * cos(azimuth)),
                target, fov, visibleAspect,
                if (paper) .1 - orthographicEyeOffset else frame.near,
                frame.far, sceneMotion && stormMotionAllowed && !weatherOnly && !colorProbe, paper,
            )
            packets?.updateLightning(clock.weatherElapsedMs, sceneDistance(), fov, visibleLogicalHeight, sceneMotion && stormMotionAllowed && !weatherOnly && !animalOnly && !colorProbe)
            val viewRadius = radius + orthographicEyeOffset
            val horizontal = viewRadius * cos(pitch)
            c.lookAt(target[0] + horizontal * sin(azimuth), target[1] + viewRadius * sin(pitch), target[2] + horizontal * cos(azimuth), target[0], target[1], target[2], 0.0, 1.0, 0.0)
            packets?.moveSky(target[0] + horizontal * sin(azimuth), target[1] + viewRadius * sin(pitch), target[2] + horizontal * cos(azimuth), frame.skyRadius)
            val cached = lightingRig.prepareDirectionalShadows(e, currentInterior != null, generatedPost?.bloom == true)
            val accepted = r.beginFrame(chain, timestamp)
            if (accepted || (cached && gestureChangedCamera && frameQueue?.canContinueDrag == true)) {
                lightingRig.directionalShadows?.draw(r)
                colorPipeline?.draw(r) ?: r.render(v); r.endFrame()
                val stage = scenePlayback?.stage
                if (stage == SceneMotion.CONTACT && scenePlayback?.contactFrame == null) scenePlayback?.contactFrame = timestamp
                if (BuildConfig.NATIVE_DIAGNOSTICS) {
                    if (stage == SceneMotion.FALLING || stage == SceneMotion.CONTACT) constructionFrames++
                    if (stage == SceneMotion.CONTACT) constructionContactFrames++
                }
                if (cached) frameQueue?.submitted()
                if(interfacePackets!=null)publishInterface()
                if(!awaitingInterfacePlacement&&!pendingInkAdoption&&navigation?.transitionActive==false && navigation?.holdingFlight != true)
                    settledShot=interfacePackets?.layout?.scene?.shot
                cameraDirty = false; gestureChangedCamera = false; lastDrawNs = timestamp
                if (fences.pendingInteriorFrame && departingInterior == null && navigation?.transitionActive != true) {
                    fences.pendingInteriorFrame = false
                    fences.awaitInterior(
                        e, surfaceTicket, fences.interiorSequence,
                        isClosed = { closed }, isFailed = { failed }, isActive = { active },
                        isSurfaceCurrent = { surfaceLease.frameTicket() == it },
                        requestFrame = ::requestFrame,
                        onError = { report("NATIVE_INTERIOR_ERROR") },
                    )
                }
                if (fences.canAwaitProjection(viewportWidth)) {
                    fences.pendingProjectionFrame = false
                    fences.awaitProjection(
                        e, surfaceTicket,
                        isActiveAndHealthy = { active && !failed },
                        isNotClosedOnSurface = { !closed && surfaceLease.frameTicket() == it },
                        onError = { report("NATIVE_UPDATE_ERROR") },
                    )
                }
                if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) {
                    generatedSubmittedFrames++
                    pendingGeneratedFrame?.let { identity ->
                        if (BuildConfig.NATIVE_DIAGNOSTICS) generatedSubmittedNs = System.nanoTime()
                        pendingGeneratedFrame = null
                        fences.awaitGenerated(
                            e, identity, surfaceTicket,
                            isDisplayCurrent = { !closed && identity.third == generatedPresentation && surfaceLease.frameTicket() == surfaceTicket },
                            isFailed = { failed },
                            onPresented = { g, rev, pres ->
                                if (firstGpuFenceElapsedNs == 0L) firstGpuFenceElapsedNs = android.os.SystemClock.elapsedRealtimeNanos()
                                generatedFrame?.invoke(g, rev, pres)
                            },
                            onError = { report("NATIVE_UPDATE_ERROR") },
                        )
                    }
                }
                if (measure?.presentedSubmit(System.nanoTime(), focused) == true) report("P1 orbit completed · $fixture · actual presentation collected separately")
                if (!submitted) {
                    submitted = true
                    firstFrameResources = if (BuildConfig.NATIVE_DIAGNOSTICS) packets?.diagnostics() else null
                    report(if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) "NATIVE_SUBMITTED" else "P1 submitted · $fixture · ${packets?.loadedPackets} packets · not yet gate-approved")
                }
                pendingOwnerReport?.let { result ->
                    result.put("updatedFrameSubmittedNs", System.nanoTime())
                    File(context.filesDir, "p1-owner-$fixture.json").writeText(result.toString())
                    pendingOwnerReport = null
                    report("P1 owner-check submitted · $fixture · local GPU swap verified; P1 still pending")
                }
                pendingBusinessReport?.let { result ->
                    result.put("updatedFrameSubmittedNs", System.nanoTime())
                    File(context.filesDir, "p2-construction-$fixture.json").writeText(result.toString())
                    pendingBusinessReport = null
                }
            } else {
                requestFrame()
            }
            if(animated || inkDeparture?.finished(timestamp)==false || revealingDestination && !awaitingInterfacePlacement && navigation?.holdingFlight != true ||
                skyFlight!=null || navigation?.coasting==true || mayTravel && navigation?.transitionActive==true ||
                sceneMotion && contourDrawn && edge.opacity>.002f)requestFrame()
            if (measure != null && !measure.completed) requestFrame()
        } catch (error: Throwable) {
            android.util.Log.e("BlockcolcWorld", "World frame failed", error)
            if (BuildConfig.NATIVE_DIAGNOSTICS) NativeWorldFailureEvidence.capture(error)
            openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
            failed = true; report("ERROR: " + error.javaClass.simpleName + ": " + error.message)
        }
    }

    private var downTimeMs=0L;private var multiTouch=false;private var cameraMovedNotified=false
    private var chordStartX=0f;private var chordStartY=0f;private var chordSpan=0.0;private var chordPinched=false
    private var deferredClockTap:Runnable?=null;private var clockTapTime=0L;private var clockTapId:String?=null
    private var pinchDistance=0.0;private var pinchCenter=0.0
    private val touchSlop=android.view.ViewConfiguration.get(context).scaledTouchSlop
    private fun pinchReference(event:MotionEvent){pinchDistance=hypot((event.getX(1)-event.getX(0)).toDouble(),(event.getY(1)-event.getY(0)).toDouble());pinchCenter=(event.getY(0)+event.getY(1))/2.0}

    private fun releaseInterfaceTap() {
        navigation?.releaseTap()
        requestFrame()
    }

    private fun moveOrbit(event: MotionEvent) {
        val contact = orbitTouch ?: return
        val rotate = { dx: Double, dy: Double ->
            if (!cameraMovedNotified) {
                cameraMovedNotified = true
                onCameraMoved?.invoke()
            }
            render.post { moveCamera { drag(dx, dy) } }
            Unit
        }
        for (i in 0 until event.historySize) {
            contact.move(event.getHistoricalX(i), event.getHistoricalY(i), event.getHistoricalEventTime(i), rotate)
        }
        contact.move(event.x, event.y, event.eventTime, rotate)
    }

    private fun pickInterfaceTap(event: MotionEvent) {
        performClick()
        onWorldTap?.invoke()
        val x = event.x.toDouble()
        val y = event.y.toDouble()
        val held = event.eventTime - downTimeMs >= android.view.ViewConfiguration.getLongPressTimeout()
        render.post { if (!closed && active && !failed) queryPick(x, y, held) }
    }

    private fun interfaceTouch(event:MotionEvent):Boolean {
        val density=resources.displayMetrics.density.toDouble()
        if(BuildConfig.NATIVE_DIAGNOSTICS&&event.actionMasked!=MotionEvent.ACTION_MOVE)android.util.Log.i("BlockcolcTouch","action=${event.actionMasked} pointers=${event.pointerCount} x=${event.x} y=${event.y} bottom=$visibleBottom")
        if(event.actionMasked==MotionEvent.ACTION_DOWN&&(visibleBottom?.let{event.y>=it}==true||event.y<0f))return false
        if(event.actionMasked==MotionEvent.ACTION_DOWN){
            val touch=visibleInk
            deferredClockTap?.let(main::removeCallbacks)
            deferredClockTap = null
            render.post { invalidatePicks() }
            if (heldScale != null) {
                heldScale = null
                render.post { contourLight.drag(null); releaseInterfaceTap(); requestFrame() }
                onInterfaceAction("time/cancel")
            }
            downTimeMs = event.eventTime
            multiTouch = false; cameraMovedNotified = false
            orbitTouch = null
            if(touch?.packets?.layout?.scene?.shot==com.blockcolc.world.WorldInterfaceShot.GALLERY){
                val track=touch.target(event.x,event.y){it=="gallery/track"}
                val id=if(track==null)touch.visibleBuildingAt(event.x,event.y) else null
                if(track!=null || id!=null && id==touch.packets.layout.scene.buildingId){
                    heldGallery=GalleryDrag(track,id,event.x,event.y,
                        com.blockcolc.world.WorldGalleryTouch(id,track!=null && event.x<track.x,
                            touchSlop.toFloat(),density.toFloat()))
                    parent?.requestDisallowInterceptTouchEvent(true);render.post{navigation?.gesture(true)}
                    return true
                }
            }
            heldDay=touch?.target(event.x,event.y){it.startsWith("day/")}?.let{DayDrag(touch,it.id.removePrefix("day/"))}
            if(heldDay!=null){
                parent?.requestDisallowInterceptTouchEvent(true);render.post{navigation?.gesture(true)}
                return true
            }
            val scene = touch?.packets?.layout?.scene
            val scale = scene?.timeScale
            if (touch != null && scale != null) {
                val hit = touch.target(event.x, event.y) { it == "clock/scale" || it == "clock/idle" }
                if (hit != null) {
                    // The lower entry occupies the ruler's place in ARMED. Keep the
                    // same minutes per physical swipe when the user adjusts again.
                    val ruler = touch.targets.firstOrNull { it.id == "clock/scale" || it.id == "timer/start" } ?: hit
                    val duration = WorldDurationTouch(scale, event.x, event.y, ruler.right - ruler.left, touchSlop.toFloat())
                    heldScale = ScaleDrag(duration, hit, scene.shot, scene.buildingId)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val progress = duration.progress
                    render.post {
                        navigation?.gesture(true)
                        contourLight.drag(progress)
                        lastPickId = hit.id
                        pickCount++
                        requestFrame()
                    }
                    return true
                }
            }
        }
        heldGallery?.let{drag->
            when(event.actionMasked){
                MotionEvent.ACTION_MOVE -> {
                    val dx=event.x-drag.x;val dy=event.y-drag.y
                    drag.touch.move(dx,dy)
                    if(drag.building!=null && abs(dy)>touchSlop && abs(dy)>abs(dx)*1.3){
                        heldGallery = null
                        orbitTouch = WorldOrbitTouch(drag.x, drag.y, downTimeMs, density, touchSlop)
                        moveOrbit(event)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    heldGallery=null;parent?.requestDisallowInterceptTouchEvent(false)
                    val dx=event.x-drag.x;val dy=event.y-drag.y
                    val scene = visibleInk?.packets?.layout?.scene
                    val action = if (scene?.shot == com.blockcolc.world.WorldInterfaceShot.GALLERY &&
                        (drag.building == null || drag.building == scene.buildingId)) drag.touch.finish(dx,dy) else null
                    render.post{releaseInterfaceTap();lastPickId=drag.building?:drag.track?.id;pickCount++}
                    action?.let(onInterfaceAction)
                }
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN -> {
                    heldGallery=null;parent?.requestDisallowInterceptTouchEvent(false)
                    render.post{releaseInterfaceTap()}
                    if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN){
                        multiTouch=true;cameraMovedNotified=false;pinchReference(event)
                        chordStartX=(event.getX(1)+event.x)/2;chordStartY=(event.getY(1)+event.y)/2
                        chordSpan=pinchDistance;chordPinched=false;render.post{navigation?.gesture(true)}
                    }
                }
            }
            return true
        }
        heldDay?.let{day->
            when(event.actionMasked){
                MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                    day.hit.target(event.x,event.y){it.startsWith("day/")}?.let{day.last=it.id.removePrefix("day/")}
                    if(event.actionMasked==MotionEvent.ACTION_UP){
                        heldDay=null;parent?.requestDisallowInterceptTouchEvent(false)
                        render.post{releaseInterfaceTap();lastPickId="day/"+day.last;pickCount++}
                        onInterfaceAction(if(day.first==day.last)"day/"+day.first else "day-range/"+day.first+"/"+day.last)
                    }
                }
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{
                    heldDay=null;parent?.requestDisallowInterceptTouchEvent(false);render.post{releaseInterfaceTap()}
                    if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN){
                        multiTouch=true;pinchReference(event);chordPinched=true
                    }
                }
            }
            return true
        }
        heldScale?.let { held ->
            val scene = visibleInk?.packets?.layout?.scene
            val valid = scene?.timeScale != null && scene.shot == held.shot && scene.buildingId == held.owner
            val pinch = event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
            val cancelled = !valid || pinch || event.actionMasked == MotionEvent.ACTION_CANCEL
            val released = event.actionMasked == MotionEvent.ACTION_UP
            val duration = held.touch
            if (!cancelled) {
                val previous = duration.minutes
                for (i in 0 until event.historySize) duration.move(event.getHistoricalX(i), event.getHistoricalY(i))
                duration.move(event.x, event.y)
                if (previous != duration.minutes && !released) {
                    val progress = duration.progress
                    render.post { contourLight.drag(progress); requestFrame() }
                    onInterfaceAction("time/preview/" + duration.minutes)
                }
            }
            if (released || cancelled) {
                heldScale = null
                parent?.requestDisallowInterceptTouchEvent(pinch)
                render.post {
                    contourLight.drag(null)
                    if (!pinch) releaseInterfaceTap()
                    requestFrame()
                }
                if (cancelled) {
                    if (valid) onInterfaceAction("time/cancel")
                    if (pinch) {
                        multiTouch = true
                        pinchReference(event)
                        chordPinched = true
                    }
                } else if (duration.tapping && held.bounds.id == "clock/idle") {
                    // Preserve the existing long press, double tap and disabled-state checks.
                    pickInterfaceTap(event)
                } else {
                    onInterfaceAction(duration.release())
                }
            }
            return true
        }
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                val nearWidth = when (visibleInk?.packets?.layout?.scene?.shot) {
                    WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS -> width
                    else -> 0
                }
                orbitTouch = WorldOrbitTouch(event.x, event.y, downTimeMs, density, touchSlop, nearWidth)
                pinchDistance=0.0;parent?.requestDisallowInterceptTouchEvent(true)
                render.post{navigation?.gesture(true);if(optimizeRendering)gestureChangedCamera=false}}
            MotionEvent.ACTION_POINTER_DOWN->{multiTouch=true;if(event.pointerCount==2){
                pinchReference(event);chordStartX=(event.getX(1)+event.x)/2;chordStartY=(event.getY(1)+event.y)/2;chordSpan=pinchDistance;chordPinched=false
            }else chordPinched=true}
            MotionEvent.ACTION_POINTER_UP->{
                if(event.pointerCount==2 && hasWorldInterface && !chordPinched){
                    val dx=((event.getX(1)+event.x)/2-chordStartX)/density
                    val dy=((event.getY(1)+event.y)/2-chordStartY)/density
                    val action=when{abs(dx)>68 && abs(dx)>2*abs(dy)->if(dx<0)"gesture/next" else "gesture/previous"
                        dy>80 && dy>2*abs(dx)->"gesture/back";else->null}
                    if(action!=null)render.post{navigation?.gesture(false);main.post{if(!closed)onInterfaceAction(action)}}
                }
            }
            MotionEvent.ACTION_MOVE->{
                if(event.pointerCount==2){val before=pinchDistance;val beforeCenter=pinchCenter;pinchReference(event);val current=pinchDistance;val delta=(pinchCenter-beforeCenter)/density
                    if(chordSpan>0 && abs(current/chordSpan-1)>.14)chordPinched=true
                    if(before>0&&current>0){
                        if(!cameraMovedNotified){cameraMovedNotified=true;onCameraMoved?.invoke()}
                        render.post{moveCamera{pinch(before,current,delta)}}
                    }}
                else if (event.pointerCount == 1 && !multiTouch) moveOrbit(event)
            }
            MotionEvent.ACTION_UP->{
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!multiTouch) moveOrbit(event)
                val contact = orbitTouch
                orbitTouch = null
                val plainTap = !multiTouch && contact?.moved == false
                val drift = !multiTouch && hasWorldInterface && contact?.canCoast(event.eventTime) == true
                render.post{
                    if(plainTap)releaseInterfaceTap() else navigation?.gesture(false)
                    if (drift && !immersiveStill) {
                        navigation?.coast(contact.velocityX, contact.velocityY, System.nanoTime())
                        requestFrame()
                    }
                    if(optimizeRendering)gestureChangedCamera=false
                }
                if (plainTap) pickInterfaceTap(event)
            }
            MotionEvent.ACTION_CANCEL->{
                val plainTap = !multiTouch && orbitTouch?.moved == false
                orbitTouch = null
                parent?.requestDisallowInterceptTouchEvent(false);multiTouch=false;cameraMovedNotified=false;pinchDistance=0.0
                render.post {
                    if (plainTap) releaseInterfaceTap() else navigation?.gesture(false)
                    if (optimizeRendering) gestureChangedCamera = false
                }
            }
        }
        return true
    }
    /** Apply every gesture delta in order, then update the GPU projection once
     * in doFrame. Invalidate picks as soon as a newer gesture is accepted. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (immersiveSurface || hasWorldInterface) {
            if (!isEnabled && event.actionMasked != MotionEvent.ACTION_CANCEL) return false
            return interfaceTouch(event)
        }
        if (!isEnabled) return false
        if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) {
            return touchController.onGeneratedTouch(
                event = event,
                density = resources.displayMetrics.density.toDouble(),
                visibleBottom = visibleBottom,
                requestDisallowIntercept = { parent?.requestDisallowInterceptTouchEvent(it) },
                onResetGestureFlag = { if (optimizeRendering) render.post { gestureChangedCamera = false } },
                onCameraMoved = { onCameraMoved?.invoke() },
                onPinch = { before, current, delta -> render.post { moveCamera { pinch(before, current, delta) } } },
                onDrag = { dx, dy -> render.post { moveCamera { drag(dx, dy) } } },
                onTap = { x, y -> onWorldTap?.invoke(); render.post { if (!closed && active && !failed) queryPick(x, y) } },
                onPerformClick = { performClick() },
            )
        }
        return touchController.onFixtureTouch(
            event = event,
            onDrag = { dx, dy ->
                render.post {
                    azimuth -= dx * .006
                    radius = (radius * exp(dy * .003)).coerceIn(fitted * .1, fitted * .9)
                    project(); cameraDirty = true; requestFrame()
                }
            },
            onPerformClick = { performClick() },
        ) || super.onTouchEvent(event)
    }

    private inline fun moveCamera(action: NativeWorldNavigation.() -> Unit) {
        if (closed || failed) return
        val current = navigation ?: return
        current.action()
        outdoorUserBearing = current.outdoorUserBearing
        gestureChangedCamera = true
        invalidatePicks(); cameraDirty = true; requestFrame()
    }

    private fun invalidatePicks() {
        pickGate.invalidate()
        pickFuture?.cancel(true)
        pickFuture = null
    }

    private fun queryPick(x:Double,y:Double,held:Boolean=false){
        if (scenePlayback != null || hasWorldInterface && visibleInk == null) return
        // Walls and furniture must not become invisible pick-through surfaces
        // that unexpectedly select a building behind the viewer.
        val indoor=navigation?.indoors==true
        if(indoor&&interfacePackets==null)return
        val orbit=navigation?:return;invalidatePicks();val ticket=pickGate.issue()
        val window=NativeViewportWindow.clamped(viewportHeight,presentationTop,if(presentationHeight>0)presentationHeight else viewportHeight)
        val ray=orbit.ray(x,window.localY(y),viewportWidth,window.height);val index=pickIndex;val animals=if(indoor)null else packets?.animalPickSnapshot()
        val blockers=interfacePackets?.occlusion
        val district=interfacePackets?.layout
        val inkPlane=com.blockcolc.world.WorldInkPlane(orbit.frame)
        val room=currentInterior?.takeIf{district?.framing?.site==WorldInterfaceSite.STUDY}
        val generation=generatedGeneration;val revision=generatedRevision;val presentation=generatedPresentation
        pickFuture=pickWorker.submit{
            val start=System.nanoTime()
            try{
                val animal=animals?.pick(ray,index)
                val hit=if(indoor)null else index.pick(ray)
                val furnishing=district?.pick(ray,inkPlane)?.takeIf{(_,d)->d<(hit?.distance?:Double.POSITIVE_INFINITY) &&
                    d<(animal?.distance?:Double.POSITIVE_INFINITY) && !index.occluded(ray,d) && blockers?.blocked(ray,d)!=true}?.first
                val placed=if(furnishing==null&&room!=null)blockers?.furnitureDistance(ray)?.let{room.furnitureAt(ray,it)} else null
                val duration=(System.nanoTime()-start)/1e6;val worker=Thread.currentThread().name
                render.post{if(!closed&&active&&!failed&&pickGate.accepts(ticket)){
                    pickFuture=null;lastPickMs=duration;lastPickId=furnishing?.id?:placed?.let{"furniture/"+it}?:animal?.let{"animal:${it.id}"}?:hit?.id;lastPickThread=worker;pickCount++
                    if(furnishing!=null){
                        main.post{if(!closed&&pickGate.accepts(ticket)){
                            // Keep explicit destinations and buttons on their labelled action
                            // when the user pauses on them. Summary text can open page details.
                            if(held && furnishing.role in setOf(WorldInterfaceRole.DISPLAY,WorldInterfaceRole.METER))
                                onInterfaceAction("gesture/detail")
                            else if(district?.scene?.shot==com.blockcolc.world.WorldInterfaceShot.QUICK &&
                                furnishing.role==WorldInterfaceRole.DISPLAY && furnishing.id=="clock/idle"){
                                val now=android.os.SystemClock.uptimeMillis()
                                val timeout=android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
                                deferredClockTap?.let(main::removeCallbacks)
                                if(clockTapId==furnishing.id&&now-clockTapTime<=timeout){
                                    clockTapId=null;deferredClockTap=null;onInterfaceAction("gesture/primary")
                                }else{
                                    clockTapId=furnishing.id;clockTapTime=now
                                    deferredClockTap=Runnable{
                                        clockTapId=null;deferredClockTap=null
                                        if (!closed && pickGate.accepts(ticket) &&
                                            visibleInk?.packets?.layout?.scene?.shot == WorldInterfaceShot.QUICK)
                                            furnishing.action?.let(onInterfaceAction)
                                    }
                                        .also{main.postDelayed(it,timeout)}
                                }
                            }else furnishing.action?.let(onInterfaceAction)
                        }}
                    }else if(placed!=null){main.post{if(!closed&&pickGate.accepts(ticket))onInterfaceAction("furniture/"+placed)}}
                    else if(animal!=null){
                        if(packets?.tapAnimal(animal.id)==true)requestFrame()
                    }else if(hit!=null)main.post{if(!closed&&pickGate.accepts(ticket)){
                        if(district?.scene?.shot in setOf(com.blockcolc.world.WorldInterfaceShot.OVERVIEW,com.blockcolc.world.WorldInterfaceShot.GALLERY) ||
                            district?.scene?.site==WorldInterfaceSite.STATISTICS && district.scene.shot==com.blockcolc.world.WorldInterfaceShot.STANDARD)
                            onInterfaceAction("building/tap/"+hit.id)
                        else generatedSelection?.invoke(generation,revision,presentation,hit.id)
                    }}
                }}
            }catch(_:java.util.concurrent.CancellationException){}catch(error:Exception){
                render.post{if(!closed&&pickGate.accepts(ticket)){pickFuture=null;android.util.Log.e("BlockcolcP3","Native pick failed",error)}}
            }
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun close() {
        check(Looper.myLooper() == main.looper) { "World views are closed by their UI owner" }
        if (closed) return
        closed = true
        deferredClockTap?.let(main::removeCallbacks)
        projectedInterface = emptyList()
        surface.holder.removeCallback(holderEvents)
        helper.detach()
        render.post {
            invalidatePicks(); pickWorker.shutdownNow()
            contourTask?.cancel(true); contourWorker.shutdownNow()
            pickIndex = NativeWorldPickIndex.EMPTY; orbitTargets = emptyList(); navigation = null
            val retirement = if (BuildConfig.NATIVE_DIAGNOSTICS) JSONObject().put("fixture", fixture).put("startedNs", System.nanoTime()).put("p1GatePassed", false) else null
            var failure: Throwable? = null
            fun step(work: () -> Unit) {
                try { work() } catch (error: Throwable) { if (failure == null) failure = error else failure!!.addSuppressed(error) }
            }
            try {
                active = false; openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
                step { Choreographer.getInstance().removeFrameCallback(this) }
                engine?.let { e ->
                    step { fences.cancelPresentation(e) }; step { fences.cancelProjection(e) }; step { fences.cancelInterior(e) }; pendingGeneratedFrame = null
                    packets?.let { p ->
                        step { retirement?.put("before", p.diagnostics()) }
                        step { p.close() }
                        step { e.flushAndWait() }
                        step { retirement?.put("after", p.diagnostics()) }
                    }; packets = null
                    step { frameQueue?.clear() }; frameQueue = null
                    swap?.let { s -> step { e.destroySwapChain(s) } }; swap = null
                    lightingRig.close(e, scene, ::step)
                    currentInterior = null
                    departingInterior = null
                    colorPipeline?.let { cp -> step { cp.close(); retirement?.put("colorPipelineRetired", cp.closed) } }; colorPipeline = null
                    step { view?.scene = null; view?.camera = null }
                    if (cameraEntity != 0) {
                        val ce = cameraEntity; cameraEntity = 0
                        step { e.destroyCameraComponent(ce) }; step { EntityManager.get().destroy(ce) }
                    }; camera = null
                    view?.let { v -> step { e.destroyView(v) } }; view = null
                    scene?.let { s -> step { e.destroyScene(s) } }; scene = null
                    renderer?.let { r -> step { e.destroyRenderer(r) } }; renderer = null
                    step { e.destroy(); retirement?.put("engineDestroyed", true) }
                }
                failure?.let { err ->
                    android.util.Log.w("BlockcolcWorld", "World retirement error", err)
                    retirement?.put("failure", err.javaClass.simpleName + ": " + err.message)
                }
            } catch (error: Throwable) {
                android.util.Log.w("BlockcolcWorld", "World retirement error", error)
                retirement?.put("failure", error.javaClass.simpleName + ": " + error.message)
            } finally {
                try {
                    if (BuildConfig.NATIVE_DIAGNOSTICS && !generatedMode) File(context.filesDir, "p1-retire-$fixture.json").writeText(retirement?.toString().orEmpty())
                } finally {
                    engine = null; thread.quitSafely()
                }
            }
        }
    }
}
