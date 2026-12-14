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

    internal data class InputLayout(val name:String,val format:String,val side:Int,
        val planes:List<Plane>,val capacity:Int,val submitted:Int) {
        data class Plane(val row:Int,val step:Int,val position:Int,val limit:Int)
    }

    fun movie(album:SettlementAlbum,view:AlbumView,temp:File,cancelled:()->Boolean,
              onInput:((InputLayout)->Unit)?=null,sides:IntArray=intArrayOf(640,480),progress:(Int)->Unit) {
        require(sides.all { it in 128..1080 && it%2==0 })
        val mime=MediaFormat.MIMETYPE_VIDEO_AVC
        val encoders=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
            it.isEncoder && it.supportedTypes.contains(mime)
        }
        var lastError:Exception?=null
        for(side in sides) for(info in encoders) {
            if(cancelled())throw CancellationException()
            try {
                val caps=info.getCapabilitiesForType(mime)
                if(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible !in caps.colorFormats ||
                    !caps.videoCapabilities.isSizeSupported(side,side))continue
                val format=MediaFormat.createVideoFormat(mime,side,side).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE,if(side>=640)3_000_000 else 1_900_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE,FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                }
                val encoder=MediaCodec.createByCodecName(info.name)
                try {
                    encoder.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.start()
                    val muxer=MediaMuxer(temp.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    try {
                        encode(album,view,encoder,muxer,side,cancelled,onInput,progress)
                    } finally { muxer.release() }
                    return
                } finally { encoder.release() }
            } catch (e:CancellationException) { throw e }
            catch (e:Exception) { lastError=e;temp.delete() }
        }
        throw IllegalStateException("No available AVC encoder",lastError)
    }

    private fun encode(album:SettlementAlbum,view:AlbumView,encoder:MediaCodec,muxer:MediaMuxer,
                       side:Int,cancelled:()->Boolean,onInput:((InputLayout)->Unit)?,progress:(Int)->Unit) {
        val buffer=MediaCodec.BufferInfo()
        val yuv=AlbumYuv(side)
        val scratch=SettlementAlbum.Scratch(side,side)
        var track=-1
        var frames=0
        var written=0
        var verifiedCapacity=0
        var last=SystemClock.elapsedRealtime()
        val base=view.copy(zoom=1f,panX=0f,panY=0f)
        fun checkpoint() {
            if(cancelled())throw CancellationException()
            check(SystemClock.elapsedRealtime()-last<15000) { "Video encoder stopped responding" }
        }
        try {
            encoding@ while(true) {
                checkpoint()
                if(frames<=FRAMES) {
                    val input=encoder.dequeueInputBuffer(5000)
                    if(input>=0) {
                        val pts=1_000_000L*frames/FPS
                        if(frames==FRAMES) encoder.queueInputBuffer(input,0,0,pts,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            val state=album.playback(frames.toFloat()/(FRAMES-1),base)
                            val caption=LocalDate.ofEpochDay(if(frames==0) state.previous else state.day).toString()
                            val image=album.frame(state,side,side,caption,scratch).pixels
                            image.getPixels(scratch.colors,0,side,0,0,side,side)
                            // Each getInput* invalidates earlier views of this input index.
                            val capacity=yuv.prepare(checkNotNull(encoder.getInputBuffer(input)))
                            val inputImage=checkNotNull(encoder.getInputImage(input))
                            check(inputImage.width==side && inputImage.height==side)
                            val planes=inputImage.planes
                            val (y,u,v)=planes
                            val padded=capacity>yuv.packedSize
                            val expected=if(capacity!=verifiedCapacity) IntArray(256) else null
                            val layout=if(frames==0 && onInput!=null) planes.map {
                                InputLayout.Plane(it.rowStride,it.pixelStride,it.buffer.position(),it.buffer.limit())
                            } else null
                            yuv.write(scratch.colors,y.asAlbumPlane(),u.asAlbumPlane(),v.asAlbumPlane(),expected)
                            val bytes=if(padded || expected!=null)
                                yuv.submittedBytes(checkNotNull(encoder.getInputBuffer(input)),capacity,expected)
                            else yuv.packedSize
                            verifiedCapacity=capacity
                            if(layout!=null) onInput?.invoke(InputLayout(encoder.name,encoder.inputFormat.toString(),
                                side,layout,capacity,bytes))
                            encoder.queueInputBuffer(input,0,bytes,pts,0)
                            progress((frames+1)*99/FRAMES)
                        }
                        frames++
                        last=SystemClock.elapsedRealtime()
                    }
                }
                // Release every available output before trying for another input.
                // Once EOS has been queued the codec is our only source of progress.
                while(true) {
                    checkpoint()
                    val output=encoder.dequeueOutputBuffer(buffer,if(frames>FRAMES)10000L else 0L)
                    when {
                        output==MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        output==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(track<0)
                            track=muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                        }
                        output>=0 -> {
                            try {
                                if(buffer.size>0 && buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0) {
                                    check(track>=0)
                                    val data=checkNotNull(encoder.getOutputBuffer(output))
                                    data.position(buffer.offset)
                                    data.limit(buffer.offset+buffer.size)
                                    muxer.writeSampleData(track,data,buffer)
                                    written++
                                }
                            } finally { encoder.releaseOutputBuffer(output,false) }
                            if(buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0) break@encoding
                            last=SystemClock.elapsedRealtime()
                        }
                    }
                }
            }
            check(written==FRAMES)
            muxer.stop()
        } finally { scratch.bitmap.recycle() }
    }

    private fun Image.Plane.asAlbumPlane()=AlbumPlane(buffer,rowStride,pixelStride)
}
