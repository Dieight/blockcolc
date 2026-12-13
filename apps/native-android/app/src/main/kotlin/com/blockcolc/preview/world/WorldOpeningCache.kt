package com.blockcolc.preview.world

import android.content.Context
import android.os.Process
import android.util.AtomicFile
import com.blockcolc.domain.StrictJson
import com.blockcolc.world.NativePacketSource
import com.blockcolc.world.WorldInterfaceLayout
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldOpeningOutline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal data class WorldOpeningPosition(val x: Int, val y: Int)
internal data class WorldOpeningStamp(val database: String, val generation: Long, val domainSha: String) {
    val diskKey get() = StrictJson.sha(database)
}
internal enum class WorldOpeningLook {
    SETTLEMENT, MAQUETTE, SKY;

    companion object {
        fun from(narrative: WorldDisplayNarrative, backdrop: SingleBuildingBackdrop) = when {
            narrative == WorldDisplayNarrative.SETTLEMENT -> SETTLEMENT
            backdrop == SingleBuildingBackdrop.MAQUETTE -> MAQUETTE
            else -> SKY
        }

        fun from(narrative: String, backdrop: String) =
            from(WorldDisplayNarrative.fromWire(narrative), SingleBuildingBackdrop.fromWire(backdrop))
    }
}
internal data class WorldOpeningView(
    val quality: String, val shot: WorldInterfaceShot, val bearing: Double,
    val sceneBuilding: String, val physicalBuilding: String, val look: WorldOpeningLook
) {
    fun matches(scene: WorldInterfaceScene, quality: String, look: WorldOpeningLook) =
        this.quality == quality && this.look == look && shot == scene.shot && sceneBuilding == buildingKey(scene.buildingId)

    companion object {
        fun buildingKey(id: String?) = id?.let(StrictJson::sha).orEmpty()
    }
}
internal data class WorldOpeningArt(
    val outline: WorldOpeningOutline,
    val clock: WorldOpeningPosition?,
    val summary: WorldOpeningPosition?,
    val databaseKey: String,
    val generation: Long,
    val domainSha: String,
    val view: WorldOpeningView
) {
    fun belongsTo(stamp: WorldOpeningStamp?) = stamp != null && databaseKey == stamp.diskKey &&
        generation == stamp.generation && domainSha == stamp.domainSha

    fun fits(width: Float, height: Float) = width > 0 && height > 0 &&
        abs(width * outline.height / (height * outline.width) - 1f) <= .035f
}

/** App-private SVG uses only a rect and line paths. Read with a fixed grammar rather
 * than delegating to a browser or accepting arbitrary SVG content. */
internal object WorldOpeningSvg {
    private val header = Regex("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 (\d{2,3}) (\d{2,3})" data-format="([23])">""")
    private val digest = Regex("[0-9a-f]{64}")
    private val pathCommand = Regex("""\d{1,3} \d{1,3}[hv]\d{1,3}""")
    private val position = Regex("""(-?\d{1,4}),(-?\d{1,4})""")
    private const val Background = """<rect width="100%" height="100%" fill="#000"/>"""
    internal const val MaxBytes = 256 * 1024

    fun encode(art: WorldOpeningArt): String {
        val outline = art.outline
        fun WorldOpeningPosition?.toWire() = this?.let { "${it.x},${it.y}" }.orEmpty()
        val view = art.view
        val metadata = listOf(art.clock.toWire(), art.summary.toWire(), art.databaseKey,
            art.generation, art.domainSha, view.quality, view.shot.name, view.bearing,
            view.sceneBuilding, view.physicalBuilding, view.look.name).joinToString(";")
        return listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${outline.width} ${outline.height}" data-format="3">""",
            Background,
            """<metadata>$metadata</metadata>""",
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
        val legacy = viewport[3] == "2"
        if (metadata.size != if (legacy) 10 else 11) return null
        val clock = anchor(metadata[0])
        val summary = anchor(metadata[1])
        if (metadata[0].isNotEmpty() && clock == null || metadata[1].isNotEmpty() && summary == null) return null
        val databaseKey = metadata[2].takeIf(digest::matches) ?: return null
        val generation = metadata[3].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val domainSha = metadata[4].takeIf(digest::matches) ?: return null
        val quality = metadata[5].takeIf { it in setOf("paper","performance","balanced","cinematic") } ?: return null
        val shot = WorldInterfaceShot.entries.firstOrNull { it.name == metadata[6] && it.isOpeningShot() } ?: return null
        val bearing = metadata[7].toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= Math.PI } ?: return null
        val sceneKey = metadata[8].takeIf { it.isEmpty() || digest.matches(it) } ?: return null
        val physicalKey = metadata[9].takeIf { it.isEmpty() || digest.matches(it) } ?: return null
        val look = if (legacy) WorldOpeningLook.SETTLEMENT
            else WorldOpeningLook.entries.firstOrNull { it.name == metadata[10] } ?: return null
        val settlement = path(rows[3], "settlement") ?: return null
        val building = path(rows[4], "building") ?: return null
        return WorldOpeningArt(WorldOpeningOutline(width, height, building, settlement), clock, summary,
            databaseKey, generation, domainSha, WorldOpeningView(quality, shot, bearing, sceneKey, physicalKey, look))
    }
}

