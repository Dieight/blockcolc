package com.blockcolc.preview

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.blockcolc.world.filament.NativeWorldView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A test-side exception must get back to the instrumentation thread, never escape an app Looper callback. */
internal fun <T> ImmersivePageInstrumentation.worldUi(read: () -> T): T {
    var captured: Result<T>? = null
    runOnMainSync { captured = runCatching(read) }
    return checkNotNull(captured).getOrThrow()
}

internal fun projectedWorldObjects(test: ImmersivePageInstrumentation): List<PhysicalObject> = test.worldUi {
    val view = nativeWorld(test.activity.window.decorView) ?: return@worldUi emptyList()
    val origin = IntArray(2).also(view::getLocationOnScreen)
    view.interfaceTargets().map {
        PhysicalObject(it.id, it.action, it.text, it.x + origin[0], it.y + origin[1],
            it.left + origin[0], it.top + origin[1], it.right + origin[0], it.bottom + origin[1])
    }
}

internal class WorldVisualEvidence(private val test: ImmersivePageInstrumentation, private val group: String) {
    private val directory = File(test.targetContext.filesDir, "page-instrumentation").apply { mkdirs() }
    private val stills = JSONArray()
    private val journeys = JSONArray()
    private val facts = JSONArray()
    private val manifest = JSONObject().put("schema", 2).put("design", "user-buildings-floating-ink")
        .put("visualLanguage", "modern-white-glow").put("group", group).put("complete", false)
        .put("facts", facts)
        .put("stills", stills).put("transitions", journeys)
    private var ordinal = 0

    init {
        require(group.matches(Regex("[a-z0-9-]{1,56}")))
        persist()
    }

    private fun persist() {
        File(directory, "$group-world.json").writeText(manifest.toString(2))
    }

    private fun base(): String = "$group-" + (++ordinal).toString().padStart(3, '0')

    private fun save(image: Bitmap, name: String): String {
        File(directory, name).outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return name
    }

    private fun world(): NativeWorldView? = test.worldUi { nativeWorld(test.activity.window.decorView) }

    private fun copySurface(view: NativeWorldView, name: String): JSONObject {
        val ready = CountDownLatch(1)
        val location = IntArray(2)
        var ok = false
        lateinit var image: Bitmap
        test.worldUi {
            view.getLocationOnScreen(location)
            check(view.width > 0 && view.height > 0) { "Surface for $name has not been laid out" }
            image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            if (!view.copyBackdrop(image, Handler(Looper.getMainLooper())) { copied -> ok = copied; ready.countDown() }) {
                ready.countDown()
            }
        }
        try {
            check(ready.await(8, TimeUnit.SECONDS) && ok) { "Could not copy the actual world surface for $name" }
            val captured = SystemClock.elapsedRealtimeNanos()
            return JSONObject().put("file", save(image, name)).put("atNs", captured)
                .put("x", location[0]).put("y", location[1]).put("width", image.width).put("height", image.height)
        } finally { image.recycle() }
    }

    fun targets(): List<PhysicalObject> = projectedWorldObjects(test)

    fun worldInputReady(): Boolean = test.worldUi {
        nativeWorld(test.activity.window.decorView)?.accessibilityNodeProvider != null
    }

    fun targetFor(action: String): PhysicalObject? {
        val shown = targets()
        return shown.find { it.id == action && it.action == action } ?: shown.find { it.action == action }
    }

    fun tap(action: String) {
        val target = checkNotNull(targetFor(action)) { "No visible world target $action" }
        test.tap(target.x, target.y)
    }

    fun holdLabel(action: String) {
        val target = targets().single { it.id == action && it.action == action }
        val threshold = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        val contact = test.tap(target.x, target.y, threshold + 150)
        check(contact >= threshold)
        observation("label-held", JSONObject().put("id", target.id).put("x", target.x.toDouble())
            .put("y", target.y.toDouble()).put("contactMillis", contact).put("longPressTimeoutMillis", threshold))
    }

    fun database(scene: String): JSONObject {
        val receipt = workspaceReceipt(readWorldWorkspace(test))
        facts.put(JSONObject().put("scene", scene).put("atNs", SystemClock.elapsedRealtimeNanos()).put("sqlite", receipt))
        persist()
        return receipt
    }

    fun observation(scene: String, data: JSONObject) {
        facts.put(JSONObject().put("scene", scene).put("atNs", SystemClock.elapsedRealtimeNanos()).put("observed", data))
        persist()
    }

