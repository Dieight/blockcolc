package com.blockcolc.preview.world

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import kotlinx.coroutines.CancellationException

/** A complete local movie is muxed before anything is copied to a user's document.
 * Encoders may use planar or interleaved chroma and padded rows, even on one phone. */
internal object AlbumExport {
    const val SECONDS=15
    private const val FPS=16
    private const val FRAMES=SECONDS*FPS

    fun postcard(album:SettlementAlbum,view:AlbumView,caption:String,stream:OutputStream) {
        val card=album.frame(view.copy(selected=null),1080,1080,caption).pixels
        try { check(card.compress(Bitmap.CompressFormat.PNG,100,stream)) }
        finally { card.recycle() }
    }

    fun movie(album:SettlementAlbum,view:AlbumView,temp:File,cancelled:()->Boolean,progress:(Int)->Unit) {
        val mime=MediaFormat.MIMETYPE_VIDEO_AVC
        val encoders=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
            it.isEncoder && it.supportedTypes.contains(mime)
        }
        var lastError:Exception?=null
        for(side in intArrayOf(640,480)) for(info in encoders) {
            if(cancelled())throw CancellationException()
            try {
                val caps=info.getCapabilitiesForType(mime)
                if(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible !in caps.colorFormats ||
                    !caps.videoCapabilities.isSizeSupported(side,side))continue
                val format=MediaFormat.createVideoFormat(mime,side,side).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE,if(side==640)3_000_000 else 1_900_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE,FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                }
                val encoder=MediaCodec.createByCodecName(info.name)
                try {
                    encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.start()
                    val muxer=MediaMuxer(temp.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    try {
                        encode(album,view,encoder,muxer,side,cancelled,progress)
                    } finally { muxer.release() }
                    return
                } finally { encoder.release() }
            } catch (e:CancellationException) { throw e }
            catch (e:Exception) { lastError=e;temp.delete() }
        }
        throw IllegalStateException("No available AVC encoder",lastError)
    }

    private fun encode(album:SettlementAlbum,view:AlbumView,encoder:MediaCodec,muxer:MediaMuxer,
                       side:Int,cancelled:()->Boolean,progress:(Int)->Unit) {
        val buffer=MediaCodec.BufferInfo()
        val pixels=IntArray(side*side)
        val scratch=SettlementAlbum.Scratch(side,side)
        var track=-1
        var frames=0
        var written=0
        var last=SystemClock.elapsedRealtime()
        while(true) {
            if(cancelled())throw CancellationException()
            check(SystemClock.elapsedRealtime()-last<15000) { "Video encoder stopped responding" }
            if(frames<=FRAMES){
                val input=encoder.dequeueInputBuffer(5000)
                if(input>=0) {
                    val pts=1_000_000L*frames/FPS
                    if(frames==FRAMES) encoder.queueInputBuffer(input,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else {
                        val state=album.playback(frames.toFloat()/(FRAMES-1),view.copy(zoom=1f,panX=0f,panY=0f))
                        val caption=LocalDate.ofEpochDay(if(frames==0)state.previous else state.day).toString()
                        val image=album.frame(state,side,side,caption,scratch).pixels
                        image.getPixels(pixels,0,side,0,0,side,side)
                        writeYuv(pixels,side,checkNotNull(encoder.getInputImage(input)))
                        encoder.queueInputBuffer(input,0,side*side*3/2,pts,0)
                        progress((frames+1)*99/FRAMES)
                    }
                    frames++
                    last=SystemClock.elapsedRealtime()
                }
            }
            val output=encoder.dequeueOutputBuffer(buffer,if(frames>FRAMES)10000L else 0L)
            if(output==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                check(track<0)
                track=muxer.addTrack(encoder.outputFormat)
                muxer.start()
            } else if(output>=0){
                if(buffer.size>0 && buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0) {
                    check(track>=0)
                    val data=checkNotNull(encoder.getOutputBuffer(output))
                    data.position(buffer.offset)
                    data.limit(buffer.offset+buffer.size)
                    muxer.writeSampleData(track,data,buffer)
                    written++
                }
                encoder.releaseOutputBuffer(output,false)
                if(buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
                last=SystemClock.elapsedRealtime()
            }
        }
        check(written==FRAMES)
        muxer.stop()
    }

    private fun writeYuv(pixels:IntArray,side:Int,image:Image) {
        val (y,u,v)=image.planes
        val yb=y.buffer;val ub=u.buffer;val vb=v.buffer
        val yp=y.pixelStride;val up=u.pixelStride;val vp=v.pixelStride
        for(row in 0 until side) {
            var yi=yb.position()+row*y.rowStride
            var ui=ub.position()+row/2*u.rowStride
            var vi=vb.position()+row/2*v.rowStride
            for(x in 0 until side) {
                val p=pixels[row*side+x]
                val r=p ushr 16 and 255; val g=p ushr 8 and 255; val b=p and 255
                yb.put(yi,(((66*r+129*g+25*b+128) shr 8)+16).toByte())
                yi+=yp
                if((x or row) and 1==0) {
                    ub.put(ui,(((-38*r-74*g+112*b+128) shr 8)+128).toByte())
                    vb.put(vi,(((112*r-94*g-18*b+128) shr 8)+128).toByte())
                    ui+=up
                    vi+=vp
                }
            }
        }
    }
}
