package com.blockcolc.preview.world

import android.content.Context
import android.os.Handler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.blockcolc.preview.resources.NativeResourceController
import com.blockcolc.preview.resources.NativeWorldResourcePreparation
import com.blockcolc.preview.resources.ResourceWorldSelection
import com.blockcolc.world.NativeInteriorBlocks
import com.blockcolc.world.NativeInteriorCompiler
import com.blockcolc.world.NativeInteriorItem
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeOrbitTarget
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.NativePacketSource
import com.blockcolc.world.NativePrecipitationGround
import com.blockcolc.world.filament.NativeWorldView
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Owns background preparation and view presentation of the indoor study scene. */
internal class StudyRoomCoordinator(
    context: Context,
    private val main: Handler,
    private val isClosed: () -> Boolean,
    private val currentView: () -> NativeWorldView?,
    private val currentSelection: () -> ResourceWorldSelection?,
    private val currentDimensions: () -> Pair<Int, Int>,
    private val onRoomChanged: () -> Unit = {},
) {
    private data class StudyInputs(
        val camera: NativeSceneCamera,
        val targets: List<NativeOrbitTarget>,
        val items: List<NativeInteriorItem>,
        val selection: ResourceWorldSelection?,
        val aspect: Double,
        val ground: NativePrecipitationGround?,
        val surroundings: NativePacketSource?,
    )

    var indoors: Boolean = false
        private set
    private var furniture: List<NativeInteriorItem> = emptyList()
    private var ground: NativePrecipitationGround? = null
    private var surroundings: NativePacketSource? = null
    var roomCamera: NativeSceneCamera? = null
        private set
    var roomTargets: List<NativeOrbitTarget> = emptyList()
        private set
    private val roomWorker = Executors.newSingleThreadExecutor { work -> Thread(work, "blockcolc-study-preparation") }
    private val roomCompiler by lazy { NativeInteriorCompiler() }
    private val roomResources = NativeWorldResourcePreparation(
        NativeResourceController.get(context.applicationContext),
        NativeInteriorBlocks.blockIds,
    )
    private var roomTask: Future<*>? = null
    private var roomEpoch: Long = 0L
    var roomScene: NativeInteriorScene? = null
        private set
    private var preparedStudy: Pair<StudyInputs, NativeInteriorScene>? = null
    var roomLoading by mutableStateOf(false)
        private set
    var roomError by mutableStateOf(false)
        private set

    fun setInterior(value: Boolean, items: List<NativeInteriorItem>) {
        if (isClosed() || (indoors == value && furniture == items)) return
        indoors = value
        furniture = items.toList()
        prepare()
    }

    fun onSceneCameraUpdated(
        camera: NativeSceneCamera,
        targets: List<NativeOrbitTarget>,
        ground: NativePrecipitationGround? = null,
        surroundings: NativePacketSource? = null,
    ) {
        val changed = roomCamera?.target != camera.target || roomTargets != targets ||
            this.ground?.texture?.identity != ground?.texture?.identity || this.surroundings !== surroundings
        this.ground = ground
        this.surroundings = surroundings
        roomCamera = camera
        roomTargets = targets
        if (indoors && changed) prepare()
    }

    fun onResourcesChanged() {
        preparedStudy = null
    }

    fun refreshIfIndoors() {
        if (indoors && roomCamera != null) prepare()
    }

    fun onViewportChanged() {
        if (indoors) prepare()
    }

    fun attachToView(next: NativeWorldView) {
        val activeRoom = roomScene
        if (activeRoom != null) {
            val ticket = roomEpoch
            next.interior(activeRoom, onPresented = {
                if (!isClosed() && roomEpoch == ticket && currentView() === next) roomLoading = false
            })
        } else if (!indoors) {
            roomLoading = false
        }
    }

    fun onInteriorError() {
        roomLoading = false
        roomError = true
    }

    fun clearLoading() {
        roomLoading = false
    }

    fun retry() {
        if (!isClosed()) prepare()
    }

    private fun prepare() {
        val ticket = ++roomEpoch
        roomTask?.cancel(true)
        roomTask = null
        roomError = false
        if (!indoors) {
            val previous = roomScene
            roomScene = null
            onRoomChanged()
            val current = currentView()
            if (previous != null && current != null) {
                roomLoading = true
                current.interior(null, onPresented = {
                    if (!isClosed() && roomEpoch == ticket && currentView() === current) roomLoading = false
                })
            } else {
                roomLoading = false
            }
            return
        }
        val camera = roomCamera ?: return
        val targets = roomTargets.toList()
        val items = furniture.toList()
        roomLoading = true
        val (width, projectionHeight) = currentDimensions()
        val roomAspect = if (width > 0 && projectionHeight > 0) width.toDouble() / projectionHeight else camera.aspect
        val inputs = StudyInputs(camera, targets, items, currentSelection(), roomAspect, ground, surroundings)
        fun adopt(candidate: NativeInteriorScene) {
            if (isClosed() || !indoors || roomEpoch != ticket) return
            preparedStudy = inputs to candidate
            roomScene = candidate
            onRoomChanged()
            val current = currentView() ?: return
            current.interior(candidate, onPresented = {
                if (!isClosed() && roomEpoch == ticket && currentView() === current) roomLoading = false
            })
        }
        val retained = preparedStudy
        if (retained?.first == inputs) {
            adopt(retained.second)
            return
        }
        roomTask = roomWorker.submit {
            runCatching {
                val cancelled = { Thread.currentThread().isInterrupted }
                roomCompiler.onLandscape(inputs.ground, inputs.surroundings).prepare(
                    camera, targets, items, roomResources.prepare(inputs.selection, cancelled), cancelled, aspect = roomAspect,
                )
            }.onSuccess { candidate ->
                main.post { adopt(candidate) }
            }.onFailure { failure ->
                main.post {
                    if (!isClosed() && roomEpoch == ticket) {
                        roomLoading = false
                        roomError = true
                        android.util.Log.w("BlockcolcWorld", "Study preparation failed", failure)
                    }
                }
            }
        }
    }

    fun close() {
        roomEpoch++
        roomTask?.cancel(true)
        roomWorker.execute { roomResources.close() }
        roomWorker.shutdown()
        roomScene = null
    }
}
