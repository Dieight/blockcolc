package com.blockcolc.world

import java.nio.ByteBuffer
import kotlin.math.*

/** Subpixel world-space ruler with a smooth UV coverage field around its white ticks. */
data class WorldTimeTicks(val selected:Int) {
    init{require(selected in 0..12)}
    fun texture(brightBackground:Boolean=false):NativePixelTexture=images[selected+(if(brightBackground)13 else 0)].value
    private fun rasterize(bright:Boolean):NativePixelTexture {
        val width=256;val height=31
        val pixels=ByteBuffer.allocate(width*height*4)
        val center=(height-1)*.5
        val edgeColor=intArrayOf(33,49,60)
        for(y in 0 until height)for(x in 0 until width){
            var distance=hypot(max(0.0,max(7.0-x,x-(width-8.0))),abs(y-center))-.74
            for(i in 0..12){
                val px=7.0+i*(width-15.0)/12
                val half=if(i==selected)8.0 else if(i%3==0)4.8 else 2.4
                distance=min(distance,hypot(x-px,max(0.0,abs(y-center)-half))-if(i==selected)1.2 else .75)
            }
            val core=(.65-distance).coerceIn(0.0,1.0)
            val edge=(1.32-distance).coerceIn(0.0,1.0)*(if(bright).80 else .49)
            val glow=.16*exp(-max(0.0,distance).pow(2)/4.0)
            val dark=edge*(1-core);val halo=glow*(1-core)*(1-edge)
            val alpha=core+dark+halo
            for(darkColor in edgeColor){
                val channel=if(alpha>.003)(255*(core+halo)+darkColor*dark)/alpha else 255.0
                pixels.put(channel.roundToInt().toByte())
            }
            pixels.put((alpha*255).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=false,wrapS=1001,wrapT=1001,minFilter=1006,magFilter=1006,anisotropy=1f)
    }
    private companion object {
        val images=Array(26){index->lazy{WorldTimeTicks(index%13).rasterize(index>=13)}}
    }
}
