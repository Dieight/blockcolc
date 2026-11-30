package com.blockcolc.preview.world

import com.blockcolc.world.generation.*
import com.blockcolc.world.NativeWeatherKind
import com.blockcolc.world.NativeInteriorBlocks
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeSky
import com.blockcolc.world.NativeSkyOptions
import com.blockcolc.world.NativeSkyState
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.NativeAtmosphereFacts
import java.io.DataInputStream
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

internal fun WorldRequestIdentity.irisSource() = "$replacementGeneration/$revision/$database"

/** Immutable block sections shared with the optional MC process; current is the only publication point. */
@android.annotation.TargetApi(26)
internal class IrisWorldExport(private val bridge: File, private val onPublished:(String,String)->Unit={ _,_ -> }) {
    private val digestFormat=Regex("[0-9a-f]{64}")
    private val objects get() = File(bridge,"objects")
    private var baseManifest: JSONObject? = null
    private var skyOptions = NativeSkyOptions()
    private var skyQuality = NativeLightingQuality.HIGH
    private data class Study(val source: String, val tag: String, val scene: NativeInteriorScene)
    private var study: Study? = null
    private class Section {
        private val layers = arrayOfNulls<ShortArray>(16)
        val palette = linkedMapOf("minecraft:air" to 0.toShort())
        fun put(index: Int, state: String) {
            val value = palette.getOrPut(state) { palette.size.toShort() }
            val y = index ushr 8
            if (value.toInt() == 0 && layers[y] == null) return
            val layer = layers[y] ?: ShortArray(256).also { layers[y] = it }
            layer[index and 255] = value
        }
        fun restore(bytes: ByteArray) {
            DataInputStream(bytes.inputStream()).use { input ->
                require(input.readInt()==0x42435331)
                val count=input.readUnsignedShort()
                require(count in 1..4096)
                palette.clear()
                repeat(count) { index -> palette[input.readUTF()]=index.toShort() }
                require(palette.size==count && palette["minecraft:air"]==0.toShort())
                var index=0
                while(index < 4096) {
                    val length=input.readUnsignedShort()
                    val value=input.readUnsignedShort()
                    require(length in 1..(4096-index) && value<count)
                    val end = index + length
                    while (index < end) {
                        val y = index ushr 8
                        val stop = minOf(end, (y+1)*256)
                        if (value != 0) {
                            val layer = layers[y] ?: ShortArray(256).also { layers[y] = it }
                            layer.fill(value.toShort(),index-y*256,stop-y*256)
                        }
                        index = stop
                    }
                }
                require(input.read()==-1)
            }
        }
        fun bytes(): ByteArray {
            val data = ByteArrayOutputStream()
            DataOutputStream(data).use { out ->
                out.writeInt(0x42435331)
                out.writeShort(palette.size)
                for (state in palette.keys) out.writeUTF(state)
                var last = 0.toShort()
                var length = 0
                fun append(value: Short, count: Int) {
                    if (value != last && length > 0) {
                        out.writeShort(length)
                        out.writeShort(last.toInt())
                        length = 0
                    }
                    last = value
                    length += count
                }
                for (layer in layers) {
                    if (layer == null) append(0,256)
                    else for (value in layer) append(value,1)
                }
                out.writeShort(length)
                out.writeShort(last.toInt())
            }
            return data.toByteArray()
        }
    }

    private fun geometryKey(world:WorldTerrainPlan,frame:NativeWorldFrame):String {
        val inputs=JSONArray().put("iris-blocks-v2").put(world.input.spatial.key).put(world.cacheKey)
            .put(world.sceneryKey).put(frame.scene.camera.target.toString())
        for (b in world.input.buildings) inputs.put(JSONArray().put(b.recipe.key).put(b.placement.toString()))
        for (r in world.rewards) inputs.put(JSONArray().put(r.source.recipe.key).put(r.support.placement.toString()))
        return sha(inputs.toString().toByteArray(Charsets.UTF_8))
    }