    fun still(scene: String, inspect: ((Bitmap) -> Unit)? = null): Long {
        val prefix = base()
        val deadline = SystemClock.elapsedRealtime() + 25_000
        var current = world()
        while (current == null && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(120)
            current = world()
        }
        val view = checkNotNull(current) { "World surface was unavailable while capturing $scene" }
        val frame = checkNotNull(readWorldFrame(test))
        check(frame.optBoolean("active") && frame.optLong("gpuReadyFrames") > 0 && !frame.optBoolean("failed"))
        val before = copySurface(view, "$prefix-before.png")
        val screen = checkNotNull(test.uiAutomation.takeScreenshot())
        val shot = try {
            val captured = SystemClock.elapsedRealtimeNanos()
            JSONObject().put("file", save(screen, "$prefix-screen.png")).put("width", screen.width)
                .put("height", screen.height).put("atNs", captured).also { inspect?.invoke(screen) }
        } finally { screen.recycle() }
        val after = copySurface(view, "$prefix-after.png")
        val objects = JSONArray()
        targets().forEach {
            objects.put(JSONObject().put("id", it.id).put("action", it.action).put("text", it.text)
                .put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("left", it.left.toDouble())
                .put("top", it.top.toDouble()).put("right", it.right.toDouble()).put("bottom", it.bottom.toDouble()))
        }
        stills.put(JSONObject().put("scene", scene).put("screen", shot).put("before", before).put("after", after)
            .put("targets", objects).put("camera", frame.opt("camera")).put("gpuReadyFrames", frame.optLong("gpuReadyFrames"))
            .put("owners", frame.opt("ownerIdentities")).put("interior", frame.opt("interior"))
            .put("generation", frame.optLong("generation")).put("revision", frame.optLong("revision"))
            .put("worldShot", shotReceipt(frame)))
        persist()
        return shot.getLong("atNs")
    }

    private data class Sample(val atNs: Long, val image: Bitmap, val shot: JSONObject?, val shotNs: Long)

    private fun sample(): Sample {
        val original = checkNotNull(test.uiAutomation.takeScreenshot()) { "Window capture failed" }
        val at = SystemClock.elapsedRealtimeNanos()
        val scale = (420.0 / maxOf(original.width, original.height)).coerceAtMost(1.0)
        val scaled = Bitmap.createScaledBitmap(original, (original.width * scale).toInt(), (original.height * scale).toInt(), true)
        if (scaled !== original) original.recycle()
        val shot = shotReceipt(readWorldFrame(test))
        return Sample(at, scaled, shot, SystemClock.elapsedRealtimeNanos())
    }

    fun transition(from: String, to: String, action: String, trigger: () -> Unit, arrived: () -> Boolean,
        physicalId: String? = null, timeoutMs: Long = 26_000) {
        val prefix = base()
        val projected = if (physicalId != null) targets().find { it.id == physicalId } else targetFor(action)
        val samples = mutableListOf(sample())
        val failure = AtomicReference<Throwable>()
        val ready = CountDownLatch(1)
        val triggerStart = SystemClock.elapsedRealtimeNanos()
        val capture = Thread {
            try {
                ready.countDown()
                val until = SystemClock.elapsedRealtime() + 1900
                do {
                    samples.add(sample())
                    SystemClock.sleep(28)
                } while ((SystemClock.elapsedRealtime() < until || samples.size < 5) && samples.size < 28)
            } catch (error: Throwable) { failure.set(error) }
        }
        val frames = JSONArray()
        val row = JSONObject().put("from", from).put("to", to).put("action", action).put("startNs", triggerStart)
            .put("frames", frames).put("arrived", false)
        if (projected != null) row.put("physicalId", projected.id).put("touchX", projected.x.toDouble()).put("touchY", projected.y.toDouble())
        journeys.put(row)
        try {
            capture.start()
            check(ready.await(3, TimeUnit.SECONDS))
            row.put("inputNs", SystemClock.elapsedRealtimeNanos())
            trigger()
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!arrived() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(120)
            row.put("arrived", arrived())
        } finally {
            capture.join(15_000)
            check(!capture.isAlive) { "Timed out while sampling $from to $to" }
            try {
                failure.get()?.let { throw it }
                samples.add(sample())
                samples.forEachIndexed { index, frame ->
                    frames.put(JSONObject().put("atNs", frame.atNs).put("worldShot", frame.shot).put("shotNs", frame.shotNs)
                        .put("file", save(frame.image, "$prefix-f" + index.toString().padStart(2, '0') + ".png")))
                }
            } finally {
                samples.forEach { it.image.recycle() }
                runCatching { row.put("lastKnownShot", shotReceipt(readWorldFrame(test))) }
                if (!row.optBoolean("arrived")) runCatching { row.put("sqliteAtFailure", workspaceReceipt(readWorldWorkspace(test))) }
                persist()
            }
        }
        check(row.getBoolean("arrived")) { "Tapped $action on $from; could not verify $to" }
    }

    fun finish() {
        manifest.put("complete", true)
        persist()
    }
}

internal data class PhysicalObject(val id: String, val action: String, val text: String,
    val x: Float, val y: Float, val left: Float, val top: Float, val right: Float, val bottom: Float)
