package com.blockcolc.preview

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.preview.world.NativeWorldFrame
import com.blockcolc.preview.world.NativeWorldPacketCompiler
import com.blockcolc.preview.world.WorldDisplayNarrative
import com.blockcolc.preview.world.WorldPlanBuilder
import com.blockcolc.preview.world.WorldRenderOptions
import com.blockcolc.preview.world.WorldRequestIdentity
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.NativeWeatherKind
import com.blockcolc.world.NativeWeatherOverride
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.filament.NativeWorldView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class P3WorldMotionAndWeatherTest {
    @get:Rule val host = ActivityScenarioRule(P3DerivedCacheCheckActivity::class.java)
    private val now = DomainTime.millis("2026-12-10T12:00:00.000Z")
    private val presented = AtomicLong(-1)
    private val error = AtomicReference<String>()
    private val clear = NativeWeatherOverride(NativeWeatherKind.CLEAR)

    private fun step(state: DomainDocument, type: String, vararg fields: Pair<String, Any?>, time: Long = now): DomainDocument =
        DomainEngine.execute(state, DomainEngine.command(type, *fields), time).also { check(it.ok) { "$type ${it.error}" } }.state

    private fun compile(builder: WorldPlanBuilder, compiler: NativeWorldPacketCompiler, doc: DomainDocument,
        revision: Long, mode: WorldDisplayNarrative, quality: NativeLightingQuality = NativeLightingQuality.HIGH,
        weather: NativeWeatherOverride = clear): NativeWorldFrame =
        compiler.prepare(WorldRequestIdentity("weather-motion-test", 0, revision), builder.terrain(builder.prepare(WorldFacts.from(doc))),
            WorldRenderOptions(now, "UTC", quality, .65, weather, narrative = mode, singleOwnerId = "work"))

    private fun withView(scene: NativeGeneratedScene, run: (NativeWorldView) -> Unit) {
        lateinit var world: NativeWorldView
        presented.set(-1)
        error.set(null)
        host.scenario.onActivity { activity ->
            world = NativeWorldView.generated(activity, scene, { _, _, frame -> presented.set(frame) }, { status ->
                if (status.startsWith("ERROR:") || status == "NATIVE_UPDATE_ERROR") error.set(status)
            })
            activity.setContentView(world)
            world.resume()
        }
        try {
            waitFor("initial presentation") { presented.get() == scene.presentationIdentity }
            run(world)
        } finally {
            host.scenario.onActivity { world.close() }
        }
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 45_000
        while (SystemClock.uptimeMillis() < deadline) {
            assertNull(error.get())
            if (condition()) return
            SystemClock.sleep(18)
        }
        fail(label)
    }

    private fun diagnostics(world: NativeWorldView): JSONObject {
        val result = AtomicReference<JSONObject>()
        val ready = CountDownLatch(1)
        world.generatedDiagnostics(false) { result.set(it); ready.countDown() }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        return checkNotNull(result.get())
    }

    private fun capture(world: NativeWorldView, label: String): IntArray {
        val image = Bitmap.createBitmap(480, (480.0 * world.height / world.width).toInt(), Bitmap.Config.ARGB_8888)
        val ready = CountDownLatch(1)
        val copied = AtomicReference<Boolean>()
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                check(world.copyBackdrop(image, Handler(Looper.getMainLooper())) { copied.set(it); ready.countDown() })
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            assertEquals(true, copied.get())
            val target = InstrumentationRegistry.getInstrumentation().targetContext
            File(target.filesDir, "p3-motion-weather-$label.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return IntArray(image.width*image.height).also { image.getPixels(it,0,image.width,0,0,image.width,image.height) }
        } finally {
            image.recycle()
        }
    }

    @Test fun partialOrdinaryProgressRendersContactBeforeAdoptingTheSolidBuilding() {
        val start = step(DomainEngine.initial("UTC"), "CreateProject", "projectId" to "work", "title" to "Workshop",
            "blueprintId" to "builtin-small-workshop", "subtasks" to JSONArray().put(JSONObject().put("id","first").put("title","Wall")))
        var updated = step(start, "StartFocus", "sessionId" to "fx", "subtaskId" to "first", "plannedDurationMs" to 1000)
        updated = step(updated, "CompleteFocus", time = now + 1000)
        updated = step(updated, "ReportSubtaskProgress", "reportId" to "report", "subtaskId" to "first",
            "focusSessionIds" to JSONArray().put("fx"), "progressBasisPoints" to 6500, time = now + 1000)
        val builder = WorldPlanBuilder()
        NativeWorldPacketCompiler().use { compiler ->
            val before = compile(builder, compiler, start, 1, WorldDisplayNarrative.SINGLE).scene
            val after = compile(builder, compiler, updated, 2, WorldDisplayNarrative.SINGLE).scene
            assertNotNull(after.constructionArrival)
            withView(before) { world ->
                world.holdConstructionContactForCapture(true)
                world.updateGenerated(after)
                waitFor("the actual target owner is on screen while its blocks fall") {
                    val live=diagnostics(world)
                    live.optString("sceneMotion")=="FALLING" && live.getLong("presentationIdentity")==after.presentationIdentity
                }
                val inFlight=capture(world,"partial-flight")
                waitFor("submitted frame at zero offsets") {
                    val live=diagnostics(world)
                    live.optString("sceneMotion")=="CONTACT" && live.getLong("constructionContactFrames")>0
                }
                assertEquals("Do not announce settled construction early",before.presentationIdentity,presented.get())
                val contact=capture(world,"partial-contact")
                world.holdConstructionContactForCapture(false)
                waitFor("finished partial-progress frame") { presented.get() == after.presentationIdentity }
                val rendered = diagnostics(world)
                assertTrue("The exact landing pose must be displayed", rendered.getLong("constructionContactFrames") > 0)
                assertTrue(rendered.getLong("constructionFrames") > rendered.getLong("constructionContactFrames"))
                val still=capture(world, "partial-progress")
                fun different(a:IntArray,b:IntArray):Int = a.indices.count{i->
                    val p=a[i]; val q=b[i]
                    kotlin.math.abs((p ushr 16 and 255)-(q ushr 16 and 255)) +
                        kotlin.math.abs((p ushr 8 and 255)-(q ushr 8 and 255)) +
                        kotlin.math.abs((p and 255)-(q and 255)) > 12
                }
                val moving=different(inFlight,contact)
                val jump=different(contact,still)
                android.util.Log.i("BlockcolcMotion","workshop: moving=$moving contactDelta=$jump pixels=${contact.size}")
                assertTrue("Moving blocks must actually move: $moving pixels", moving>contact.size/2000)
                assertTrue("No building pop at rest: $jump / ${contact.size} pixels", jump<=contact.size/2000)
            }
        }
    }

    @Test fun habitualCompletionShowsTheFinishedModelThenTheQuestionAndNextModel() {
        var doc = step(DomainEngine.initial("UTC"), "CreateHabitProject", "projectId" to "work",
            "title" to "Habit", "blueprintId" to "builtin-small-workshop", "targetRounds" to 10)
        fun round(n: Int) {
            val time = now + n * 2000
            doc = step(doc, "StartFocus", "sessionId" to "habit-$n", "subtaskId" to JSONObject.NULL, "plannedDurationMs" to 1000, time = time)
            doc = step(doc, "CompleteFocus", time = time + 1000)
        }
        repeat(9, ::round)
        val builder = WorldPlanBuilder()
        NativeWorldPacketCompiler().use { compiler ->
            val before = compile(builder, compiler, doc, 1, WorldDisplayNarrative.SINGLE).scene
            round(9)
            val waiting = compile(builder, compiler, doc, 2, WorldDisplayNarrative.SINGLE).scene
            val full = checkNotNull(waiting.completedSingleBuilding)
            doc = step(doc, "SelectNextHabitBuilding", "projectId" to "work", "blueprintId" to "builtin-timber-house",
                "targetRounds" to 10, time = now + 20_000)
            val next = compile(builder, compiler, doc, 3, WorldDisplayNarrative.SINGLE).scene
            withView(before) { world ->
                world.updateGenerated(waiting, resetCamera = true)
                waitFor("whole model between landing and departure") {
                    val frame = diagnostics(world)
                    frame.getLong("presentationIdentity") == full.presentationIdentity &&
                        frame.optString("sceneMotion") == "FINISHED_BUILDING" && frame.getLong("constructionContactFrames") > 0
                }
                capture(world, "completed-habit")
                waitFor("question mark") { presented.get() == waiting.presentationIdentity }
                capture(world, "question")
                world.updateGenerated(next, resetCamera = true)
                waitFor("new blueprint growing in") { diagnostics(world).optString("sceneMotion") == "ARRIVING" }
                waitFor("next project presentation") { presented.get() == next.presentationIdentity }
            }
        }
    }

    @Test fun weatherLayersUpdateOnWorldAndSingleMaterialsWhileKeepingTheirGeometry() {
        var doc = step(DomainEngine.initial("UTC"), "CreateHabitProject", "projectId" to "work",
            "title" to "Weather house", "blueprintId" to "builtin-small-workshop", "targetRounds" to 10)
        repeat(9) { n ->
            val time = now + n * 2000
            doc = step(doc, "StartFocus", "sessionId" to "weather-$n", "subtaskId" to JSONObject.NULL, "plannedDurationMs" to 1000, time = time)
            doc = step(doc, "CompleteFocus", time = time + 1000)
        }
        val builder = WorldPlanBuilder()
        val snow = NativeWeatherOverride(NativeWeatherKind.SNOW, precipitationIntensity = .72)
        val rain = NativeWeatherOverride(NativeWeatherKind.RAIN, thunderstorm = true, precipitationIntensity = .85)
        for ((mode, quality) in listOf(WorldDisplayNarrative.SINGLE to NativeLightingQuality.HIGH,
            WorldDisplayNarrative.SETTLEMENT to NativeLightingQuality.LOW,
            WorldDisplayNarrative.SINGLE to NativeLightingQuality.PAPER)) {
            NativeWorldPacketCompiler().use { compiler ->
                val dry = compile(builder, compiler, doc, 1, mode, quality)
                val snowy = compile(builder, compiler, doc, 1, mode, quality, snow)
                val rainy = compile(builder, compiler, doc, 1, mode, quality, rain)
                val name = "${mode.wire}-${quality.name.lowercase()}"
                withView(dry.scene) { world ->
                    capture(world, "$name-clear")
                    for ((i, entry) in listOf("snow" to snowy, "storm" to rainy, "clear-again" to dry).withIndex()) {
                        val (label, frame) = entry
                        assertEquals(dry.scene.sources.first().ownerIdentity, frame.scene.sources.first().ownerIdentity)
                        val oldFrames = diagnostics(world).getLong("frames")
                        val accepted = AtomicReference<Boolean>()
                        val applied = CountDownLatch(1)
                        world.updateEnvironment(dry.scene.presentationIdentity, i.toLong(), frame.scene.environment,
                            frame.scene.sources.find { it.owner == PacketOwners.CLOUDS },
                            frame.scene.sources.first { it.owner == PacketOwners.PRECIPITATION }) { result ->
                            accepted.set(result)
                            applied.countDown()
                        }
                        assertTrue(applied.await(15, TimeUnit.SECONDS))
                        assertEquals(true, accepted.get())
                        waitFor("$name $label") { diagnostics(world).getLong("frames") > oldFrames }
                        // A submitted frame can still be queued by SurfaceFlinger.
                        // This screenshot is presentation evidence, not a latency sample.
                        SystemClock.sleep(350)
                        capture(world, "$name-$label")
                    }
                }
            }
        }
    }
}
