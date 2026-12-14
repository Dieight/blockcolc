package com.blockcolc.preview

import com.blockcolc.preview.world.AlbumPlane
import com.blockcolc.preview.world.AlbumYuv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer

class AlbumYuvTest {
    private val pixels=IntArray(16) { i ->
        when(i/8*2+i%4/2) {
            0 -> 0xff0000
            1 -> 0x00ff00
            2 -> 0x0000ff
            else -> 0xffffff
        }
    }
    private fun direct(size:Int)=ByteBuffer.allocateDirect(size).apply {
        for(i in 0 until size) put(i,7)
    }
    private fun ByteBuffer.plane(offset:Int,row:Int,step:Int):AlbumPlane {
        position(offset)
        return AlbumPlane(this,row,step)
    }
    private fun ByteBuffer.bytes()=List(limit()) { get(it).toInt() and 255 }

    @Test fun paddedPlanarRowsPreserveOffsetsPaddingAndTheLastSample() {
        val y=direct(23)
        val u=direct(6)
        val v=direct(8)
        AlbumYuv(4).write(pixels,y.plane(1,6,1),u.plane(1,3,1),v.plane(2,4,1))
        assertEquals(listOf(7,82,82,144,144,7,7,82,82,144,144,7,7,41,41,235,235,7,7,41,41,235,235),y.bytes())
        assertEquals(listOf(7,90,54,7,240,128),u.bytes())
        assertEquals(listOf(7,7,240,34,7,7,110,128),v.bytes())
        assertEquals(1,y.position())
        assertEquals(2,v.position())
    }

    @Test fun interleavedChromaPreservesItsSiblingInEitherOrder() {
        val rows=AlbumYuv(4)
        for(uv in listOf(true,false)) {
            val chroma=direct(11)
            val first=chroma.duplicate().apply { limit(10) }.plane(1,6,2)
            val second=chroma.duplicate().plane(2,6,2)
            rows.write(pixels,direct(16).plane(0,4,1),if(uv) first else second,if(uv) second else first)
            assertEquals(if(uv) listOf(7,90,240,54,34,7,7,240,110,128,128)
                else listOf(7,240,90,34,54,7,7,110,240,128,128),chroma.bytes())
        }
    }

    @Test fun measuredSizeIncludesUnknownOffsetsButExcludesTrailingAllocation() {
        val rows=AlbumYuv(4)
        val slot=direct(154)
        for(color in listOf(0,0xffffff,0xff0000,0x00ff00,0x0000ff)) {
            for(order in 0..2) {
                val capacity=rows.prepare(slot)
                val proof=IntArray(256)
                val y=slot.duplicate().plane(7,6,1)
                val u=slot.duplicate().plane(if(order==0) 44 else 73-order,8,if(order==0) 1 else 2)
                val v=slot.duplicate().plane(if(order==0) 71 else 70+order,8,if(order==0) 1 else 2)
                rows.write(IntArray(16){color},y,u,v,proof)
                assertEquals(24,proof.sum())
                assertEquals(0,proof[0])
                assertEquals(if(order==0) 81 else 83,rows.submittedBytes(slot.duplicate(),capacity,proof))
                assertEquals(24,slot.bytes().count{it!=0})
                assertEquals(0,slot.get(153).toInt())
            }
        }
    }

    @Test fun mismatchedSlotIsRejectedEvenIfItsTrailingByteLooksLikeAColour() {
        val rows=AlbumYuv(4)
        val slot=direct(96)
        val capacity=rows.prepare(slot)
        val proof=IntArray(256)
        rows.write(pixels,slot.duplicate().plane(0,4,1),slot.duplicate().plane(20,2,1),
            slot.duplicate().plane(32,2,1),proof)
        slot.put(1,0)
        assertThrows(IllegalStateException::class.java) { rows.submittedBytes(slot.duplicate(),capacity,proof) }
        assertThrows(IllegalStateException::class.java) { rows.submittedBytes(direct(96),capacity) }
        assertThrows(IllegalArgumentException::class.java) { rows.prepare(direct(23)) }
    }

    @Test fun tightInputUsesOnlyItsSamples() {
        val rows=AlbumYuv(4)
        val slot=direct(24)
        val proof=IntArray(256)
        val capacity=rows.prepare(slot)
        rows.write(pixels,slot.duplicate().plane(0,4,1),slot.duplicate().plane(16,2,1),
            slot.duplicate().plane(20,2,1),proof)
        assertEquals(24,rows.submittedBytes(slot.duplicate(),capacity,proof))
    }

    @Test fun truncatedLastRowFailsBeforeQueueing() {
        assertThrows(IllegalArgumentException::class.java) {
            AlbumYuv(4).write(pixels,direct(16).plane(0,4,1),direct(4).plane(0,2,1),direct(3).plane(0,2,1))
        }
    }
}