    private fun readGeometry(key:String,checkpoint:()->Unit):JSONObject? {
        val receipt=File(bridge,"geometry")
        if (!receipt.isFile || receipt.length()!=129L) return null
        return try {
            val value=receipt.readText(Charsets.US_ASCII)
            if (!value.startsWith("$key/")) return null
            val hash=value.substring(65)
            if (!digestFormat.matches(hash)) return null
            val index=File(objects,"$hash.terrain")
            if(!index.isFile || index.length() !in 1L..33554432L) return null
            val bytes=index.readBytes()
            if (sha(bytes)!=hash) return null
            val geometry=JSONObject(String(bytes,Charsets.UTF_8))
            val list=geometry.getJSONArray("sections")
            if(list.length() !in 1..131072 || geometry.getString("key")!=key) return null
            val seen=HashSet<String>()
            for (i in 0 until list.length()) {
                checkpoint()
                val id=list.getJSONObject(i).getString("hash")
                if(!seen.add(id)) continue
                if (!digestFormat.matches(id)) return null
                val file=File(objects,"$id.blocks")
                if (!file.isFile || file.length() !in 1L..262144L || sha(file.readBytes())!=id) return null
            }
            geometry
        } catch(e:java.io.IOException) { null }
          catch(e:org.json.JSONException) { null }
    }

    private fun encodeGeometry(world:WorldTerrainPlan,frame:NativeWorldFrame,key:String,checkpoint:()->Unit):JSONObject {
        val sections = sortedMapOf<Long,Section>()
        val camera = frame.scene.camera
        var nearest = Double.POSITIVE_INFINITY
        var witnessX = 0; var witnessY = 0; var witnessZ = 0
        fun place(x: Int,y: Int,z: Int,state: String) {
            require(x in -32768..32767 && z in -32768..32767 && y in -64..319) { "World exceeds MC build limits" }
            val key = (((x shr 4)+2048).toLong() shl 18) or ((((z shr 4)+2048).toLong()) shl 5) or ((y shr 4)+4).toLong()
            val section = sections.getOrPut(key) {
                require(sections.size < 131072) { "World exceeds 131072 block sections at ($x,$y,$z)" }
                Section()
            }
            section.put(((y and 15) shl 8) or ((z and 15) shl 4) or (x and 15),state)
            if (state != "minecraft:air") {
                val dx = x-camera.target.x; val dy = y-camera.target.y; val dz = z-camera.target.z
                val d = dx*dx+dy*dy+dz*dz
                if (d < nearest) { nearest=d; witnessX=x; witnessY=y; witnessZ=z }
            }
        }
        val surfaces = world.surfaces
        // Native terrain stores cliffs as vertical quads. Put each wall on
        // the high side of its boundary, then let the ground cap own its top.
        val mesh = world.terrain
        val vertices = mesh.positions()
        for (material in listOf(TerrainMaterial.STONE, TerrainMaterial.DIRT)) {
            val faces = mesh.sideIndices(material)
            val state = "minecraft:" + material.wireValue
            for (offset in 0 until faces.limit() step 6) {
                if (offset % 1536 == 0) checkpoint()
                val a = faces[offset] * 3
                val b = faces[offset + 1] * 3
                val c = faces[offset + 2] * 3
                val ax = vertices[a]; val ay = vertices[a+1]; val az = vertices[a+2]
                val cx = vertices[c]; val cy = vertices[c+1]; val cz = vertices[c+2]
                val dy = vertices[b+1] - ay
                if (dy <= 0 || max(abs(cx-ax),abs(cz-az)) < .5) continue
                val bottom = floor(ay+.5).toInt()
                val top = floor(cy+.5).toInt()
                if (ax == cx) {
                    val x = if (cz > az) ceil(ax).toInt()-1 else ceil(ax).toInt()
                    for (z in ceil(min(az,cz)).toInt() until ceil(max(az,cz)).toInt())
                        for (y in bottom until top) place(x,y,z,state)
                } else if (az == cz) {
                    val z = if (cx < ax) ceil(az).toInt()-1 else ceil(az).toInt()
                    for (x in ceil(min(ax,cx)).toInt() until ceil(max(ax,cx)).toInt())
                        for (y in bottom until top) place(x,y,z,state)
                }
            }
        }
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
        check(objects.isDirectory || objects.mkdirs())
        val manifestSections=JSONArray()
        val verified = HashSet<String>()
        for ((key,section) in sections) {
            checkpoint()
            manifestSections.put(JSONObject().put("x",(key shr 18).toInt()-2048)
                .put("y",(key and 31L).toInt()-4).put("z",((key shr 5) and 8191L).toInt()-2048)
                .put("hash",objectFile(section.bytes(),".blocks",verified)))
        }
        val geometry=JSONObject().put("key",key).put("sections",manifestSections)
            .put("witnessX",witnessX).put("witnessY",witnessY).put("witnessZ",witnessZ)
        val id=objectFile(geometry.toString().toByteArray(Charsets.UTF_8),".terrain")
        checkpoint()
        replace(File(bridge,"geometry"),"$key/$id".toByteArray(Charsets.US_ASCII))
        return geometry
    }

