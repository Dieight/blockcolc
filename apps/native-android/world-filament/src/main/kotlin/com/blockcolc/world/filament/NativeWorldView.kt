package com.blockcolc.world.filament

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import android.widget.FrameLayout
import com.blockcolc.world.CameraFrame
import com.blockcolc.world.NativeConstructionArrival
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeHousePicks
import com.blockcolc.world.generation.BlockPoint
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
    private val onHousePicked: ((Long, NativeHousePicks, Int, BlockPoint, Float?, Float?) -> Unit)? = null,
    private val onEmptyWorldTap: (() -> Unit)? = null,
    private val onAnimalTapped: ((Int) -> Unit)? = null,
    private val fixedGeneratedCamera: Boolean = false,
    private val optimizeRendering: Boolean = false,
    private val onCameraMoved: (() -> Unit)? = null,
    private val onWorldTap: (() -> Unit)? = null,
    measuredWidth: Int = 720,
    measuredHeight: Int = 960,
    private val status: (String) -> Unit,
) : FrameLayout(context), Choreographer.FrameCallback {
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
            onHousePicked: ((Long, NativeHousePicks, Int, BlockPoint, Float?, Float?) -> Unit)? = null,
            onEmptyWorldTap: (() -> Unit)? = null,
            onAnimalTapped: ((Int) -> Unit)? = null,
            measuredWidth: Int = 720,
            measuredHeight: Int = 960,
        ) = NativeWorldView(
            context = context, fixture = "native-generated", projectionOnly = false, cullingEnabled = true, surfaceEffects = true, shadowsEnabled = true, colorProbe = false,
            surfaceOptics = true, nightReflections = true, fogEnabled = true, runtimeEnabled = true, weatherOnly = false, animalOnly = false, animalProbe = null, benchmarkRun = null,
            skyProbe = false, moonProbe = false, generatedInput = input, generatedFrame = onFrame, generatedSelection = onSelection, fixedGeneratedCamera = fixedCamera,
            optimizeRendering = optimizeRendering, onCameraMoved = onCameraMoved, onWorldTap = onWorldTap,
            onHousePicked = onHousePicked, onEmptyWorldTap = onEmptyWorldTap, onAnimalTapped = onAnimalTapped, measuredWidth = measuredWidth, measuredHeight = measuredHeight, status = status,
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
    private val surface = SurfaceView(context)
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
    private var cameraInput = CameraInput.NONE
    private var cameraEntity = 0
    @Volatile private var active = false
    private var failed = false
    @Volatile private var closed = false
    private var submitted = false
    private var frameRequested = false
    private val clock = WorldRuntimeClock()
    private var lastDrawNs = 0L
    private var cameraDirty = true
    private var sceneSyncDirty = true
    private var weatherWasCoarse = false
    private var flyHandoffPending = false
    private var settlementBand = 0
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
    private var pickIndex = NativeWorldPickIndex.EMPTY
    private var housePicks = NativeHousePicks.EMPTY
    @Volatile private var plannerMode = false
    @Volatile private var plannerPanMode = false
    @Volatile private var plannerHeightSampler: ((Double, Double) -> Double?)? = null
    private var plannerGroundY = 0.5
    private var onPlannerTap: ((Int, Int, String?) -> Unit)? = null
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
    // The Compose owner has measured the fillMaxSize AndroidView already.
    // Keep UiHelper authoritative for physical projection and later resizes.
    private var viewportWidth = measuredWidth.coerceIn(1, 4096)
    private var viewportHeight = measuredHeight.coerceIn(1, 4096)
    private var physicalViewportReady = false
    private var frame = CameraFrame(.1, 10000.0, 360.0)
    private var presentationHeight = 0
    private var presentationTop = 0
    private val openingWarmup = OpeningWarmup()
    private var openingPlaying = false
    private var openingFinished: (() -> Unit)? = null
    private var orthographicEyeOffset = 0.0
    private var visibleBottom: Int? = null
    private var postProcessBottom: Int? = null
    private var sceneRegion: SceneClip? = null
    private val limitHiddenRows = optimizeRendering && generatedMode

    private fun platformMotionAllowed() = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 26) android.animation.ValueAnimator.areAnimatorsEnabled()
        else android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(false)

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        focused = hasWindowFocus
    }

    private fun markCameraDirty() {
        cameraDirty = true
        sceneSyncDirty = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        visibleRegion(visibleBottom)
        if (h > 0) render.post { logicalHeight = h.toDouble() / resources.displayMetrics.density; markCameraDirty(); requestFrame() }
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

    fun prepareOpening(id: String?) {
        render.post {
            if (!closed && !failed) {
                navigation?.prepareOpening(id, !platformMotionAllowed(), awaitPresentation = true)
                project()
                markCameraDirty()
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
                markCameraDirty()
                requestFrame()
            } else {
                main.post(onFinished)
            }
        }
        if (!posted) main.post(onFinished)
    }

    private var listener: ((Double,Double,Double,Double,Boolean)->Unit)? = null
    private var listenerQueued = false
    private var trackedAnchor: BlockPoint? = null
    private var onTrackedAnchorProjected: ((Float?, Float?) -> Unit)? = null
    private var lastAnchorVisible = false
    private var lastAnchorX = Float.NaN
    private var lastAnchorY = Float.NaN

    fun trackWorldAnchor(point: BlockPoint?, onProjected: ((Float?, Float?) -> Unit)?) {
        render.post {
            if (closed) return@post
            trackedAnchor = point
            onTrackedAnchorProjected = onProjected
            lastAnchorVisible = false
            lastAnchorX = Float.NaN
            lastAnchorY = Float.NaN
            emitTrackedAnchor(viewportWidth, viewportHeight, force = true)
        }
    }

    private fun emitTrackedAnchor(width: Int, height: Int, force: Boolean = false) {
        val callback = onTrackedAnchorProjected ?: return
        val point = trackedAnchor ?: return
        val nav = navigation ?: return
        val window = NativeViewportWindow.clamped(height, presentationTop, if (presentationHeight > 0) presentationHeight else height)
        if (width <= 0 || window.height <= 0) return
        val xy = if (nav.indoors) null else nav.screen(point, width, window.height)
        val nx = xy?.first?.toFloat()
        val ny = xy?.second?.plus(presentationTop)?.toFloat()
        val visible = nx != null && ny != null && nx.isFinite() && ny.isFinite()
        val changed = force || visible != lastAnchorVisible ||
            (visible && (abs(nx!! - lastAnchorX) >= 0.75f || abs(ny!! - lastAnchorY) >= 0.75f))
        if (!changed) return
        lastAnchorVisible = visible
        lastAnchorX = nx ?: Float.NaN
        lastAnchorY = ny ?: Float.NaN
        main.post { if (!closed) callback(if (visible) nx else null, if (visible) ny else null) }
    }
    private fun queueListener() {
        if (listener == null || listenerQueued || closed) return
        listenerQueued = true
        render.postDelayed({
            listenerQueued = false
            if (!closed) listener?.invoke(target[0],target[2],radius,azimuth,navigation?.indoors==true)
        }, 96L)
    }
    fun sceneListener(value: ((Double,Double,Double,Double,Boolean)->Unit)?) {
        render.post { if (!closed) { listener=value;queueListener() } }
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
        // Anchor a shorter offscreen viewport at the origin. Keep the same
        // projected pixel coordinates when measured from its top edge.
        val clip = sceneRegion
        camera?.setScaling(1.0, clip?.scale(window.scaleY) ?: window.scaleY)
        camera?.setShift(0.0, clip?.shift(window.shiftY) ?: window.shiftY)
        packets?.projectFog(navigation?.atmosphericDistance ?: radius, orthographicEyeOffset)
        emitTrackedAnchor(width, height)
        queueListener()
    }

    @Volatile var lastFailureCode: String? = null
        private set

    private fun recordFailure(defaultCode: String, error: Throwable? = null) {
        var current = error
        while (current != null) {
            if (current is OutOfMemoryError) {
                lastFailureCode = "GPU_OOM"
                return
            }
            current = current.cause
        }
        lastFailureCode = defaultCode
    }

    private fun report(value: String) {
        main.post { status(value) }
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
        if (fixture == "native-blueprint-preview") surface.setZOrderMediaOverlay(true)
        addView(surface, LayoutParams(-1, -1))
        render.post {
            if (closed) return@post
            try {
                initialize()
            } catch (error: Throwable) {
                failed = true
                recordFailure("GPU_INIT_FAILED", error)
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
                        recordFailure("GPU_SURFACE_FAILED", error)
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
                        markCameraDirty()
                        requestFrame()
                    } catch (error: Throwable) {
                        failed = true
                        recordFailure("GPU_SURFACE_FAILED", error)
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
                        cameraInput = CameraInput.NONE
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
                recordFailure("GPU_SURFACE_FAILED", error)
                android.util.Log.e("BlockcolcP3", "Surface retirement failed", error)
                report("NATIVE_UPDATE_ERROR")
                return
            }
        }
        nativeWindowRetirements++
        longestWindowRetirementNs = max(longestWindowRetirementNs, System.nanoTime() - started)
    }

    private fun createRenderingEngine(): Engine {
        // API 23 and devices that do not advertise Vulkan 1.1 retain the established GL path.
        val vulkan11 = (1 shl 22) or (1 shl 12)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, vulkan11)
        ) {
            try {
                // Filament 1.56 defaults to a 3 MiB driver command ring. A
                // dense scene replacement can also emit >3 MiB in its first
                // render pass, even after bounded mesh uploads. Reserve room
                // for that pass and the preceding chunk; keep GL unchanged.
                val config = Engine.Config().apply {
                    commandBufferSizeMB = 8
                    minCommandBufferSizeMB = 4
                }
                return Engine.Builder().backend(Engine.Backend.VULKAN).config(config).build()
            } catch (error: IllegalStateException) {
                // Filament reports Engine creation failure as IllegalStateException.
                Log.w("BlockcolcP3", "Vulkan engine creation failed; using OpenGL", error)
            }
        }
        return Engine.create(Engine.Backend.OPENGL)
    }

    private fun initialize() {
        val e = createRenderingEngine(); engine = e
        val r = e.createRenderer(); renderer = r
        val s = e.createScene(); scene = s
        val v = e.createView(); view = v; settlementBand = 0
        cameraEntity = EntityManager.get().create()
        val c = e.createCamera(cameraEntity); camera = c
        c.setExposure(1f); v.camera = c; v.scene = s; v.setSampleCount(1)
        v.antiAliasing = com.google.android.filament.View.AntiAliasing.NONE
        v.dithering = com.google.android.filament.View.Dithering.NONE
        val generated = pendingGenerated
        val p = PacketRenderer(e, s, context.assets, cullingEnabled, surfaceEffects, surfaceOptics, nightReflections, fogEnabled, initialCloudSeconds = clock.cloudSeconds, initialWeatherElapsedMs = clock.weatherElapsedMs.toFloat(), environmentView = view)
        packets = p
        p.batchSettlements = limitHiddenRows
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
        colorPipeline = NativeColorPipeline(e, context.assets, v, c, lighting.exposure, colorProbe, post,
            resources.displayMetrics.density, viewportWidth, viewportHeight, desiredGlassRegions)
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
            scenePlayback?.let { interrupted ->
                if (input.presentationIdentity == interrupted.input.presentationIdentity) return@post
                clearScenePlayback()
                if (interrupted.input.generation == input.generation &&
                    interrupted.input.revision < input.revision && interrupted.input.presentationIdentity != generatedPresentation
                ) adoptGenerated(interrupted.input, interrupted.resetCamera, false, present = false)
            }
            val sameWorld = input.generation == generatedGeneration && input.camera.paper == (navigation?.orthographic == true)
            if (sameWorld && active && currentInterior == null && !colorProbe && platformMotionAllowed()) {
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
                    if (changed.isNotEmpty()) {
                        val updates = old.coupledOwners(changed, input.sources)
                        val tickets = updates.associate { it.owner to checkNotNull(old.ownerToken(it.owner)) }
                        check(old.replaceGeneratedMany(updates, tickets, animals = input.animals).accepted)
                    }
                } catch (error: Throwable) {
                    try { adoptGeneratedEnvironment(old, previous.uniforms, previous.camera) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                    throw error
                }
            } else {
                val e = checkNotNull(engine); val s = checkNotNull(scene)
                val next = PacketRenderer(e, s, context.assets, cullingEnabled, surfaceEffects, surfaceOptics, nightReflections, fogEnabled, initialCloudSeconds = clock.cloudSeconds, initialWeatherElapsedMs = clock.weatherElapsedMs.toFloat(), environmentView = view)
                val previousShadows = lightingRig.directionalShadows
                val wantsCache = cacheDirectionalShadows(input)
                if (wantsCache && previousShadows == null) stagedShadows = DirectionalShadowCache.create(e)
                val nextShadows = if (wantsCache) previousShadows ?: stagedShadows else null
                next.directionalShadows = nextShadows
                next.batchSettlements = limitHiddenRows
                try {
                    next.loadGenerated(input, replacingScene = true)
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
            currentInterior?.takeIf { !local || changed.any { it.owner == PacketOwners.INTERIOR } }?.let { room ->
                val active = checkNotNull(packets)
                val token = active.ownerToken(PacketOwners.INTERIOR)
                if (token != null) check(active.replaceGenerated(room.source, token).accepted)
                navigation?.interior(room.pose)
            }
            invalidatePicks()
            pickIndex = input.picking; orbitTargets = input.orbitTargets
            housePicks = NativeHousePicks.EMPTY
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
            markCameraDirty(); requestFrame()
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
            recordFailure("GPU_UPDATE_FAILED", error)
            android.util.Log.e("BlockcolcP3", "Generated scene adoption failed", error)
            report("NATIVE_UPDATE_ERROR")
            return false
        }
    }

    /** Render-thread only camera commands, independent of scene generation. */
    private fun syncRasterSize() {
        colorPipeline?.let { packets?.resize(it.sceneWidth, it.sceneHeight) }
    }

    fun navigate(id: String?, reset: Boolean = false, animate: Boolean = false) {
        render.post {
            if (closed || failed || !generatedMode) return@post
            val orbit = navigation ?: return@post
            invalidatePicks()
            if (!orbit.indoors) {
                val ok = if (animate && !reset) orbit.flyTo(id, !platformMotionAllowed()) else orbit.focus(id)
                if (!ok) return@post
            }
            if (reset) orbit.resetView()
            project(); markCameraDirty(); requestFrame()
        }
    }

    fun turnPreview(deltaRadians: Double) {
        render.post {
            if (closed || failed || !generatedMode) return@post
            moveCamera { turnAzimuth(deltaRadians) }
        }
    }

    /** A refresh may finish after a camera/scene switch. Never send houses
     * prepared on the old coast to a newly adopted scene. */
    fun neighbours(presentation:Long,source:NativePacketSource,colliders:List<com.blockcolc.world.AnimalSolid>,
                   picks: NativeHousePicks = NativeHousePicks.EMPTY) {
        require(source.owner==PacketOwners.NEIGHBOURS)
        render.post {
            if(closed || failed || !generatedMode || generatedPresentation!=presentation)return@post
            val renderer=packets?:return@post
            val token=renderer.ownerToken(PacketOwners.NEIGHBOURS)?:return@post
            try {
                if(renderer.replaceNeighbours(source,token,colliders).accepted){
                    invalidatePicks()
                    housePicks = picks
                    requestFrame()
                }
            }catch(_:Exception){android.util.Log.w("Blockcolc","Settlement lights update deferred")}
        }
    }

    fun plannerOverlay(presentation: Long, source: NativePacketSource) {
        require(source.owner == PacketOwners.PLANNER)
        render.post {
            if (closed || failed || !generatedMode || generatedPresentation != presentation) return@post
            val renderer = packets ?: return@post
            val token = renderer.ownerToken(PacketOwners.PLANNER) ?: return@post
            try {
                if (renderer.replacePlanner(source, token).accepted) requestFrame()
            } catch (_: Exception) {
                android.util.Log.w("Blockcolc", "Planner overlay update deferred")
            }
        }
    }

    fun setPlannerHeightSampler(sampler: ((Double, Double) -> Double?)?) {
        plannerHeightSampler = sampler
    }

    fun focusPlannerPoint(x: Double, z: Double, y: Double? = null) {
        render.post {
            if (closed || failed || !generatedMode || !plannerMode) return@post
            navigation?.focusPlannerPoint(x, z, y ?: target[1], !platformMotionAllowed())
            invalidatePicks()
            project()
            markCameraDirty()
            requestFrame()
        }
    }

    fun setPlannerMode(
        enabled: Boolean,
        panMode: Boolean = false,
        groundY: Double = 0.5,
        onTap: ((Int, Int, String?) -> Unit)? = null,
    ) {
        plannerPanMode = panMode
        render.post {
            if (closed || failed || !generatedMode) return@post
            val toggled = plannerMode != enabled
            plannerMode = enabled
            plannerGroundY = groundY
            onPlannerTap = if (enabled) onTap else null
            if (toggled) {
                navigation?.setPlannerOverview(enabled, !platformMotionAllowed())
                invalidatePicks()
                project()
                markCameraDirty()
                requestFrame()
            }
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
                stagedLamp = input?.let { lightingRig.prepareInteriorLamp(e, it) } ?: 0
                check(active.replaceGenerated(input?.source ?: NativeInteriorCompiler.empty(), token).accepted)
                if (stagedLamp != 0) s.addEntity(stagedLamp)
                lightingRig.retireInteriorLamp(e, s, lightingRig.interiorLamp)
                lightingRig.interiorLamp = stagedLamp; stagedLamp = 0
                currentInterior = input
                navigation?.interior(input?.pose)
                if (reset) navigation?.resetView()
                invalidatePicks(); project()
                if (cameraChanged && (lightingRig.directionalShadows == null || generatedPost?.bloom != true)) {
                    lightingRig.sourceLighting?.let { lightingRig.install(e, s, it, active.hasSkyBackdrop, shadowsEnabled, sceneDistance(), generatedPost?.direct == true) }
                }
                fences.armInteriorPresentation(onPresented)
                markCameraDirty(); requestFrame()
            } catch (error: Throwable) {
                lightingRig.retireInteriorLamp(e, s, stagedLamp)
                recordFailure("GPU_INTERIOR_FAILED", error)
                android.util.Log.e("BlockcolcWorld", "Study update failed", error)
                report("NATIVE_INTERIOR_ERROR")
            }
        }
    }

    /** Lightweight display preference, independent of generation and time. */
    fun glassRegions(value: List<com.blockcolc.world.NativeGlassRegion>) {
        render.post {
            if (closed || failed) return@post
            try { desiredGlassRegions = value.toList(); colorPipeline?.glassRegions(desiredGlassRegions); requestFrame() }
            catch (error: Throwable) {
                recordFailure("GPU_GLASS_FAILED", error)
                android.util.Log.e("BlockcolcWorld", "Glass composition failed", error)
                report("NATIVE_GLASS_ERROR")
            }
        }
    }

    /** Lightweight display preference, independent of generation and time. */
    fun worldColor(value: SourceWorldColor) {
        render.post {
            if (closed || failed) return@post
            try { colorPipeline?.worldColor(value); generatedPost = generatedPost?.copy(worldColor = value); requestFrame() }
            catch (error: Throwable) {
                recordFailure("GPU_UPDATE_FAILED", error)
                android.util.Log.e("BlockcolcP3", "Native world color adoption failed", error)
                report("NATIVE_UPDATE_ERROR")
            }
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
                val previous = adoptGeneratedEnvironment(current, environment)
                try {
                    if (changed.isNotEmpty()) {
                        check(current.replaceGeneratedMany(changed, changed.associate { it.owner to checkNotNull(current.ownerToken(it.owner)) }).accepted)
                        generatedOwners = generatedOwners + changed.associate { it.owner to it.ownerIdentity }
                        if (changed.any { it.owner == PacketOwners.PRECIPITATION }) markCameraDirty()
                    }
                } catch (error: Throwable) {
                    try { adoptGeneratedEnvironment(current, previous.uniforms, previous.camera) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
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
                .put("cameraInMotion", navigation?.transitionActive == true)
                .put("constructionContactFrames", constructionContactFrames)
            if (BuildConfig.NATIVE_DIAGNOSTICS && housePicks !== NativeHousePicks.EMPTY) {
                val height = presentationHeight.takeIf { it > 0 } ?: viewportHeight
                if (viewportWidth > 0 && height > 0) value.put("houseTargets",
                    org.json.JSONArray(packets?.housePickPoints().orEmpty().map { point ->
                        val xy = navigation?.screen(point, viewportWidth, height)
                        JSONObject().put("x", xy?.first).put("y", xy?.second?.plus(presentationTop))
                    }))
            }
            main.post { result(appendViewHierarchyDiagnostics(value, this, surface, helper, presentationHeight, presentationTop)) }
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
                recordFailure("GPU_UPDATE_FAILED", error)
                android.util.Log.e("BlockcolcP2", "Construction world update failed", error)
                report("NATIVE_UPDATE_ERROR")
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
                project(); markCameraDirty(); requestFrame()
            }
        }
    }

    fun visibleRegion(bottom: Int?) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (closed) return
        visibleBottom = bottom
        if (width <= 0 || height <= 0) return
        val crop = bottom?.let { android.graphics.Rect(0, 0, width, it.coerceIn(0, height)) }
        if (clipBounds != crop) {
            clipBounds = crop
            surface.clipBounds = crop
            if (limitHiddenRows) render.post {
                if (closed || failed) return@post
                postProcessBottom = crop?.bottom
                markCameraDirty()
                requestFrame()
            }
        }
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
            invalidatePicks()
            fences.cancelAllOnPause(engine)
            active = false; cameraInput = CameraInput.NONE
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
            if (frameQueue?.hasSpace() == false) { requestFrame(); return }
            val normalView = navigation?.orthographic != true && currentInterior == null
            colorPipeline?.visibleRegion(if (normalView) postProcessBottom else null)
            val clip = colorPipeline?.sceneClip
            if (sceneRegion != clip) {
                sceneRegion = clip
                markCameraDirty()
            }
            val wasTransitionActive = navigation?.transitionActive == true
            if (wasTransitionActive && navigation?.advanceOpening(timestamp) == true) {
                markCameraDirty()
                if (navigation?.transitionActive != true) flyHandoffPending = true
            }
            val animated = (runtimeEnabled && stormMotionAllowed && packets?.hasAnimation == true || scenePlayback != null) && !colorProbe
            val measure = if (BuildConfig.NATIVE_DIAGNOSTICS) orbit else null
            if (measure != null && !measure.completed) { azimuth = orbitStart - measure.angle(System.nanoTime()); markCameraDirty() }
            val paper = navigation?.orthographic == true
            if (animated && !cameraDirty && !weatherWasCoarse && timestamp - lastDrawNs < (if (paper) 41_000_000L else 32_000_000L)) { requestFrame(); return }
            advanceScenePlayback(timestamp)
            val cached = lightingRig.prepareDirectionalShadows(e, currentInterior != null, generatedPost?.bloom == true)
            val transitionInFlight = navigation?.transitionActive == true
            // Keep opening glide, building fly-to transitions, and direct manipulation on the bounded queue.
            val moving = (cached && cameraInput != CameraInput.NONE) ||
                (openingPlaying && limitHiddenRows && normalView) ||
                (cached && (transitionInFlight || flyHandoffPending) && normalView)
            if (moving && frameQueue == null) frameQueue = WorldFrameQueue(e)
            if (animalProbe != null && runtimeEnabled) {
                val point = packets!!.animalCenter(animalProbe)
                if ((0..2).any { target[it] != point[it] }) { for (i in 0..2) target[i] = point[i]; markCameraDirty() }
            }
            val visibleWindow = NativeViewportWindow.clamped(viewportHeight, presentationTop, if (presentationHeight > 0) presentationHeight else viewportHeight)
            val visibleAspect = viewportWidth.toDouble() / visibleWindow.height
            val visibleLogicalHeight = if (viewportHeight > 0) logicalHeight * (visibleWindow.height.toDouble() / viewportHeight) else logicalHeight
            val coarseWeather = cameraInput != CameraInput.NONE || transitionInFlight
            // Update projection from navigation before computing eye coordinates so
            // selectLod, updateWeather, advanceAnimals, and lookAt all see the same frame.
            val needsSceneSync = sceneSyncDirty
            if (needsSceneSync) {
                project()
                sceneSyncDirty = false
            }
            val cosPitch = cos(pitch)
            val sinAz = sin(azimuth)
            val cosAz = cos(azimuth)
            val eyeX = target[0] + radius * cosPitch * sinAz
            val eyeY = target[1] + radius * sin(pitch)
            val eyeZ = target[2] + radius * cosPitch * cosAz
            // Apply MaterialInstance uniform updates (motionData) before beginFrame():
            // Filament 1.56.0 Vulkan can drop MAT4 updates made inside beginFrame()..render().
            // Only re-run scene sync when the camera actually changed or coarse weather settles.
            if (needsSceneSync || (weatherWasCoarse && !coarseWeather)) {
                val eye = doubleArrayOf(eyeX, eyeY, eyeZ)
                if (needsSceneSync) packets?.selectLod(eye, target, fov, logicalHeight)
                packets?.updateWeather(eye, target, fov, visibleAspect, frame.near, frame.far, visibleLogicalHeight, coarse = coarseWeather)
                weatherWasCoarse = coarseWeather
            }
            val accepted = r.beginFrame(chain, timestamp)
            if (accepted || (moving && frameQueue?.canContinueMotion == true &&
                    cameraInput.allowOverride(normalView, openingPlaying, transitionInFlight || flyHandoffPending))) {
                val nightActive = !generatedMode || packets?.hasNightAnimation == true
                if (animated && clock.advance(timestamp, nightActive)) {
                    packets?.setRuntime(
                        if (weatherOnly || animalOnly) 0f else clock.seconds,
                        !weatherOnly && !animalOnly && nightActive,
                        if (weatherOnly || animalOnly) 0f else clock.cloudSeconds,
                        if (animalOnly) 0f else clock.weatherElapsedMs.toFloat(),
                        if (weatherOnly || animalOnly) 0f else clock.cascadeSeconds,
                        if (weatherOnly || animalOnly) 0f else clock.weatherElapsedMs.toFloat(),
                        runtimeEnabled && stormMotionAllowed && !weatherOnly && !animalOnly,
                        waitForCamera = limitHiddenRows && cameraDirty,
                    )
                }
                packets?.advanceAnimals(
                    timestamp,
                    doubleArrayOf(eyeX, eyeY, eyeZ),
                    target, fov, visibleAspect,
                    if (paper) .1 - orthographicEyeOffset else frame.near,
                    frame.far, runtimeEnabled && stormMotionAllowed && !weatherOnly && !colorProbe, paper,
                    planningBudgetNs = if (cameraInput != CameraInput.NONE || transitionInFlight) 350_000L else 2_000_000L,
                )
                packets?.updateLightning(clock.weatherElapsedMs, sceneDistance(), fov, visibleLogicalHeight, runtimeEnabled && stormMotionAllowed && !weatherOnly && !animalOnly && !colorProbe)
                val viewRadius = radius + orthographicEyeOffset
                val horizontal = viewRadius * cosPitch
                c.lookAt(target[0] + horizontal * sinAz, target[1] + viewRadius * sin(pitch), target[2] + horizontal * cosAz, target[0], target[1], target[2], 0.0, 1.0, 0.0)
                packets?.moveSky(target[0] + horizontal * sinAz, target[1] + viewRadius * sin(pitch), target[2] + horizontal * cosAz, frame.skyRadius)
                // Only the active generation may publish to the world view.
                packets?.publishFrameEnvironment()
                if (limitHiddenRows) {
                    val band = packets?.panoramaBand(cached, target,
                        radius, fov, visibleAspect, frame.near, frame.far,
                        opening = (openingPlaying && navigation?.openingActive == true || transitionInFlight) && cameraInput == CameraInput.NONE,
                        indoors = currentInterior != null,
                    ) ?: SettlementDraws.NEAR
                    if (settlementBand != band) {
                        v.setVisibleLayers(SettlementDraws.BANDS, band)
                        settlementBand = band
                    }
                }
                lightingRig.directionalShadows?.draw(r)
                colorPipeline?.draw(r) ?: r.render(v); r.endFrame()
                val stage = scenePlayback?.stage
                if (stage == SceneMotion.CONTACT && scenePlayback?.contactFrame == null) scenePlayback?.contactFrame = timestamp
                if (BuildConfig.NATIVE_DIAGNOSTICS) {
                    if (stage == SceneMotion.FALLING || stage == SceneMotion.CONTACT) constructionFrames++
                    if (stage == SceneMotion.CONTACT) constructionContactFrames++
                }
                if (cached || moving) frameQueue?.submitted()
                cameraDirty = false; cameraInput = CameraInput.NONE; flyHandoffPending = false; lastDrawNs = timestamp
                if (openingPlaying && navigation?.openingActive != true) {
                    openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
                }
                if (fences.pendingInteriorFrame) {
                    fences.pendingInteriorFrame = false
                    fences.awaitInterior(
                        e, surfaceTicket, fences.interiorSequence,
                        isClosed = { closed }, isFailed = { failed }, isActive = { active },
                        isSurfaceCurrent = { surfaceLease.frameTicket() == it },
                        requestFrame = ::requestFrame,
                        onError = { timedOut ->
                            recordFailure(if (timedOut) "GPU_FENCE_TIMEOUT" else "GPU_INTERIOR_FAILED")
                            report("NATIVE_INTERIOR_ERROR")
                        },
                    )
                }
                if (fences.canAwaitProjection(viewportWidth)) {
                    fences.pendingProjectionFrame = false
                    fences.awaitProjection(
                        e, surfaceTicket,
                        isActiveAndHealthy = { active && !failed },
                        isNotClosedOnSurface = { !closed && surfaceLease.frameTicket() == it },
                        onError = { timedOut ->
                            recordFailure(if (timedOut) "GPU_FENCE_TIMEOUT" else "GPU_FENCE_FAILED")
                            report("NATIVE_UPDATE_ERROR")
                        },
                    )
                }
                if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) {
                    generatedSubmittedFrames++
                    pendingGeneratedFrame?.let { identity ->
                        // Prime the swap chain at the same wide pose. Authorize the
                        // reveal only through the existing GPU fence + UI receipt.
                        if (navigation?.openingPrepared == true && !openingWarmup.submitted(identity.third, surfaceTicket)) {
                            cameraDirty = true
                            requestFrame()
                            return@let
                        }
                        if (BuildConfig.NATIVE_DIAGNOSTICS) generatedSubmittedNs = System.nanoTime()
                        pendingGeneratedFrame = null
                        fences.awaitGenerated(
                            e, identity, surfaceTicket,
                            isDisplayCurrent = { !closed && identity.third == generatedPresentation && surfaceLease.frameTicket() == surfaceTicket },
                            isFailed = { failed },
                            onPresented = { g, rev, pres -> generatedFrame?.invoke(g, rev, pres) },
                            onError = { timedOut ->
                                recordFailure(if (timedOut) "GPU_FENCE_TIMEOUT" else "GPU_FENCE_FAILED")
                                report("NATIVE_UPDATE_ERROR")
                            },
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
            if (animated || navigation?.transitionActive == true) requestFrame()
            if (measure != null && !measure.completed) requestFrame()
        } catch (error: Throwable) {
            android.util.Log.e("BlockcolcWorld", "World frame failed", error)
            if (BuildConfig.NATIVE_DIAGNOSTICS) NativeWorldFailureEvidence.capture(error)
            openingPlaying = false; openingFinished?.let { main.post(it) }; openingFinished = null
            recordFailure("GPU_FRAME_FAILED", error)
            failed = true; report("ERROR: " + error.javaClass.simpleName + ": " + error.message)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) {
            return touchController.onGeneratedTouch(
                event = event,
                density = resources.displayMetrics.density.toDouble(),
                visibleBottom = visibleBottom,
                requestDisallowIntercept = { parent?.requestDisallowInterceptTouchEvent(it) },
                onResetGestureFlag = { if (optimizeRendering) render.post { cameraInput = CameraInput.NONE } },
                onCameraMoved = { onCameraMoved?.invoke() },
                onPinch = { before, current, delta -> render.post { moveCamera { pinch(before, current, delta) } } },
                onDrag = { dx, dy -> render.post {
                    if (plannerMode && plannerPanMode) moveCamera { panGround(dx, dy) }
                    else moveCamera(CameraInput.ORBIT) { drag(dx, dy) }
                } },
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

    private inline fun moveCamera(input: CameraInput = CameraInput.DIRECT, action: NativeWorldNavigation.() -> Unit) {
        if (closed || failed) return
        val current = navigation ?: return
        if (current.transitionActive) flyHandoffPending = true
        current.action()
        cameraInput = input
        invalidatePicks(); markCameraDirty(); requestFrame()
    }

    private fun invalidatePicks() {
        pickGate.invalidate()
        pickFuture?.cancel(true)
        pickFuture = null
    }

    private fun queryPick(x: Double, y: Double) {
        // Pick bounds belong to the static target, never to a flying cell.
        if (navigation?.indoors == true || scenePlayback != null) return
        val orbit = navigation ?: return
        invalidatePicks()
        val ticket = pickGate.issue()
        val window = NativeViewportWindow.clamped(viewportHeight, presentationTop, if (presentationHeight > 0) presentationHeight else viewportHeight)
        val ray = orbit.ray(x, window.localY(y), viewportWidth, window.height)
        if (plannerMode) {
            val tapCallback = onPlannerTap
            val index = pickIndex
            val sampler = plannerHeightSampler
            val fallbackY = plannerGroundY
            pickFuture = pickWorker.submit {
                try {
                    val hit = index.pick(ray)
                    val ground = if (sampler != null) {
                        NativeWorldNavigation.intersectTerrainRay(ray, sampler, fallbackY)
                    } else {
                        NativeWorldNavigation.intersectGroundRay(ray, fallbackY)
                    }
                    render.post {
                        if (!closed && active && !failed && pickGate.accepts(ticket)) {
                            pickFuture = null
                            if (ground != null || hit != null) {
                                val gx = (ground?.x ?: 0.0).roundToInt().coerceIn(-112, 112)
                                val gz = (ground?.z ?: 0.0).roundToInt().coerceIn(-112, 112)
                                main.post { if (!closed && pickGate.accepts(ticket)) tapCallback?.invoke(gx, gz, hit?.id) }
                            }
                        }
                    }
                } catch (_: java.util.concurrent.CancellationException) {
                } catch (error: Exception) {
                    render.post { if (!closed && pickGate.accepts(ticket)) { pickFuture = null; android.util.Log.e("BlockcolcP3", "Planner pick failed", error) } }
                }
            }
            return
        }
        val index = pickIndex; val animals = packets?.animalPickSnapshot()
        val houses = housePicks
        val generation = generatedGeneration; val revision = generatedRevision; val presentation = generatedPresentation
        pickFuture = pickWorker.submit {
            val start = System.nanoTime()
            try {
                val animal = animals?.pick(ray, index)
                val hit = if (animal == null) index.pick(ray) else null
                val house = houses.pickHit(ray, index, animal?.distance ?: hit?.distance ?: Double.POSITIVE_INFINITY)
                val duration = (System.nanoTime() - start) / 1e6
                val worker = Thread.currentThread().name
                render.post {
                    if (!closed && active && !failed && pickGate.accepts(ticket)) {
                        pickFuture = null; lastPickMs = duration; lastPickThread = worker; pickCount++
                        lastPickId = if (house != null) "house:${house.slot}" else animal?.let { "animal:${it.id}" } ?: hit?.id
                        if (house != null) {
                            val projected = navigation?.screen(house.anchor, viewportWidth, window.height)
                            val sx = projected?.first?.toFloat()?.takeIf { it.isFinite() }
                            val sy = projected?.second?.plus(presentationTop)?.toFloat()?.takeIf { it.isFinite() }
                            main.post { if (!closed && pickGate.accepts(ticket)) onHousePicked?.invoke(presentation, houses, house.slot, house.anchor, sx, sy) }
                        } else {
                            if (animal != null && packets?.tapAnimal(animal.id) == true) {
                                requestFrame()
                                val tappedId = animal.id
                                main.post { if (!closed && pickGate.accepts(ticket)) onAnimalTapped?.invoke(tappedId) }
                            }
                            if (hit != null) {
                                main.post { if (!closed && pickGate.accepts(ticket)) generatedSelection?.invoke(generation, revision, presentation, hit.id) }
                            } else if (animal == null) {
                                main.post { if (!closed && pickGate.accepts(ticket)) onEmptyWorldTap?.invoke() }
                            }
                        }
                    }
                }
            } catch (_: java.util.concurrent.CancellationException) {
            } catch (error: Exception) {
                render.post { if (!closed && pickGate.accepts(ticket)) { pickFuture = null; android.util.Log.e("BlockcolcP3", "Native pick failed", error) } }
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
        closed = true; helper.detach()
        render.post {
            invalidatePicks(); pickWorker.shutdownNow()
            pickIndex = NativeWorldPickIndex.EMPTY; orbitTargets = emptyList(); navigation = null
            housePicks = NativeHousePicks.EMPTY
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
