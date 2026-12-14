package com.blockcolc.world.filament

import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/** Single render-thread producer. Completions can run on a driver thread;
 * they only return their own lease, never a newer submission in that slot.
 * No buffer is published before its data is submitted. */
internal class DriverStaging(private val bytes:Int, slots:Int) {
    private val storage=arrayOfNulls<ByteBuffer>(slots)
    private val owners=Array(slots){AtomicReference<Lease?>(null)}
    class Lease(val data:ByteBuffer,private val owner:AtomicReference<Lease?>):Runnable {
        override fun run(){ owner.compareAndSet(this,null) }
    }
    fun acquire():Lease? {
        for(i in storage.indices) {
            val slot=owners[i]
            if(slot.get()!=null)continue
            val data=storage[i] ?: ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).also{storage[i]=it}
            (data as Buffer).clear()
            return Lease(data,slot).also { slot.set(it) }
        }
        return null
    }
    /** Only for a completed synchronous driver drain; a later JNI notification
     * is harmless even after another upload has reused the slot. */
    fun drained(){ for(slot in owners)slot.set(null) }

    /** Drop, never reuse, all backing storage after a scene transaction.
     * An outstanding descriptor still owns its old buffer until completion. */
    fun retire(){
        storage.fill(null)
        for(slot in owners) slot.set(null)
    }
    companion object {
        val onDriver = Executor { it.run() }
    }
}

internal object NativeVertexUploads {
    const val STRIDE=64
    const val CHUNK_VERTICES=16384
    private const val CONVERSION_ROWS=512
    /** Synchronous consumer (including offline conversion). */
    fun each(input:FloatBuffer,count:Int,consume:(destinationBytes:Int,data:ByteBuffer)->Unit) =
        encode(input,count,null,null){ offset,data,_-> consume(offset,data) }

    /** At most two fixed-size staging buffers across all large geometries.
     * The small single-use descriptor follows Filament's normal ownership. */
    fun upload(input:FloatBuffer,count:Int,window:DriverStaging,drain:()->Unit,
               consume:(destinationBytes:Int,data:ByteBuffer,completion:Runnable?)->Unit) =
        encode(input,count,window.takeIf{ count>CHUNK_VERTICES },drain,consume)

    private fun encode(input:FloatBuffer,count:Int,window:DriverStaging?,drain:(()->Unit)?,
                       consume:(Int,ByteBuffer,Runnable?)->Unit){
        require(count in 1..4_000_000&&input.remaining().toLong()==count*12L)
        val floats=input.duplicate()
        val single=if(window==null)ByteBuffer.allocateDirect(minOf(count,CHUNK_VERTICES)*STRIDE).order(ByteOrder.nativeOrder())else null
        val rows=minOf(CONVERSION_ROWS,count)
        val source=FloatArray(rows*12)
        val converted=FloatArray(rows*16)
        var first=0
        while(first<count){
            val lease=if(window==null)null else window.acquire() ?: run {
                // Never wait for an event on this Looper. Drain only if the
                // driver is actually behind, not after the final chunk.
                checkNotNull(drain).invoke()
                window.drained()
                checkNotNull(window.acquire())
            }
            val data=lease?.data?:checkNotNull(single)
            (data as Buffer).clear()
            val staging=data.asFloatBuffer()
            val size=minOf(CHUNK_VERTICES,count-first)
            var remaining=size
            while(remaining>0){
                val batch=minOf(rows,remaining)
                floats.get(source,0,batch*12)
                for(row in 0 until batch){
                    val from=row*12
                    val to=row*16
                    var nx=source[from+3]
                    var ny=source[from+4]
                    var nz=source[from+5]
                    val length=sqrt(nx*nx+ny*ny+nz*nz)
                    if(length>1e-8f){nx/=length;ny/=length;nz/=length}else{nx=0f;ny=1f;nz=0f}
                    var qx=-ny
                    var qy=nx
                    var qw=1f+nz
                    if(qw<1e-6f){qx=1f;qy=0f;qw=1e-6f}
                    val scale=1f/sqrt(qx*qx+qy*qy+qw*qw)
                    converted[to]=source[from]
                    converted[to+1]=source[from+1]
                    converted[to+2]=source[from+2]
                    converted[to+3]=qx*scale
                    converted[to+4]=qy*scale
                    converted[to+5]=0f
                    converted[to+6]=qw*scale
                    for(attribute in 0 until 6)converted[to+7+attribute]=source[from+6+attribute]
                    converted[to+13]=nx
                    converted[to+14]=ny
                    converted[to+15]=nz
                }
                staging.put(converted,0,batch*16)
                remaining-=batch
            }
            (data as Buffer).position(0).limit(size*STRIDE)
            consume(first*STRIDE,data,lease)
            first+=size
        }
    }
}
