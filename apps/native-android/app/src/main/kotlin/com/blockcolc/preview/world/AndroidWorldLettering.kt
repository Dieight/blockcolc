package com.blockcolc.preview.world

import android.content.Context
import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import com.blockcolc.preview.R
import com.blockcolc.world.*
import java.nio.ByteBuffer
import kotlin.math.*

/** Individual pixel-glyph masks for physical inscriptions. Nearest sampling, a one-pixel dark
 * outline and transparent negative space preserve their silhouette on snow, night or wood. */
internal class AndroidWorldLettering(context:Context,private val style:String="pixel"):WorldLetterRasterizer {
    private val font=ResourcesCompat.getFont(context,R.font.fusion_pixel_12px_zh_hans) ?: Typeface.MONOSPACE
    private val cache=android.util.LruCache<String,NativePixelTexture>(128)
    override fun lettering(text:String):NativePixelTexture{
        cache.get(text)?.let{return it}
        val numeric=text.any(Char::isDigit) && text.none(Char::isLetter)
        val pixel=style=="pixel" || numeric
        val paint=Paint().apply{typeface=if(pixel)font else Typeface.DEFAULT;textSize=if(pixel)12f else 17f;isAntiAlias=false;isSubpixelText=false}
        val lines=ArrayList<String>()
        for(raw in text.take(512).split('\n')){
            var start=0
            while(start<raw.length){
                val count=paint.breakText(raw,start,raw.length,true,if(pixel)156f else 226f,null).coerceAtLeast(1)
                lines+=raw.substring(start,start+count)
                start+=count
            }
        }
        if(lines.isEmpty())lines+=""
        val width=max(4,ceil(lines.maxOf{paint.measureText(it)}).toInt()+4)
        val metrics=paint.fontMetrics
        val lineHeight=max(12,ceil(metrics.descent-metrics.ascent).toInt())
        val height=lineHeight*lines.size+4
        val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        try{
            val canvas=Canvas(bitmap)
            paint.textAlign=Paint.Align.CENTER
            for((row,line)in lines.withIndex()){
                val baseline=2f-metrics.ascent+row*lineHeight
                paint.color=0xff243330.toInt()
                for(dx in -1..1)for(dy in -1..1)canvas.drawText(line,width*.5f+dx,baseline+dy+1,paint)
                paint.color=0xfffff0c8.toInt()
                canvas.drawText(line,width*.5f,baseline,paint)
            }
            val pixels=IntArray(width*height);bitmap.getPixels(pixels,0,width,0,0,width,height)
            val rgba=ByteBuffer.allocate(pixels.size*4)
            for(pixel in pixels){rgba.put(Color.red(pixel).toByte());rgba.put(Color.green(pixel).toByte());rgba.put(Color.blue(pixel).toByte());rgba.put(Color.alpha(pixel).toByte())}
            rgba.flip()
            return NativePixelTexture(width,height,rgba,mipmaps=false,wrapS=1001,wrapT=1001,minFilter=1003,magFilter=1003,anisotropy=1f).also{cache.put(text,it)}
        }finally{bitmap.recycle()}
    }
}