internal class WorldOpeningCache private constructor(context: Context) {
    private val file = AtomicFile(File(context.cacheDir, "immersive-opening.svg"))
    private val previous = AtomicFile(File(context.cacheDir, "immersive-opening-v2.svg"))
    private val worker = Executors.newSingleThreadExecutor { work ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "world-opening-svg")
    }
    private data class Key(
        val stamp: WorldOpeningStamp,
        val quality: String,
        val look: WorldOpeningLook,
        val shot: WorldInterfaceShot,
        val sceneBuilding: String?,
        val width: Int,
        val height: Int,
        val mesh: NativePacketSource?,
        val bearing: Double?
    )
    private val current = MutableStateFlow<WorldOpeningArt?>(null)
    val prepared = current.asStateFlow()
    private var key: Key? = null
    private var pending: Future<*>? = null

    fun read(): WorldOpeningArt? = runCatching {
        val stream = try { file.openRead() } catch (_: java.io.FileNotFoundException) { previous.openRead() }
        stream.use {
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

    fun prepare(stamp: WorldOpeningStamp, quality: String, look: WorldOpeningLook, layout: WorldInterfaceLayout, meshes: List<NativePacketSource>) {
        val projection = layout.arrival ?: return
        val subject = layout.framing.anchor.subject?.id
        val bearing = layout.framing.anchor.bearing
        prepare(stamp,quality,look,layout.scene,projection.width,projection.height,subject,meshes,bearing) { layout }
    }

    @Synchronized fun prepare(
        stamp: WorldOpeningStamp, quality: String, look: WorldOpeningLook,
        scene: WorldInterfaceScene, width: Int, height: Int, subject: String?,
        meshes: List<NativePacketSource>, bearing: Double? = null, layout: () -> WorldInterfaceLayout
    ) {
        if (!scene.shot.isOpeningShot() || meshes.isEmpty() || width <= 0 || height <= 0) return
        val mesh = meshes.firstOrNull { it.owner == "building:$subject" }
        val next = Key(stamp, quality, look, scene.shot, scene.buildingId, width, height, mesh, bearing)
        if (key == next || bearing == null && key?.copy(bearing = null) == next) return
        key = next
        pending?.cancel(true)
        pending = worker.submit {
            try {
                val fitted = layout()
                val projection = fitted.arrival ?: return@submit
                val anchor = fitted.framing.anchor
                val view = WorldOpeningView(quality, scene.shot, atan2(sin(anchor.bearing), cos(anchor.bearing)),
                    WorldOpeningView.buildingKey(scene.buildingId), WorldOpeningView.buildingKey(subject), look)
                val paths = WorldOpeningOutline.project(projection, mesh, meshes)
                fun point(predicate: (String) -> Boolean): WorldOpeningPosition? {
                    val plane = fitted.objects.firstOrNull { predicate(it.obj.id) } ?: return null
                    val (x, y) = projection.screen(plane.center) ?: return null
                    return WorldOpeningPosition((x * 1000 / projection.width).roundToInt(), (y * 1000 / projection.height).roundToInt())
                }
                val art = WorldOpeningArt(paths, point { it in setOf("clock/idle", "clock/focus", "clock/rest") },
                    point { it == "clock/info" }, stamp.diskKey, stamp.generation, stamp.domainSha, view)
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

internal fun WorldInterfaceShot.isOpeningShot() =
    this == WorldInterfaceShot.QUICK || this == WorldInterfaceShot.ARMED ||
        this == WorldInterfaceShot.FOCUS || this == WorldInterfaceShot.REST || this == WorldInterfaceShot.REPORT