    fun publish(world: WorldTerrainPlan, frame: NativeWorldFrame, options: WorldRenderOptions, cancelled: () -> Boolean): String {
        fun checkpoint() { if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException() }
        checkpoint()
        val key=geometryKey(world,frame)
        val geometry=readGeometry(key,::checkpoint) ?: encodeGeometry(world,frame,key,::checkpoint)
        val camera=frame.scene.camera
        val eye=camera.position; val target=camera.target
        val dx=target.x-eye.x; val dy=target.y-eye.y; val dz=target.z-eye.z
        val view=JSONObject().put("x",eye.x+.5).put("y",eye.y-1.62+.5).put("z",eye.z+.5)
            .put("yaw",Math.toDegrees(atan2(-dx,dz))).put("pitch",Math.toDegrees(atan2(-dy,hypot(dx,dz))))
        val ticks=dayTicks(options.zone,options.atmosphere?.visualTime?:options.time)
        val weather=frame.environment.weather
        val animals=JSONArray()
        frame.scene.animals?.initial?.agents?.forEach { agent ->
            val pos=agent.position
            animals.put(JSONObject().put("id",agent.id).put("species",agent.species)
                .put("x",pos.x+.5).put("y",pos.y+.5).put("z",pos.z+.5)
                .put("yaw",Math.toDegrees(-agent.heading)))
        }
        val manifest=JSONObject().put("format",1).put("source",frame.identity.irisSource())
            .put("sections",geometry.getJSONArray("sections")).put("camera",view).put("dayTicks",ticks)
            .put("animals",animals)
            .put("resources",irisResourcePacks(checkNotNull(bridge.parentFile),options.resources?.stack,cancelled))
            .put("raining",weather.kind==NativeWeatherKind.RAIN || weather.kind==NativeWeatherKind.SNOW)
            .put("snowing",weather.kind==NativeWeatherKind.SNOW)
            .put("thundering",weather.thunderstorm).put("witnessX",geometry.getInt("witnessX"))
            .put("witnessY",geometry.getInt("witnessY")).put("witnessZ",geometry.getInt("witnessZ"))
        synchronized(this) {
            checkpoint()
            frame.environment.sky?.let { manifest.put("sky",nightSky(it)) }
            skyOptions=NativeSkyOptions(world.input.spatial.environment==WorldEnvironment.FLOATING,
                world.input.spatial.environment==WorldEnvironment.COAST)
            skyQuality=options.quality
            baseManifest=manifest
            return publishView(manifest)
        }
    }

    @Synchronized
    fun interior(source:String,tag:String,scene:NativeInteriorScene?) {
        study=scene?.let { Study(source,tag,it) }
        baseManifest?.let { publishView(it) }
    }

    private fun publishView(base:JSONObject):String {
        val active=study?.takeIf { it.source==base.getString("source") }
        val manifest=if(active==null) base else withInterior(base,active)
        val revision=objectFile(manifest.toString().toByteArray(Charsets.UTF_8),".json")
        replace(File(bridge,"current"),revision.toByteArray(Charsets.US_ASCII))
        onPublished(manifest.getString("source"),revision)
        return revision
    }

    private fun nightSky(sky:NativeSkyState):JSONObject {
        val night=sky.night
        val age=(acos(2.0*sky.moonPhase.illumination.coerceIn(0f,1f)-1.0)*4/PI).roundToInt()
        val phase=Math.floorMod(if(sky.moonPhase.waxing>0) -age else age,8)
        return JSONObject().put("phase",phase).put("stars",night.stars.toDouble())
            .put("galaxy",night.galaxy.toDouble()).put("aurora",night.aurora.toDouble())
            .put("density",night.density.toDouble()).put("gain",night.gain.toDouble()).put("floating",sky.floating)
            .put("normal",JSONArray(night.galaxyNormal)).put("cold",JSONArray(night.coldDirection))
    }

    private fun dayTicks(zone:String,time:Long):Int {
        val calendar=Calendar.getInstance(java.util.TimeZone.getTimeZone(zone)).apply { timeInMillis=time }
        return Math.floorMod((calendar[Calendar.HOUR_OF_DAY]-6)*1000+calendar[Calendar.MINUTE]*1000/60,24000)
    }

