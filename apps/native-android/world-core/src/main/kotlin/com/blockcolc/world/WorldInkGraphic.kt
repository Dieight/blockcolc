package com.blockcolc.world

import java.nio.ByteBuffer
import kotlin.math.*

interface WorldInkGraphic {
    fun texture(brightBackground:Boolean=false):NativePixelTexture
}

/** A faint locator at the outer margin of an inscription. It belongs to that physical face. */
object WorldInkAnchor:WorldInkGraphic {
    private val bright by lazy { raster(true) }
    private val dim by lazy { raster(false) }
    override fun texture(brightBackground:Boolean)=if(brightBackground)bright else dim
    private fun raster(bright:Boolean):NativePixelTexture{
        val width=62;val height=22;val pixels=ByteBuffer.allocate(width*height*4)
        for(y in 0 until height)for(x in 0 until width){
            val elbow=hypot(x-9.0,y-10.0)-2.45
            val line=hypot(x.toDouble()-x.toDouble().coerceIn(14.0,55.0),y-10.0)-1.04
            val d=min(elbow,line)
            val core=(.65-d).coerceIn(0.0,1.0)*(if(bright).92 else .72)
            val rim=(1.42-d).coerceIn(0.0,1.0)*(1-core)*(if(bright).65 else .19)
            val alpha=core+rim
            val ink=if(bright)76 else 225
            val edge=if(bright)218 else 42
            val c=if(alpha>0.0)((ink*core+edge*rim)/alpha).roundToInt() else ink
            pixels.put(c.toByte()).put(c.toByte()).put(c.toByte()).put((alpha*255).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=true,wrapS=1001,wrapT=1001,minFilter=1008,magFilter=1006)
    }
}

/** A quiet end mark for an available direction, on the same face as the index. */
internal enum class WorldGalleryArrow : WorldInkGraphic {
    PREVIOUS, NEXT;
    private val light by lazy { raster(false) }
    private val dark by lazy { raster(true) }
    override fun texture(brightBackground: Boolean) = if (brightBackground) dark else light

    private fun raster(bright: Boolean): NativePixelTexture {
        val width = 24
        val height = 40
        val pixels = ByteBuffer.allocate(width*height*4)
        val ink = if (bright) intArrayOf(29,49,59) else intArrayOf(221,233,225)
        for (y in 0 until height) for (x in 0 until width) {
            val u = (if (this == PREVIOUS) x else width-1-x) - 6.0
            val v = abs(y-19.5)
            val t = ((u*11 + v*13) / (11*11 + 13*13)).coerceIn(0.0,1.0)
            val coverage = (2.45 - hypot(u-11*t,v-13*t)).coerceIn(0.0,1.0)
            for (c in ink) pixels.put(c.toByte())
            pixels.put((coverage*222).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=true,wrapS=1001,wrapT=1001,minFilter=1008,magFilter=1006)
    }
}

/** The finite, irregular falloff reaches transparent well inside the quad at every edge. */
object WorldAirField:WorldInkGraphic {
    private val light by lazy { field(true) }
    private val shade by lazy { field(false) }
    override fun texture(brightBackground:Boolean)=if(brightBackground)light else shade
    private fun field(bright:Boolean):NativePixelTexture {
        val width=156;val height=87;val pixels=ByteBuffer.allocate(width*height*4)
        for(y in 0 until height)for(x in 0 until width){
            val u=2.0*(x+.5)/width-1;val v=2.0*(y+.5)/height-1
            val bend=.072*sin(u*3.8)+u*.075
            val radius=u*u/.92+(v-bend)*(v-bend)/.84
            val smooth=(1.0-radius).coerceIn(0.0,1.0)
            val veil=exp(-radius*1.55)*smooth*smooth*(.85+.15*cos((u-v)*3.5))
            pixels.put((if(bright)34 else 164).toByte()).put((if(bright)52 else 191).toByte())
                .put((if(bright)62 else 195).toByte()).put((veil*(if(bright)42 else 13)).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=true,wrapS=1001,wrapT=1001,minFilter=1008,magFilter=1006)
    }
}

/** Each stroke belongs to one of the seven days, oldest first. */
data class WorldWeekInk(val levels:List<Int>):WorldInkGraphic {
    init { require(levels.size==7 && levels.all{it in 0..4}) }
    override fun texture(brightBackground:Boolean):NativePixelTexture {
        val width=119;val height=24;val pixels=ByteBuffer.allocate(width*height*4)
        val color=if(brightBackground)intArrayOf(37,55,63) else intArrayOf(221,233,225)
        val edgeColor=if(brightBackground)220 else 44
        for(y in 0 until height)for(x in 0 until width){
            val index=(x/17).coerceIn(0,6);val level=levels[index]
            val px=(x%17)-8.0;val bottom=19.0;val top=bottom-level*3.85
            val d=hypot(px,(y.toDouble()-y.toDouble().coerceIn(top,bottom)))-1.76
            val edge=(.72-d).coerceIn(0.0,1.0)*(if(level>0).86+.035*level else .78)
            val outline=(1.35-d).coerceIn(0.0,1.0)*(1.0-edge)*(if(brightBackground).29 else .23)
            val alpha=edge+outline
            for(c in color)pixels.put((if(alpha>.002)(c*edge+edgeColor*outline)/alpha else c.toDouble()).roundToInt().toByte())
            pixels.put((alpha*255).roundToInt().toByte())
        }
        pixels.flip()
        return NativePixelTexture(width,height,pixels,mipmaps=true,wrapS=1001,wrapT=1001,minFilter=1008,magFilter=1006)
    }
}

/** Subpixel world-space ruler with a smooth UV coverage field around its white ticks. */
data class WorldTimeTicks(val selected:Int):WorldInkGraphic {
    init{require(selected in 0..12)}
    override fun texture(brightBackground:Boolean):NativePixelTexture=images[selected+(if(brightBackground)13 else 0)].value
    private fun rasterize(bright:Boolean):NativePixelTexture {
        val width=256;val height=31
        val pixels=ByteBuffer.allocate(width*height*4)
        val center=(height-1)*.5
        val edgeColor=intArrayOf(33,49,60)
        for(y in 0 until height)for(x in 0 until width){
            var distance=hypot(max(0.0,max(13.0-x,x-(width-14.0))),abs(y-center))-.60
            for(i in 0..12){
                val px=15.0+i*(width-31.0)/12
                val half=if(i==selected)7.6 else if(i%3==0)4.6 else 2.1
                distance=min(distance,hypot(x-px,max(0.0,abs(y-center)-half))-if(i==selected).98 else .60)
                if(i==selected)distance=min(distance,hypot(x-px,y-center+8.6)-1.7)
            }
            // Two small open arrowheads communicate horizontal movement without a second label.
            val tip=min(x.toDouble(),width-1.0-x)-4.5
            if(tip in -1.0..4.7)distance=min(distance,abs(abs(y-center)-tip*.84)*.765-.62)
            val core=(.65-distance).coerceIn(0.0,1.0)
            val edge=(1.32-distance).coerceIn(0.0,1.0)*(if(bright).80 else .49)
            val glow=.043*exp(-max(0.0,distance).pow(2)/1.75)
            val dark=edge*(1-core);val halo=glow*(1-core)*(1-edge)
            val alpha=core+dark+halo
            for(darkColor in edgeColor){
                val channel=if(alpha>.003)(211*(core+halo)+darkColor*dark)/alpha else 211.0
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
