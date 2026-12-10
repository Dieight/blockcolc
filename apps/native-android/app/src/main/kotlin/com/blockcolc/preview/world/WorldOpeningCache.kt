package com.blockcolc.preview.world

import android.content.Context
import android.os.Process
import android.util.AtomicFile
import com.blockcolc.world.NativePacketSource
import com.blockcolc.world.WorldInterfaceLayout
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldOpeningOutline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal data class WorldOpeningPosition(val x: Int, val y: Int)
internal data class WorldOpeningArt(
    val outline: WorldOpeningOutline,
    val clock: WorldOpeningPosition?,
    val summary: WorldOpeningPosition?
)

/** App-private SVG uses only a rect and line paths. Read with a fixed grammar rather
 * than delegating to a browser or accepting arbitrary SVG content. */
internal object WorldOpeningSvg {
    private val header = Regex("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 (\d{2,3}) (\d{2,3})" data-format="1">""")
    private val pathCommand = Regex("""\d{1,3} \d{1,3}[hv]\d{1,3}""")
    private val position = Regex("""(-?\d{1,4}),(-?\d{1,4})""")
    private const val Background = """<rect width="100%" height="100%" fill="#000"/>"""
    internal const val MaxBytes = 256 * 1024

    fun encode(art: WorldOpeningArt): String {
        val outline = art.outline
        fun WorldOpeningPosition?.toWire() = this?.let { "${it.x},${it.y}" }.orEmpty()
        return listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${outline.width} ${outline.height}" data-format="1">""",
            Background,
            """<metadata>${art.clock.toWire()};${art.summary.toWire()}</metadata>""",
            """<path id="settlement" fill="none" stroke="#fff" d="${outline.settlement}"/>""",
            """<path id="building" fill="none" stroke="#fff" d="${outline.building}"/>""",
            "</svg>"
        ).joinToString("\n")
    }

    fun decode(svg: String): WorldOpeningArt? {
        if (svg.length > MaxBytes) return null
        val rows = svg.split('\n', limit = 7)
        if (rows.size != 6 || rows.last() != "</svg>" || rows[1] != Background) return null
        val viewport = header.matchEntire(rows.first())?.groupValues ?: return null
        val width = viewport[1].toInt()
        val height = viewport[2].toInt()
        if (width !in 32..256 || height !in 24..512) return null
        fun path(row: String, name: String): String? {
            val prefix = "<path id=\"$name\" fill=\"none\" stroke=\"#fff\" d=\""
            if (!row.startsWith(prefix) || !row.endsWith("\"/>")) return null
            return row.substring(prefix.length, row.length - 3).takeIf { value ->
                value.isEmpty() || value.startsWith('M') && value.drop(1).split('M').all(pathCommand::matches)
            }
        }
        fun anchor(wire: String): WorldOpeningPosition? {
            val values = position.matchEntire(wire)?.groupValues ?: return null
            val x = values[1].toInt()
            val y = values[2].toInt()
            return if (x in 0..1000 && y in 0..1000) WorldOpeningPosition(x, y) else null
        }
        if (!rows[2].startsWith("<metadata>") || !rows[2].endsWith("</metadata>")) return null
        val metadata = rows[2].removeSurrounding("<metadata>", "</metadata>").split(';')
        if (metadata.size != 2) return null
        val clock = anchor(metadata[0])
        val summary = anchor(metadata[1])
        if (metadata[0].isNotEmpty() && clock == null || metadata[1].isNotEmpty() && summary == null) return null
        val settlement = path(rows[3], "settlement") ?: return null
        val building = path(rows[4], "building") ?: return null
        return WorldOpeningArt(WorldOpeningOutline(width, height, building, settlement), clock, summary)
    }
}

internal class WorldOpeningCache private constructor(context: Context) {
    private val file = AtomicFile(File(context.cacheDir, "immersive-opening-v1.svg"))
    private val worker = Executors.newSingleThreadExecutor { work ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "world-opening-svg")
    }
    private data class Key(
        val identity: WorldRequestIdentity,
        val building: String?,
        val shot: WorldInterfaceShot,
        val width: Int,
        val height: Int,
        val bearing: Int,
        val mesh: NativePacketSource?
    )
    private val current = MutableStateFlow<WorldOpeningArt?>(null)
    val prepared = current.asStateFlow()
    private var key: Key? = null
    private var pending: Future<*>? = null

    fun read(): WorldOpeningArt? = runCatching {
        file.openRead().use { stream ->
            val bytes = ByteArrayOutputStream()
            val chunk = ByteArray(4096)
            while (bytes.size() <= WorldOpeningSvg.MaxBytes) {
                val count = stream.read(chunk)
                if (count < 0) return@use WorldOpeningSvg.decode(bytes.toString("UTF-8"))
                bytes.write(chunk, 0, count)
            }
            null
        }
    }.getOrNull()

    @Synchronized fun prepare(identity: WorldRequestIdentity, layout: WorldInterfaceLayout, meshes: List<NativePacketSource>) {
        val shot = layout.scene.shot
        if (shot !in setOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS, WorldInterfaceShot.REST)) return
        val projection = layout.arrival ?: return
        if (meshes.isEmpty()) return
        val id = layout.framing.anchor.subject?.id
        val subject = meshes.firstOrNull { it.owner == "building:$id" }
        val next = Key(identity, id, shot, projection.width, projection.height,
            (projection.frame.azimuth * 200).roundToInt(), subject)
        if (key == next) return
        key = next
        pending?.cancel(true)
        pending = worker.submit {
            try {
                val paths = WorldOpeningOutline.project(projection, subject, meshes)
                fun point(predicate: (String) -> Boolean): WorldOpeningPosition? {
                    val plane = layout.objects.firstOrNull { predicate(it.obj.id) } ?: return null
                    val (x, y) = projection.screen(plane.center) ?: return null
                    return WorldOpeningPosition((x * 1000 / projection.width).roundToInt(), (y * 1000 / projection.height).roundToInt())
                }
                val art = WorldOpeningArt(paths, point { it in setOf("clock/idle", "clock/focus", "clock/rest") }, point { it == "clock/info" })
                val svg = WorldOpeningSvg.encode(art)
                if (svg.length <= WorldOpeningSvg.MaxBytes) adopt(next, art, svg)
            } catch (_: java.util.concurrent.CancellationException) {
                // A later world revision has already scheduled its own SVG.
            } catch (error: Exception) {
                android.util.Log.w("BlockcolcOpening", "Unable to cache the opening outline", error)
            }
        }
    }

    @Synchronized private fun adopt(candidate: Key, art: WorldOpeningArt, svg: String) {
        if (key != candidate || Thread.currentThread().isInterrupted) return
        current.value = art
        val output = file.startWrite()
        try {
            output.write(svg.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    companion object {
        @Volatile private var instance: WorldOpeningCache? = null
        fun get(context: Context): WorldOpeningCache = instance ?: synchronized(this) {
            instance ?: WorldOpeningCache(context.applicationContext).also { instance = it }
        }
    }
}
