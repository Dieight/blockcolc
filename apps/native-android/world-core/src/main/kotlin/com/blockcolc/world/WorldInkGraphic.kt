package com.blockcolc.world

import java.nio.ByteBuffer
import kotlin.math.*

/** Subpixel world-space ruler with a smooth UV coverage field around its white ticks. */
data class WorldTimeTicks(val selected:Int) {
    init{require(selected in 0..12)}
    fun texture():NativePixelTexture=images[selected].value
    private fun rasterize():NativePixelTexture {
        val width=256;val height=31
        val pixels=ByteBuffer.allocate(width*height*4)
        val center=(height-1)*.5
        for(y in 0 until height)for(x in 0 until width){
            var distance=hypot(max(0.0,max(7.0-x,x-(width-8.0))),abs(y-center))-.74
            for(i in 0..12){
                val px=7.0+i*(width-15.0)/12
                val half=if(i==selected)8.0 else if(i%3==0)4.8 else 2.4
                distance=min(distance,hypot(x-px,max(0.0,abs(y-center)-half))-if(i==selected)1.2 else .75)
            }
            val core=(.65-distance).coerceIn(0.0,1.0)
            val glow=.26*exp(-max(0.0,distance).pow(2)/5.6)
            val alpha=core+(1-core)*glow
            pixels.put(250.toByte());pixels.put(253.toByte());pixels.put(255.toByte());pixels.put((alpha*255).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=false,wrapS=1001,wrapT=1001,minFilter=1006,magFilter=1006,anisotropy=1f)
    }
    private companion object {
        val images=Array(13){index->lazy{WorldTimeTicks(index).rasterize()}}
    }
}
