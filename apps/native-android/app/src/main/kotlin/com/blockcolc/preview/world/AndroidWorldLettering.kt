package com.blockcolc.preview.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.blockcolc.preview.R
import com.blockcolc.world.NativePixelTexture
import com.blockcolc.world.WorldLetterRasterizer
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max

/** Cache unlit world-space glyph textures, including the soft alpha field around each stroke. */
internal class AndroidWorldLettering(context:Context,style:String):WorldLetterRasterizer {
    private val pixel=style=="pixel"
    private val font=if(pixel)requireNotNull(ResourcesCompat.getFont(context,R.font.fusion_pixel_12px_zh_hans)) else Typeface.DEFAULT
    private val glow=BlurMaskFilter(1.8f,BlurMaskFilter.Blur.NORMAL)
    private val cache=object:LruCache<String,NativePixelTexture>(3*1024*1024){
        override fun sizeOf(key:String,value:NativePixelTexture)=value.width*value.height*4
    }
    override fun lettering(text:String):NativePixelTexture=lettering(text,false)
    override fun lettering(text:String,brightBackground:Boolean):NativePixelTexture{
        val key=(if(brightBackground)"bright/" else "normal/")+text
        cache.get(key)?.let{return it}
        val clock=text.matches(Regex("[0-9]{1,4}:[0-9]{2}"))
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply{
            typeface=font
            if(clock && !pixel)fontFeatureSettings="tnum"
            textSize=if(clock)84f else 60f
            textAlign=Paint.Align.CENTER
        }
        val lines=ArrayList<String>()
        for(raw in text.take(512).split('\n')){
            var start=0
            while(start<raw.length){
                val count=paint.breakText(raw,start,raw.length,true,850f,null).coerceAtLeast(1)
                lines+=raw.substring(start,start+count);start+=count
            }
        }
        if(lines.isEmpty())lines+=""
        val pad=8
        val fullWidth=max(4,ceil(lines.maxOf{paint.measureText(it)}).toInt()+pad*2)
        val metrics=paint.fontMetrics
        val lineHeight=ceil(metrics.descent-metrics.ascent).toInt()
        val fullHeight=lineHeight*lines.size+pad*2
        // Ordinary glyphs retain native resolution. A long multiline note is supersampled
        // only as far as its small world surface can use, with bounded temporary allocations.
        val density=minOf(1.0,kotlin.math.sqrt(512.0*1024/(fullWidth.toDouble()*fullHeight)),4096.0/fullHeight)
        val width=max(4,(fullWidth*density).toInt())
        val height=max(4,(fullHeight*density).toInt())
        val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        try{
            val canvas=Canvas(bitmap).apply{scale(density.toFloat(),density.toFloat())}
            for((row,line)in lines.withIndex()){
                val y=pad-metrics.ascent+row*lineHeight
                val x=fullWidth*.5f
                paint.style=Paint.Style.FILL;paint.color=Color.argb(if(brightBackground)44 else 62,244,250,255);paint.maskFilter=glow
                canvas.drawText(line,x,y,paint)
                paint.maskFilter=null;paint.style=Paint.Style.STROKE
                // Leave a visible outer edge after the white fill covers the inner half
                // and mip filtering shrinks a two-line title against the midday sky.
                paint.strokeWidth=if(brightBackground)5.8f else 1.9f
                paint.strokeJoin=Paint.Join.ROUND
                paint.color=if(brightBackground)Color.argb(245,18,27,32) else Color.argb(151,33,49,60)
                canvas.drawText(line,x,y,paint)
                paint.style=Paint.Style.FILL;paint.color=Color.WHITE
                canvas.drawText(line,x,y,paint)
            }
            val colors=IntArray(width*height);bitmap.getPixels(colors,0,width,0,0,width,height)
            val pixels=ByteBuffer.allocate(colors.size*4)
            for(c in colors){
                pixels.put(Color.red(c).toByte());pixels.put(Color.green(c).toByte())
                pixels.put(Color.blue(c).toByte());pixels.put(Color.alpha(c).toByte())
            }
            pixels.flip()
            return NativePixelTexture(width,height,pixels,mipmaps=true,wrapS=1001,wrapT=1001,minFilter=1008,magFilter=1006,anisotropy=1f)
                .also{cache.put(key,it)}
        }finally{bitmap.recycle()}
    }
}
