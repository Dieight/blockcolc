package com.blockcolc.preview.world

import com.blockcolc.world.generation.*
import com.blockcolc.world.NativeWeatherKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.CancellationException
import kotlin.math.*

/** Immutable block sections shared with the optional MC process; current is the only publication point. */
internal class IrisWorldExport(private val bridge: File) {
    private class Section {
        val indices = ShortArray(4096)
        val palette = linkedMapOf("minecraft:air" to 0.toShort())
        fun put(index: Int, state: String) {
            indices[index] = palette.getOrPut(state) { palette.size.toShort() }
        }
        fun bytes(): ByteArray {
            val data = ByteArrayOutputStream()
            DataOutputStream(data).use { out ->
                out.writeInt(0x42435331)
                out.writeShort(palette.size)
                for (state in palette.keys) out.writeUTF(state)
                var start = 0
                while (start < indices.size) {
                    val state = indices[start]
                    var end = start + 1
                    while (end < indices.size && indices[end] == state) end++
                    out.writeShort(end-start)
                    out.writeShort(state.toInt())
                    start = end
                }
            }
            return data.toByteArray()
        }
    }

    fun publish(world: WorldTerrainPlan, frame: NativeWorldFrame, options: WorldRenderOptions, cancelled: () -> Boolean): String {
        fun checkpoint() { if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException() }
        val sections = sortedMapOf<Long,Section>()
        val camera = frame.scene.camera
        var nearest = Double.POSITIVE_INFINITY
        var witnessX = 0; var witnessY = 0; var witnessZ = 0
        fun place(x: Int,y: Int,z: Int,state: String) {
            require(x in -32768..32767 && z in -32768..32767 && y in -64..319) { "World exceeds MC build limits" }
            val key = (((x shr 4)+2048).toLong() shl 18) or ((((z shr 4)+2048).toLong()) shl 5) or ((y shr 4)+4).toLong()
            val section = sections.getOrPut(key) { require(sections.size < 8192); Section() }
            section.put(((y and 15) shl 8) or ((z and 15) shl 4) or (x and 15),state)
            if (state != "minecraft:air") {
                val dx = x-camera.target.x; val dy = y-camera.target.y; val dz = z-camera.target.z
                val d = dx*dx+dy*dy+dz*dz
                if (d < nearest) { nearest=d; witnessX=x; witnessY=y; witnessZ=z }
            }
        }
        val surfaces = world.surfaces
        for (i in 0 until surfaces.length) {
            checkpoint()
            val surface = checkNotNull(surfaces.at(i))
            val y = floor(surface.supportY-.5).toInt()
            val state = when(surface.material) {
                TerrainMaterial.GRASS -> "minecraft:grass_block"
                TerrainMaterial.SNOW -> "minecraft:snow_block"
                else -> "minecraft:" + surface.material.wireValue
            }
            for (z in ceil(surface.minZ).toInt() until ceil(surface.maxZ).toInt()) {
                for (x in ceil(surface.minX).toInt() until ceil(surface.maxX).toInt()) {
                    place(x,y,z,state)
                }
            }
        }
        for (cell in world.input.spatial.roads) {
            val ground = surfaces.sample(cell.x.toDouble(),cell.z.toDouble()) ?: continue
            if (!ground.water) place(cell.x,floor(ground.supportY-.5).toInt(),cell.z,"minecraft:dirt_path")
        }
        val materials = mapOf("stone" to "stone_bricks","wood" to "oak_log","plank" to "oak_planks",
            "roof" to "dark_oak_planks","glass" to "glass","accent" to "smooth_quartz")
        fun voxels(values: List<RenderVoxel>, origin: Position3, rotation: Double, offset: Position2) {
            val sin = sin(rotation); val cos = cos(rotation)
            val turn = Math.floorMod((rotation/(Math.PI/2)).roundToInt(),4)
            val names = HashMap<Pair<String,Map<String,String>?>,String>()
            for ((i,v) in values.withIndex()) {
                if (i and 255 == 0) checkpoint()
                val id = v.sourceBlockId ?: "minecraft:" + materials.getValue(v.materialId)
                if (id == "minecraft:air") continue
                val key = id to v.sourceBlockState
                val state = names.getOrPut(key) {
                    val props = v.sourceBlockState.orEmpty().toSortedMap()
                    val block = if (props.isEmpty()) id else id+props.entries.joinToString(",", "[", "]") { (k,value) -> "$k=$value" }
                    if (turn==0) block else "$block|$turn"
                }
                val x = v.x+offset.x; val z=v.z+offset.z
                place((origin.x+x*cos+z*sin).roundToInt(),(origin.y+v.y).roundToInt(),(origin.z-x*sin+z*cos).roundToInt(),state)
            }
        }
        val noOffset = Position2(0.0,0.0)
        for (scenery in world.scenery.objects) voxels(scenery.blocks.voxels,Position3(scenery.x,scenery.y,scenery.z),0.0,noOffset)
        for (b in world.input.buildings) voxels(b.recipe.intact,b.placement.worldPosition,b.placement.rotationY,b.placement.blueprintOffset)
        for (r in world.rewards) {
            val p=r.support.placement
            voxels(r.support.foundation,p.worldPosition,p.rotationY,p.blueprintOffset)
            voxels(r.source.recipe.intact,p.worldPosition,p.rotationY,p.blueprintOffset)
        }
        check(nearest.isFinite()) { "Empty render world" }
        val objects=File(bridge,"objects")
        check(objects.isDirectory || objects.mkdirs())
        fun objectFile(bytes: ByteArray, suffix: String): String {
            val hash = sha(bytes)
            val path=File(objects,hash+suffix)
            if (!path.isFile || path.length()!=bytes.size.toLong() || sha(path.readBytes())!=hash) replace(path,bytes)
            return hash
        }
        val manifestSections=JSONArray()
        for ((key,section) in sections) {
            checkpoint()
            manifestSections.put(JSONObject().put("x",(key shr 18).toInt()-2048)
                .put("y",(key and 31L).toInt()-4).put("z",((key shr 5) and 8191L).toInt()-2048)
                .put("hash",objectFile(section.bytes(),".blocks")))
        }
        val eye=camera.position; val target=camera.target
        val dx=target.x-eye.x; val dy=target.y-eye.y; val dz=target.z-eye.z
        val view=JSONObject().put("x",eye.x+.5).put("y",eye.y-1.62+.5).put("z",eye.z+.5)
            .put("yaw",Math.toDegrees(atan2(-dx,dz))).put("pitch",Math.toDegrees(atan2(-dy,hypot(dx,dz))))
        val time=Calendar.getInstance(java.util.TimeZone.getTimeZone(options.zone)).apply { timeInMillis=options.time }
        val ticks=Math.floorMod((time[Calendar.HOUR_OF_DAY]-6)*1000+time[Calendar.MINUTE]*1000/60,24000)
        val weather=frame.environment.weather
        val manifest=JSONObject().put("format",1).put("sections",manifestSections).put("camera",view).put("dayTicks",ticks)
            .put("raining",weather.kind==NativeWeatherKind.RAIN || weather.kind==NativeWeatherKind.SNOW)
            .put("thundering",weather.thunderstorm).put("witnessX",witnessX).put("witnessY",witnessY).put("witnessZ",witnessZ)
        val revision=objectFile(manifest.toString().toByteArray(Charsets.UTF_8),".json")
        checkpoint()
        replace(File(bridge,"current"),revision.toByteArray(Charsets.US_ASCII))
        return revision
    }

    private fun sha(bytes: ByteArray): String {
        val chars="0123456789abcdef"
        return buildString(64) {
            for (b in MessageDigest.getInstance("SHA-256").digest(bytes)) {
                append(chars[(b.toInt() and 255) ushr 4]); append(chars[b.toInt() and 15])
            }
        }
    }

    private fun replace(target: File, bytes: ByteArray) {
        val temp=File.createTempFile(".pending-", ".tmp", target.parentFile)
        try {
            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
            android.system.Os.rename(temp.absolutePath,target.absolutePath)
        } finally { temp.delete() }
    }
}
