package com.blockcolc.world

import java.nio.ByteBuffer
import kotlin.math.*

/** Transparent pixel strokes sampled by the same depth-tested world material as the lettering. */
sealed interface WorldInkGraphic {
    data class Scale(val selected:Int):WorldInkGraphic
    data class Trend(val minutes:List<Int>):WorldInkGraphic
    fun texture():NativePixelTexture {
        val w=97
        val h=if(this is Scale)9 else 31
        val pixels=ByteBuffer.allocate(w*h*4)
        fun dot(x:Int,y:Int,color:Int){
            if(x !in 0 until w || y !in 0 until h)return
            val i=(y*w+x)*4
            pixels.put(i,(color shr 16).toByte());pixels.put(i+1,(color shr 8).toByte());pixels.put(i+2,color.toByte());pixels.put(i+3,255.toByte())
        }
        fun line(x0:Int,y0:Int,x1:Int,y1:Int,color:Int){
            val n=max(1,max(abs(x1-x0),abs(y1-y0)))
            for(i in 0..n){val x=x0+(i*(x1-x0).toDouble()/n).roundToInt();val y=y0+(i*(y1-y0).toDouble()/n).roundToInt()
                dot(x,y+1,0x413c2c);dot(x,y,color)}
        }
        when(this){
            is Scale->{
                line(2,4,94,4,0xf8e9c1)
                for(i in 0..12){
                    val x=2+i*92/12;val half=if(i==selected)3 else if(i%3==0)2 else 1
                    line(x,4-half,x,4+half,if(i==selected)0xffbc52 else 0xf8e9c1)
                    if(i==selected)line(x+1,4-half,x+1,4+half,0xffce68)
                }
            }
            is Trend->{
                require(minutes.size in 2..14 && minutes.all{it>=0})
                val peak=minutes.max().coerceAtLeast(1)
                val points=minutes.mapIndexed{i,v->(3+i*90/(minutes.size-1)) to (h-5-(v.toDouble()/peak*(h-10)).roundToInt())}
                for((a,b) in points.zipWithNext())line(a.first,a.second,b.first,b.second,0xffe8af)
                for((x,y) in points)for(dx in -1..1)for(dy in -1..1){dot(x+dx,y+dy+1,0x4d482e);dot(x+dx,y+dy,0xffdf7b)}
            }
        }
        return NativePixelTexture(w,h,pixels,mipmaps=false,wrapS=1001,wrapT=1001,minFilter=1003,magFilter=1003,anisotropy=1f)
    }
}
