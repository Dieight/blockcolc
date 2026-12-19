package com.blockcolc.preview

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.preview.world.*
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
import kotlin.math.abs

class P3Beta10WorldRenderTest {
    @get:Rule val host = ActivityScenarioRule(P3DerivedCacheCheckActivity::class.java)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val outDir get() = File(context.filesDir, "beta10-verify").apply { mkdirs() }
    // 2026-12-18 12:00 Asia/Shanghai (daytime for lamps) and 17:20 Asia/Shanghai (winter dusk for high-contrast snow/rain)
    private val noon = DomainTime.millis("2026-12-18T04:00:00.000Z")
    private val dusk = DomainTime.millis("2026-12-18T09:20:00.000Z")

    private fun diagnostics(world: NativeWorldView, includeResources: Boolean = false): JSONObject {
        val result = AtomicReference<JSONObject>()
        val ready = CountDownLatch(1)
        world.generatedDiagnostics(includeResources) { result.set(it); ready.countDown() }
        assertTrue("diagnostics timed out", ready.await(15, TimeUnit.SECONDS))
        return checkNotNull(result.get())
    }

    private fun awaitDiagnostic(world: NativeWorldView, label: String, includeResources: Boolean = false, predicate: (JSONObject) -> Boolean): JSONObject {
        val deadline = SystemClock.uptimeMillis() + 25_000L
        var last = JSONObject()
        while (SystemClock.uptimeMillis() < deadline) {
            last = diagnostics(world, includeResources)
            if (predicate(last)) return last
            SystemClock.sleep(100)
        }
        fail("Timed out waiting for $label; last=${last.optJSONObject("camera")} frames=${last.optLong("frames")} swap=${last.optBoolean("swapReady")}")
        return last
    }

    private fun captureScreen(label: String): Bitmap {
        SystemClock.sleep(300)
        val out = File(outDir, "$label.png")
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        check(device.takeScreenshot(out)) { "takeScreenshot failed for ${out.name}" }
        return checkNotNull(BitmapFactory.decodeFile(out.absolutePath)) { "decodeFile failed for ${out.name}" }
    }

    private fun isNonBlack(bmp: Bitmap): Boolean {
        var lit = 0
        for (y in 200 until bmp.height - 200 step 20) {
            for (x in 100 until bmp.width - 100 step 20) {
                val p = bmp.getPixel(x, y)
                if (((p shr 16) and 0xff) + ((p shr 8) and 0xff) + (p and 0xff) > 45) lit++
            }
        }
        return lit > 50
    }

    private fun flushSwapchain(world: NativeWorldView, label: String, minFrames: Int = 5) {
        val start = diagnostics(world).getLong("frames")
        val deadline = SystemClock.uptimeMillis() + 20_000L
        while (SystemClock.uptimeMillis() < deadline) {
            // Gentle 1px camera nudge forces SwiftShader's 4-buffer swapchain to present even on static clear scenes.
            drag(world, 0f, 0f)
            val d = diagnostics(world)
            if (d.getLong("frames") >= start + minFrames) break
            SystemClock.sleep(250)
        }
        SystemClock.sleep(500)
    }

    private fun captureNonBlackScreen(world: NativeWorldView, label: String): Bitmap {
        var last: Bitmap? = null
        repeat(6) { attempt ->
            last?.recycle()
            val bmp = captureScreen(label)
            if (isNonBlack(bmp)) return bmp
            last = bmp
            Log.i("Beta10Precip", "$label attempt $attempt still black, nudging swapchain")
            // Small horizontal nudge (doesn't alter pitch) to force swapchain presentation on SwiftShader
            drag(world, if (attempt % 2 == 0) 24f else -24f, 0f)
            SystemClock.sleep(500)
        }
        return checkNotNull(last)
    }

