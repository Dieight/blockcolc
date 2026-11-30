package com.blockcolc.preview.world

import android.content.Context
import com.blockcolc.domain.DomainDocument
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/** Android composition-root owner for CPU generation and its optional derived
 * file cache. Feature pages do not receive it; the host supplies immutable
 * committed documents and its delivery dispatcher. GPU ownership is separate. */
class NativeWorldSession(context:Context,deliver:(Runnable)->Unit,directory:File=File(context.cacheDir,"native-world"),
    compactGeometry:Boolean=true):AutoCloseable {
    private val gate=Any()
    private var closed=false
    private var caches:CacheFiles?=null
    private val application=context.applicationContext
    internal val irisFrames = if (android.os.Build.VERSION.SDK_INT >= 26 && application.applicationInfo.splitNames?.contains("blockcolc_iris") == true)
        kotlinx.coroutines.flow.MutableStateFlow<Pair<String,String>?>(null) else null
    private val iris = irisFrames?.let { frames ->
        IrisWorldExport(File(application.noBackupFilesDir,"iris/game/bridge")) { source,digest -> frames.value=source to digest }
    }
    private val packetAllocator=AndroidPacketBuffers(application)
    private val signRasterizer=AndroidSignRasterizer()
    private class CacheFiles(val terrain:AndroidTerrainCache,val scenery:AndroidSceneryCache,val blueprints:AndroidBlueprintCache,
        val structures:AndroidStructureCache,val staticWorld:AndroidStaticWorldCache?,val paperWorld:AndroidStaticWorldCache?):AutoCloseable {
        override fun close(){terrain.close();scenery.close();blueprints.close();structures.close();staticWorld?.close();paperWorld?.close()}
    }
    private val resources=com.blockcolc.preview.resources.NativeWorldResourcePreparation(com.blockcolc.preview.resources.NativeResourceController.get(application))
    private val worker=WorldGenerationWorker(deliver,signRasterizer,builderFactory={
        // Both resource loading and filesystem preparation start on the worker.
        val terrain=AndroidTerrainCache(application,directory)
        val scenery=try{AndroidSceneryCache(application,directory)}catch(error:Exception){terrain.close();throw error}
        val blueprints=try{AndroidBlueprintCache(application,directory)}catch(error:Exception){terrain.close();scenery.close();throw error}
        val structures=try{AndroidStructureCache(application,directory)}catch(error:Exception){terrain.close();scenery.close();blueprints.close();throw error}
        val staticWorld=try{AndroidStaticWorldCache(application,directory)}catch(_:Exception){null}
        val paperWorld=try{AndroidStaticWorldCache(application,File(directory,"paper"))}catch(_:Exception){null}
        val files=CacheFiles(terrain,scenery,blueprints,structures,staticWorld,paperWorld)
        synchronized(gate){
            if(closed){files.close();throw CancellationException("World owner closed")}
            caches=files
        }
        WorldPlanBuilder(sources=NativeBlueprintSources(renderCache=blueprints),terrainCache=terrain,sceneryCache=scenery,
            structures=com.blockcolc.world.generation.OriginalStructureCache(storage=structures))
    },resourcePreparation=resources::prepare,closeResourcePreparation=resources::close,packetAllocator=packetAllocator,
        packetCompilerFactory={synchronized(gate){
            NativeWorldPacketCompiler(signRasterizer,packetAllocator,true,caches?.staticWorld,caches?.paperWorld,compactGeometry)
        }},publishIris=iris?.let { exporter -> { terrain,frame,options,cancelled ->
            val prefs=application.getSharedPreferences("iris-renderer",Context.MODE_PRIVATE)
            if (prefs.getBoolean("enabled",false)) {
                try { exporter.publish(terrain,frame,options,cancelled) }
                catch (e:CancellationException) { throw e }
                catch (e:Exception) {
                    prefs.edit().putBoolean("enabled",false).putString("error","world-export").apply()
                    android.util.Log.w("BlockcolcWorld","Iris world export failed",e)
                }
            }
        }},irisActive=::irisEnabled)
    fun request(identity:WorldRequestIdentity,document:DomainDocument,options:WorldTerrainOptions=WorldTerrainOptions(),
        onReady:(PreparedWorldRequest)->Unit,onFailure:(Exception)->Unit)=worker.request(identity,document,options,onReady,onFailure,null)
    fun request(identity:WorldRequestIdentity,document:DomainDocument,options:WorldTerrainOptions=WorldTerrainOptions(),
        onReady:(PreparedWorldRequest)->Unit,onFailure:(Exception)->Unit,onProgress:((Float)->Unit)?)=worker.request(identity,document,options,onReady,onFailure,onProgress)
    fun cancelPending()=worker.cancelPending()
    internal fun requestIris(identity:WorldRequestIdentity,regenerate:()->Unit)=worker.requestIris(identity,regenerate)
    internal fun releaseIris()=worker.releaseIris()
    internal fun irisEnabled()=iris!=null && application.getSharedPreferences("iris-renderer",Context.MODE_PRIVATE).getBoolean("enabled",false)
    internal fun irisAtmosphere(identity:WorldRequestIdentity,facts:com.blockcolc.world.NativeAtmosphereFacts) {
        if (irisEnabled() && !synchronized(gate){closed}) runCatching { iris?.atmosphere(identity.irisSource(),facts) }
            .onFailure { android.util.Log.w("BlockcolcWorld","Iris atmosphere update failed",it) }
    }
    internal fun irisInterior(identity:WorldRequestIdentity,tag:String,scene:com.blockcolc.world.NativeInteriorScene?) {
        if (!irisEnabled() || synchronized(gate){closed}) return
        try { iris?.interior(identity.irisSource(),tag,scene) }
        catch (failure:Exception) {
            application.getSharedPreferences("iris-renderer",Context.MODE_PRIVATE).edit()
                .putBoolean("enabled",false).putString("error","Iris 书房同步失败 / Study export failed").apply()
            android.util.Log.w("BlockcolcWorld","Iris study export failed",failure)
        }
    }
    internal fun paperCacheStatsForTest()=synchronized(gate){caches?.paperWorld?.stats}
    override fun close(){
        val files=synchronized(gate){if(closed)return;closed=true;caches}
        worker.close()
        files?.close()
    }
    internal fun awaitCacheWritesForTest(timeout:Long,unit:TimeUnit):Boolean {
        val files=synchronized(gate){caches}?:return false
        val terrain=files.terrain.awaitWritesForTest(timeout,unit)
        val scenery=files.scenery.awaitWritesForTest(timeout,unit)
        val blueprints=files.blueprints.awaitWritesForTest(timeout,unit)
        val structures=files.structures.awaitWritesForTest(timeout,unit)
        return terrain&&scenery&&blueprints&&structures
    }
    internal fun awaitTermination(timeout:Long,unit:TimeUnit):Boolean {
        val world=worker.awaitTermination(timeout,unit)
        val files=synchronized(gate){caches}?:return world
        val terrain=files.terrain.awaitTermination(timeout,unit)
        val scenery=files.scenery.awaitTermination(timeout,unit)
        val blueprints=files.blueprints.awaitTermination(timeout,unit)
        val structures=files.structures.awaitTermination(timeout,unit)
        val staticWorld=files.staticWorld?.awaitTermination(timeout,unit)?:true
        val paperWorld=files.paperWorld?.awaitTermination(timeout,unit)?:true
        return world&&terrain&&scenery&&blueprints&&structures&&staticWorld&&paperWorld
    }
}