    @Synchronized
    fun atmosphere(source:String,facts:NativeAtmosphereFacts) {
        if(baseManifest?.getString("source")!=source) return
        val kind=facts.weather.kind
        val state=JSONObject().put("source",source).put("dayTicks",dayTicks(facts.inputs.zone,facts.visualTime))
            .put("raining",kind==NativeWeatherKind.RAIN || kind==NativeWeatherKind.SNOW)
            .put("snowing",kind==NativeWeatherKind.SNOW).put("thundering",facts.weather.thunderstorm)
        state.put("sky",nightSky(NativeSky.state(facts.sun,facts.weather,skyQuality,skyOptions)))
        val file=File(bridge,"atmosphere.json")
        val text=state.toString()
        if(!file.isFile || file.length()>4096 || file.readText()!=text) replace(file,text.toByteArray(Charsets.UTF_8))
    }

    private data class Tile(val x:Int,val y:Int,val z:Int)

    private fun withInterior(base:JSONObject,room:Study):JSONObject {
        val manifest=JSONObject(base.toString())
        val sections=manifest.getJSONArray("sections")
        val records=HashMap<Tile,JSONObject>()
        for(i in 0 until sections.length()) {
            val record=sections.getJSONObject(i)
            records[Tile(record.getInt("x"),record.getInt("y"),record.getInt("z"))]=record
        }
        val touched=HashMap<Tile,Section>()
        val eye=room.scene.pose.eye
        val origin=Position3(eye.x,eye.y-NativeInteriorBlocks.EYE_HEIGHT,eye.z-NativeInteriorBlocks.VIEW_Z)
        fun set(x:Int,y:Int,z:Int,state:String) {
            require(y in -64..319 && x in -32768..32767 && z in -32768..32767)
            val tile=Tile(x shr 4,y shr 4,z shr 4)
            val section=touched.getOrPut(tile) {
                Section().also { result -> records[tile]?.let {
                    val hash=it.getString("hash")
                    val bytes=File(objects,hash+".blocks").readBytes()
                    require(sha(bytes)==hash)
                    result.restore(bytes)
                } }
            }
            section.put(((y and 15) shl 8) or ((z and 15) shl 4) or (x and 15),state)
        }
        // The study can intersect terrain. Clear its interior in this derived
        // image only. Removing the view restores the original section hashes.
        for(x in -4..3) for(y in 0..3) for(z in -4..3)
            set((origin.x+x+.5).roundToInt(),(origin.y+y+.5).roundToInt(),(origin.z+z+.5).roundToInt(),"minecraft:air")
        for(block in room.scene.blocks) {
            val id=checkNotNull(block.sourceBlockId)
            val props=block.sourceBlockState.orEmpty().toSortedMap()
            val state=if(props.isEmpty()) id else id+props.entries.joinToString(",","[","]") { (k,v) -> "$k=$v" }
            set((origin.x+block.x).roundToInt(),(origin.y+block.y).roundToInt(),(origin.z+block.z).roundToInt(),state)
        }
        for((tile,section) in touched) {
            val record=records[tile]?:JSONObject().put("x",tile.x).put("y",tile.y).put("z",tile.z).also { sections.put(it) }
            record.put("hash",objectFile(section.bytes(),".blocks"))
        }
        val witness=room.scene.blocks.first()
        return manifest.put("source",room.source+room.tag)
            .put("furnishings",irisFurnishings(room.scene.furnishings))
            .put("camera",JSONObject().put("x",eye.x+.5).put("y",eye.y+.5-NativeInteriorBlocks.EYE_HEIGHT)
                .put("z",eye.z+.5).put("pitch",Math.toDegrees(room.scene.pose.pitch)).put("yaw",180))
            .put("witnessX",(origin.x+witness.x).roundToInt()).put("witnessY",(origin.y+witness.y).roundToInt())
            .put("witnessZ",(origin.z+witness.z).roundToInt())
    }

    private fun objectFile(bytes:ByteArray,suffix:String,verified:MutableSet<String>?=null):String {
        val hash=sha(bytes)
        if (verified != null && !verified.add(hash)) return hash
        val path=File(objects,hash+suffix)
        if(!path.isFile || path.length()!=bytes.size.toLong() || sha(path.readBytes())!=hash) replace(path,bytes)
        return hash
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
            java.nio.file.Files.move(temp.toPath(),target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
}