    private fun drag(view: NativeWorldView, dx: Float, dy: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            instrumentation.runOnMainSync {
                val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                try {
                    view.onTouchEvent(ev)
                } finally {
                    ev.recycle()
                }
            }
        }
        val startX = (view.width * 0.5f).coerceAtLeast(120f)
        val startY = (view.height * 0.72f).coerceAtLeast(300f)
        send(MotionEvent.ACTION_DOWN, startX, startY)
        for (i in 1..14) {
            send(MotionEvent.ACTION_MOVE, startX + dx * i / 14f, startY + dy * i / 14f)
            SystemClock.sleep(24)
        }
        send(MotionEvent.ACTION_UP, startX + dx, startY + dy)
    }

    private fun zoomOut(view: NativeWorldView) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        val props = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, count: Int, span: Float) {
            val cx = (view.width * 0.5f).coerceAtLeast(240f)
            val cy = (view.height * 0.5f).coerceAtLeast(320f)
            val coords = Array(2) { i ->
                MotionEvent.PointerCoords().apply {
                    x = cx + (if (i == 0) -span else span) / 2f
                    y = cy
                    pressure = 1f
                    size = 1f
                }
            }
            instrumentation.runOnMainSync {
                val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try {
                    view.onTouchEvent(ev)
                } finally {
                    ev.recycle()
                }
            }
        }
        val ptr = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 520f)
        send(MotionEvent.ACTION_POINTER_DOWN or ptr, 2, 520f)
        for (i in 1..16) {
            send(MotionEvent.ACTION_MOVE, 2, 520f - i * 24f)
            SystemClock.sleep(25)
        }
        send(MotionEvent.ACTION_POINTER_UP or ptr, 2, 136f)
        send(MotionEvent.ACTION_UP, 1, 136f)
    }

    private fun renderScene(frame: NativeWorldFrame, onReady: (NativeWorldView) -> Unit) {
        val presented = AtomicLong(-1)
        val err = AtomicReference<String>()
        lateinit var world: NativeWorldView
        host.scenario.onActivity { activity ->
            world = NativeWorldView.generated(activity, frame.scene, { _, _, p -> presented.set(p) }, { status ->
                if (status.startsWith("ERROR:") || status == "NATIVE_UPDATE_ERROR") err.set(status)
            })
            activity.setContentView(world)
            world.resume()
        }
        try {
            val deadline = SystemClock.uptimeMillis() + 45_000L
            while (SystemClock.uptimeMillis() < deadline) {
                assertNull(err.get())
                if (presented.get() == frame.scene.presentationIdentity) break
                SystemClock.sleep(25)
            }
            assertEquals("Scene presentation timed out", frame.scene.presentationIdentity, presented.get())
            awaitDiagnostic(world, "first presented frame") { it.optLong("frames") > 0 }
            onReady(world)
        } finally {
            host.scenario.onActivity { world.close() }
        }
    }

    private fun buildValleyDoc(): com.blockcolc.domain.DomainDocument {
        var doc = DomainEngine.initial("Asia/Shanghai")
        fun run(type: String, vararg fields: Pair<String, Any?>) {
            doc = DomainEngine.execute(doc, DomainEngine.command(type, *fields), noon).also { check(it.ok) { "$type ${it.error}" } }.state
        }
        run("ConfigureWorldEnvironment", "environmentStyle" to "natural-valley")
        run("CreateProject", "projectId" to "work", "title" to "Workshop", "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "Build")))
        run("CreateHabitProject", "projectId" to "h1", "title" to "Walk", "blueprintId" to "builtin-timber-house", "targetRounds" to 10)
        run("SwitchActiveProject", "projectId" to "work")
        return doc
    }

    @Test fun singleBuildingStudyLampsRenderOnBothMaquetteAndSkyBackdrops() {
        val doc = buildValleyDoc()
        val builder = WorldPlanBuilder()
        val clearWeather = NativeWeatherOverride(NativeWeatherKind.CLEAR)
        val guests = listOf(
            VisitorLight(0xc9573c, lit = true, together = true, variant = 0, goalReached = true),
            VisitorLight(0x427e9d, lit = true, together = false, variant = 1, goalReached = false),
            VisitorLight(0xb57b36, lit = false, together = false, variant = 2, goalReached = true),
            VisitorLight(0x5b8d62, lit = false, together = false, variant = 3, goalReached = false),
        )
        NativeWorldPacketCompiler().use { compiler ->
            val terrain = builder.terrain(builder.prepare(WorldFacts.from(doc)))
            for ((backdrop, label) in listOf(
                SingleBuildingBackdrop.MAQUETTE to "beta10-single-maquette-lamps",
                SingleBuildingBackdrop.SKY to "beta10-single-sky-lamps",
            )) {
                val frame = compiler.prepare(
                    WorldRequestIdentity(label, 0, 1), terrain,
                    WorldRenderOptions(
                        noon, "Asia/Shanghai", NativeLightingQuality.HIGH, 0.50, clearWeather,
                        narrative = WorldDisplayNarrative.SINGLE, singleBackdrop = backdrop, singleOwnerId = "work",
                    ),
                )
                assertEquals("Expected 6 gallery study lamp sites for $backdrop", 6, frame.neighbourhood.sites.size)
                assertTrue("Expected MAQUETTE lamp sites only for $backdrop", frame.neighbourhood.sites.all { it.land == HouseLand.MAQUETTE })
                val layer = GuestHouses.prepare(frame.neighbourhood, guests)
                renderScene(frame) { world ->
                    val before = diagnostics(world).getLong("frames")
                    world.neighbours(frame.scene.presentationIdentity, layer.source, layer.solids, layer.picks)
                    awaitDiagnostic(world, "$label neighbours") { it.optLong("frames") >= before + 1 }
                    val bmp = captureNonBlackScreen(world, label)
                    val nonBlack = isNonBlack(bmp)
                    bmp.recycle()
                    assertTrue("$label screenshot was black!", nonBlack)
                }
            }
        }
    }

    @Test fun valleyFlatPitchPrecipitationCoversUpperHalf() {
        val doc = buildValleyDoc()
        val builder = WorldPlanBuilder()
        val clearWeather = NativeWeatherOverride(NativeWeatherKind.CLEAR)
        val snowWeather = NativeWeatherOverride(NativeWeatherKind.SNOW, precipitationIntensity = 0.85, visualPrecipitationIntensity = 0.95)
        val rainWeather = NativeWeatherOverride(NativeWeatherKind.RAIN, precipitationIntensity = 0.85, visualPrecipitationIntensity = 0.95)

        NativeWorldPacketCompiler().use { compiler ->
            val terrain = builder.terrain(builder.prepare(WorldFacts.from(doc)))
            val valleyClear = compiler.prepare(
                WorldRequestIdentity("beta10-valley-precip", 0, 1), terrain,
                WorldRenderOptions(dusk, "Asia/Shanghai", NativeLightingQuality.HIGH, 0.50, clearWeather, narrative = WorldDisplayNarrative.SETTLEMENT),
            )
            val valleySnow = compiler.prepare(
                WorldRequestIdentity("beta10-valley-precip", 0, 1), terrain,
                WorldRenderOptions(dusk, "Asia/Shanghai", NativeLightingQuality.HIGH, 0.50, snowWeather, narrative = WorldDisplayNarrative.SETTLEMENT),
            )
            val valleyRain = compiler.prepare(
                WorldRequestIdentity("beta10-valley-precip", 0, 1), terrain,
                WorldRenderOptions(dusk, "Asia/Shanghai", NativeLightingQuality.HIGH, 0.50, rainWeather, narrative = WorldDisplayNarrative.SETTLEMENT),
            )
            assertTrue("Valley snow verticalSpan must exceed 40m", (valleySnow.precipitationContext.verticalSpan ?: 0.0) > 40.0)

            renderScene(valleyClear) { world ->
                // Tilt down to minPitch (24 deg) and zoom out so horizon/sky fills the upper screen!
                repeat(2) { drag(world, 0f, -600f); SystemClock.sleep(160) }
                repeat(2) { zoomOut(world); SystemClock.sleep(160) }
                val flatCam = awaitDiagnostic(world, "flattest zoomed-out camera") {
                    it.optJSONObject("camera")?.optDouble("pitch", 1.0)?.let { p -> p <= 0.45 } == true
                }
                val f0 = flatCam.getLong("frames")
                awaitDiagnostic(world, "settled clear frame") { it.optLong("frames") >= f0 + 1 }
                val clearBmp = captureNonBlackScreen(world, "beta10-valley-flat-clear")
                assertTrue("Clear frame must be non-black", isNonBlack(clearBmp))

                fun applyWeather(version: Long, frame: NativeWorldFrame, label: String): Pair<JSONObject, Bitmap> {
                    val done = CountDownLatch(1)
                    val accepted = AtomicReference<Boolean>()
                    world.updateEnvironment(
                        valleyClear.scene.presentationIdentity, version, frame.scene.environment,
                        frame.scene.sources.find { it.owner == PacketOwners.CLOUDS },
                        frame.scene.sources.first { it.owner == PacketOwners.PRECIPITATION },
                    ) { accepted.set(it); done.countDown() }
                    assertTrue("$label updateEnvironment timed out", done.await(15, TimeUnit.SECONDS))
                    assertEquals(true, accepted.get())
                    val diag = awaitDiagnostic(world, "$label applied", includeResources = true) {
                        it.optLong("environmentVersion") == version &&
                            (it.optJSONObject("resources")?.optInt("precipitationActiveCount") ?: 0) > 0
                    }
                    val fBefore = diag.getLong("frames")
                    val settled = awaitDiagnostic(world, "$label settled", includeResources = true) { it.optLong("frames") >= fBefore + 4 }
                    SystemClock.sleep(900)
                    val res = settled.optJSONObject("resources")
                    Log.i("Beta10Precip", "$label span=${frame.precipitationContext.verticalSpan} cam=${settled.optJSONObject("camera")} field=${res?.optJSONObject("precipitationField")} active=${res?.optInt("precipitationActiveCount")} size=${res?.optDouble("precipitationSize")} pkts=${res?.optInt("precipitationPackets")} wClock=${res?.optDouble("weatherClockElapsedMs")} wOrigins=${res?.optJSONArray("nativeWeatherOrigins")}")
                    return settled to captureScreen(label)
                }

                val (snowDiag, snowBmp) = applyWeather(10L, valleySnow, "beta10-valley-flat-snow")
                val (rainDiag, rainBmp) = applyWeather(20L, valleyRain, "beta10-valley-flat-rain")

                val snowActive = snowDiag.getJSONObject("resources").getInt("precipitationActiveCount")
                val rainActive = rainDiag.getJSONObject("resources").getInt("precipitationActiveCount")
                assertTrue("Expected active snowflakes > 500, got $snowActive", snowActive > 500)
                assertTrue("Expected active raindrops > 500, got $rainActive", rainActive > 500)

                // Verify top 35% of screen contains clear snowflake / raindrop differences against clear sky!
                fun countTopDiff(other: Bitmap): Int {
                    var changed = 0
                    val topH = (clearBmp.height * 0.35).toInt()
                    for (y in 80 until topH step 2) {
                        for (x in 20 until clearBmp.width - 20 step 2) {
                            val a = clearBmp.getPixel(x, y)
                            val b = other.getPixel(x, y)
                            val diff = abs(((a shr 16) and 0xff) - ((b shr 16) and 0xff)) +
                                abs(((a shr 8) and 0xff) - ((b shr 8) and 0xff)) +
                                abs((a and 0xff) - (b and 0xff))
                            if (diff > 24) changed++
                        }
                    }
                    return changed
                }
                val snowTopDiff = countTopDiff(snowBmp)
                val rainTopDiff = countTopDiff(rainBmp)
                // Also verify bright cool-white snowflakes actually appear over the dark forest shadow band!
                var darkForestFlakes = 0
                for (y in 1200 until 1900 step 2) {
                    for (x in 100 until snowBmp.width - 100 step 2) {
                        val px = snowBmp.getPixel(x, y)
                        val r = (px shr 16) and 0xff; val g = (px shr 8) and 0xff; val b = px and 0xff
                        if (b > r + 2 && b > 175) darkForestFlakes++
                    }
                }
                Log.i("Beta10Precip", "top35% diff pixels: snow=$snowTopDiff rain=$rainTopDiff darkForestFlakes=$darkForestFlakes snowActive=$snowActive rainActive=$rainActive")
                clearBmp.recycle(); snowBmp.recycle(); rainBmp.recycle()
                assertTrue("Expected snow visible in top 35% of flat-pitch valley view (diff=$snowTopDiff, active=$snowActive)", snowTopDiff > 50)
                assertTrue("Expected snowflakes rendered over dark forest (flakes=$darkForestFlakes, active=$snowActive)", darkForestFlakes > 30)
                assertTrue("Expected rain visible in top 35% of flat-pitch valley view (diff=$rainTopDiff, active=$rainActive)", rainTopDiff > 50)
            }
        }
    }
}
