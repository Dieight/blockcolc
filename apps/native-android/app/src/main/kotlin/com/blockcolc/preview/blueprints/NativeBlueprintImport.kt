package com.blockcolc.preview.blueprints

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import com.blockcolc.world.importing.NativeLitematic
import com.blockcolc.world.importing.NativeLitematicError
import com.blockcolc.world.importing.NativeLitematicResult
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference
import java.io.InputStream

data class NativeBlueprintImportView(val busy:Boolean=false,val candidate:NativeLitematicResult?=null,val error:String?=null,val diagnostic:String?=null)

/** Activity/composition-owned parsing lane, never a second business writer.
 * Closing invalidates delivery and cancels both the provider and CPU traversal. */
class NativeBlueprintImport(context:Context):AutoCloseable {
    companion object {
        @Volatile private var instance:NativeBlueprintImport?=null
        fun get(context:Context):NativeBlueprintImport=instance?:synchronized(this){instance?:NativeBlueprintImport(context.applicationContext).also{instance=it}}
    }
    private val resolver=context.applicationContext.contentResolver
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor{Thread(it,"blockcolc-blueprint-import")}
    private val stream=AtomicReference<InputStream?>()
    private var task:Future<*>?=null
    private var signal:CancellationSignal?=null
    private var sequence=0L
    @Volatile private var closed=false
    @Volatile private var epoch=0L
    private var current=NativeBlueprintImportView()
    private val listeners=mutableSetOf<(NativeBlueprintImportView)->Unit>()
    fun snapshot()=current
    fun subscribe(listener:(NativeBlueprintImportView)->Unit):()->Unit {listeners+=listener;listener(current);return{listeners-=listener}}
    private fun publish(value:NativeBlueprintImportView){current=value;listeners.toList().forEach{it(value)}}
    fun clear(){check(Looper.myLooper()==Looper.getMainLooper());cancel();publish(NativeBlueprintImportView())}
    /** A rotation retires unfinished provider work but retains an already
     * parsed draft, including one awaiting a failed business-save retry. */
    fun cancelParsing(){if(current.busy)clear()}
    private fun cancel(){epoch=++sequence;signal?.cancel();signal=null;task?.cancel(true);task=null;runCatching{stream.getAndSet(null)?.close()}}
    fun import(uri:Uri){
        check(Looper.myLooper()==Looper.getMainLooper());if(closed)return;cancel();val token=epoch;val cancellation=CancellationSignal();signal=cancellation
        publish(NativeBlueprintImportView(busy=true))
        task=worker.submit{
            var result:NativeLitematicResult?=null;var error:String?=null;var diagnostic:String?=null
            try{
                resolver.openAssetFileDescriptor(uri,"r",cancellation)?.use{descriptor->
                    descriptor.createInputStream().use{input->stream.set(input)
                        try{result=NativeLitematic.parse(input,cancelled={closed||epoch!=token||cancellation.isCanceled})}finally{stream.compareAndSet(input,null)}}
                }?:throw java.io.IOException("Cannot open blueprint file")
            }catch(_:CancellationException){return@submit}catch(_:android.os.OperationCanceledException){return@submit}
            catch(e:Exception){
                val parsed=e as? NativeLitematicError
                error=parsed?.code?:"BLUEPRINT_READ_FAILED"
                diagnostic=parsed?.diagnostic?.name
            }
            catch(_:OutOfMemoryError){error="BLUEPRINT_OOM";diagnostic="BLUEPRINT_OOM"}
            main.post{if(!closed&&epoch==token){task=null;signal=null;publish(NativeBlueprintImportView(candidate=result,error=error,diagnostic=diagnostic))}}
        }
    }
    override fun close(){if(closed)return;closed=true;cancel();listeners.clear();worker.shutdownNow()}
}

private fun isJsWhitespace(c:Char):Boolean =
    c in "\t\n\u000b\u000c\r \u00a0\u1680\u2028\u2029\u202f\u205f\u3000\ufeff" || c in '\u2000'..'\u200a'

private fun findTopLevelTitleSpan(header:String):IntRange? {
    val key="\"title\":"
    val at=header.indexOf(key)
    if(at<0)return null
    var i=at+key.length
    while(i<header.length&&header[i].isWhitespace())i++
    if(i>=header.length||header[i]!='"')return null
    val start=i
    i++
    while(i<header.length){
        val c=header[i]
        if(c=='\\'){i+=2;continue}
        if(c=='"')return start..i
        i++
    }
    return null
}

internal fun normalizeImportedBuildingTitle(canonical:String):String = runCatching {
    val voxelsMarker=canonical.indexOf(",\"voxels\":[")
    if(voxelsMarker>0){
        val header=canonical.substring(0,voxelsMarker)
        val span=findTopLevelTitleSpan(header)
        if(span!=null){
            val raw=org.json.JSONObject("{\"t\":${header.substring(span.first,span.last+1)}}").getString("t")
            val trimmed=raw.trim(::isJsWhitespace)
            val end=if(trimmed.length>80){
                if(Character.isHighSurrogate(trimmed[79])) 79 else 80
            }else trimmed.length
            val bounded=trimmed.substring(0,end).trim(::isJsWhitespace)
            val safe=bounded.ifEmpty{"Untitled"}
            if(safe==raw)return@runCatching canonical
            val quoted=org.json.JSONObject.quote(safe)
            return@runCatching buildString(canonical.length-span.count()+quoted.length){
                append(canonical,0,span.first)
                append(quoted)
                append(canonical,span.last+1,canonical.length)
            }
        }
    }
    val json=org.json.JSONObject(canonical)
    val raw=json.opt("title") as? String ?: return@runCatching canonical
    val trimmed=raw.trim(::isJsWhitespace)
    val end=if(trimmed.length>80){
        if(Character.isHighSurrogate(trimmed[79])) 79 else 80
    }else trimmed.length
    val bounded=trimmed.substring(0,end).trim(::isJsWhitespace)
    val safe=bounded.ifEmpty{"Untitled"}
    if(safe==raw)canonical else json.put("title",safe).toString()
}.getOrDefault(canonical)
