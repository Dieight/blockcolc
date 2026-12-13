package com.blockcolc.preview.world

import java.nio.ByteBuffer

/** A codec plane may start mid-buffer. Its last row need only expose the
 * final sample, not the storage padding that follows it. */
internal class AlbumPlane(buffer:ByteBuffer, private val stride:Int, private val step:Int) {
    private val data=buffer.duplicate()
    private val offset=data.position()

    fun write(row:Int, samples:ByteArray, scratch:ByteArray) {
        val span=(samples.size-1L)*step+1
        require(step>0 && stride>=span)
        val start=offset.toLong()+stride.toLong()*row
        require(start+span<=data.limit())
        data.position(start.toInt())
        if(step==1) {
            data.put(samples)
        } else if (step==2 && span<=scratch.size) {
            // Semi-planar U and V usually alias, with either plane first.
            // Preserve the other component rather than assuming NV12 or NV21.
            data.get(scratch,0,span.toInt())
            for(i in samples.indices) scratch[i*2]=samples[i]
            data.position(start.toInt())
            data.put(scratch,0,span.toInt())
        } else {
            for(i in samples.indices) data.put(start.toInt()+i*step,samples[i])
        }
    }
}

/** Reusable, row-sized transfers for a YUV_420_888 encoder input. */
internal class AlbumYuv(private val side:Int) {
    init { require(side>0 && side%2==0) }
    private val y=ByteArray(side)
    private val u=ByteArray(side/2)
    private val v=ByteArray(side/2)
    private val scratch=ByteArray(side)

    val packedSize=side*side*3/2
    private val zeros=ByteArray(16*1024)

    /** An Image exposes strides but not the offsets of its planes in the slot.
     * Initialise gaps before writing. The limited-range conversion below always
     * produces 16..240, so no valid sample can be confused with a zero gap. */
    fun prepare(slot:ByteBuffer):Int {
        val capacity=slot.capacity()
        require(slot.position()==0 && slot.limit()==capacity && capacity>=packedSize)
        if(capacity>packedSize) {
            while(slot.hasRemaining()) slot.put(zeros,0,minOf(zeros.size,slot.remaining()))
            slot.rewind()
        }
        return capacity
    }

    /** Use a fresh view after writing the Image. Include any gaps *between*
     * samples, never the unused allocation after the last sample. */
    fun submittedBytes(slot:ByteBuffer,capacity:Int,expected:IntArray?=null):Int {
        check(slot.limit()==capacity && slot.position()==0 && capacity>=packedSize)
        var end=capacity
        while(end-packedSize>=8 && slot.getLong(end-8)==0L) end-=8
        while(end>packedSize && slot.get(end-1).toInt()==0) end--
        val tail=slot.get(end-1)
        check(tail==y.last() || tail==u.last() || tail==v.last()) { "Cannot map AVC image to input slot" }
        if(expected!=null) {
            // Verify each new slot size against its actual contiguous view.
            // A codec returning a different mapping must fall back, not publish.
            val chunk=ByteArray(16*1024)
            while(slot.hasRemaining()) {
                val size=minOf(chunk.size,slot.remaining())
                slot.get(chunk,0,size)
                for(i in 0 until size) expected[chunk[i].toInt() and 255]--
            }
            slot.rewind()
            check(expected[0]==packedSize-capacity && (1..255).all{expected[it]==0}) {
                "AVC image and buffer disagree"
            }
        }
        return end
    }

    fun write(pixels:IntArray, luma:AlbumPlane, cb:AlbumPlane, cr:AlbumPlane, expected:IntArray?=null) {
        require(pixels.size==side*side)
        for(row in 0 until side) {
            for(x in 0 until side) {
                val p=pixels[row*side+x]
                val r=p ushr 16 and 255
                val g=p ushr 8 and 255
                val b=p and 255
                y[x]=(((66*r+129*g+25*b+128) shr 8)+16).toByte()
                if((x or row) and 1==0) {
                    u[x/2]=(((-38*r-74*g+112*b+128) shr 8)+128).toByte()
                    v[x/2]=(((112*r-94*g-18*b+128) shr 8)+128).toByte()
                }
            }
            luma.write(row,y,scratch)
            if(expected!=null) for(sample in y) expected[sample.toInt() and 255]++
            if(row%2==0) {
                if(expected!=null) for(i in u.indices) {
                    expected[u[i].toInt() and 255]++
                    expected[v[i].toInt() and 255]++
                }
                cb.write(row/2,u,scratch)
                cr.write(row/2,v,scratch)
            }
        }
    }
}
