package com.blockcolc.world.filament

import java.nio.ByteBuffer
import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Test

class NativeVertexUploadsTest {
    @Test fun callbacksReturnOnlyTheirLeaseEvenAfterBackpressureOrARepeatedCompletion() {
        val pool=DriverStaging(32,2)
        val a=checkNotNull(pool.acquire()); val b=checkNotNull(pool.acquire())
        a.data.putInt(0,71); b.data.putInt(0,19)
        assertNotSame(a.data,b.data)
        assertNull(pool.acquire())
        b.run()
        val c=checkNotNull(pool.acquire())
        assertSame(b.data,c.data)
        b.run();assertNull(pool.acquire());assertEquals(71,a.data.getInt(0))
        pool.drained()
        val d=checkNotNull(pool.acquire());val e=checkNotNull(pool.acquire())
        a.run();c.run()
        assertNull(pool.acquire())
        assertSame(a.data,d.data);assertSame(b.data,e.data)
        DriverStaging.onDriver.execute(d)
        assertSame(d.data,checkNotNull(pool.acquire()).data)
    }

    @Test fun retirementReleasesThePoolWhileAnOutstandingDescriptorKeepsItsOwnBytes() {
        val pool=DriverStaging(32,1)
        val old=checkNotNull(pool.acquire())
        old.data.putInt(0,311)
        pool.retire()
        val fresh=checkNotNull(pool.acquire())
        assertNotSame(old.data,fresh.data)
        fresh.data.putInt(0,117)
        old.run()
        assertNull(pool.acquire())
        assertEquals(311,old.data.getInt(0))
        assertEquals(117,fresh.data.getInt(0))
    }

    @Test fun uploadsDrainOnlyUnderOutstandingPressureNotAfterTheirLastChunk() {
        val chunk=NativeVertexUploads.CHUNK_VERTICES
        val count=chunk*4+3
        val input=FloatBuffer.wrap(FloatArray(count*12){(it/12).toFloat()})
        val pool=DriverStaging(chunk*NativeVertexUploads.STRIDE,2)
        var drains=0
        val flying=mutableListOf<Pair<ByteBuffer,Float>>()
        val callbacks=mutableListOf<Runnable>()
        fun verify(){for((buffer,first) in flying)assertEquals(first,buffer.getFloat(0),0f)}
        NativeVertexUploads.upload(input,count,pool,{verify();flying.clear();drains++}){offset,data,done->
            verify()
            assertNotNull(done)
            assertTrue(data.isDirect)
            assertTrue(data.remaining()<=1048576)
            callbacks+=checkNotNull(done)
            flying+=data to (offset/64).toFloat()
        }
        verify()
        assertEquals(5,callbacks.size)
        assertEquals(2,drains)
        callbacks.forEach{it.run()}
        var total=0
        NativeVertexUploads.upload(input,count,pool,{fail("Driver already consumed buffer")}){offset,data,done->
            assertEquals(offset,total);total+=data.remaining();checkNotNull(done).run()
        }
        assertEquals(count*64,total)
        assertEquals(0,input.position())
        NativeVertexUploads.upload(FloatBuffer.wrap(FloatArray(12)),1,pool,{fail()}){_,data,done->
            assertNull(done);assertEquals(64,data.remaining())
        }
    }

    @Test fun failedDrainDoesNotOverwriteLiveVertexMemory() {
        val chunk=NativeVertexUploads.CHUNK_VERTICES
        val source=FloatBuffer.wrap(FloatArray((chunk*2+1)*12))
        val pool=DriverStaging(chunk*64,2)
        val submitted=mutableListOf<Runnable>()
        assertThrows(IllegalStateException::class.java){
            NativeVertexUploads.upload(source,chunk*2+1,pool,{error("drain interrupted")}){_,_,done->
                submitted+=checkNotNull(done)
            }
        }
        assertEquals(2,submitted.size)
        assertNull(pool.acquire())
        submitted.first().run()
        assertNotNull(pool.acquire())
    }

    @Test fun largeInputKeepsGeometryAttributesAndNormalFramesAcrossBoundedUploadChunks(){
        val count=NativeVertexUploads.CHUNK_VERTICES+5
        val normals=listOf(floatArrayOf(0f,1f,0f),floatArrayOf(0f,0f,1f),floatArrayOf(0f,0f,-1f),floatArrayOf(2f,0f,0f),floatArrayOf(0f,0f,0f))
        val source=FloatArray(count*12+3)
        repeat(count){i->
            val at=3+i*12
            source[at]=i*1.5f;source[at+1]=-i.toFloat();source[at+2]=(i%3).toFloat()
            repeat(3){source[at+3+it]=normals[i%normals.size][it]}
            repeat(6){source[at+6+it]=(i+it*.125).toFloat()}
        }
        val input=FloatBuffer.wrap(source).apply{position(3)}
        val offsets=mutableListOf<Int>();var staging:ByteBuffer?=null;var rows=0
        NativeVertexUploads.each(input,count){offset,data->
            offsets+=offset
            assertTrue(data.isDirect)
            assertTrue(data.remaining()<=1024*1024)
            if(staging==null)staging=data else assertSame("The bounded staging allocation is reused",staging,data)
            while(data.hasRemaining()){
                val at=3+rows*12
                repeat(3){assertEquals(source[at+it],data.float,0f)}
                val q=FloatArray(4){data.float}
                assertEquals(1f,q.sumOf{it.toDouble()*it}.toFloat(),1e-5f)
                repeat(6){assertEquals(source[at+6+it],data.float,0f)}
                val expected=when(rows%5){0,4->floatArrayOf(0f,1f,0f);1->floatArrayOf(0f,0f,1f);2->floatArrayOf(0f,0f,-1f);else->floatArrayOf(1f,0f,0f)}
                val custom=FloatArray(3){data.float}
                val rotatedZ=floatArrayOf(2*(q[0]*q[2]+q[1]*q[3]),2*(q[1]*q[2]-q[0]*q[3]),1-2*(q[0]*q[0]+q[1]*q[1]))
                repeat(3){assertEquals(expected[it],custom[it],1e-5f);assertEquals(expected[it],rotatedZ[it],1e-5f)}
                rows++
            }
        }
        assertEquals(listOf(0,NativeVertexUploads.CHUNK_VERTICES*64),offsets)
        assertEquals(count,rows);assertEquals(3,input.position())
    }
    @Test fun invalidGeometryCannotStartAnUploadOrAdvanceTheSource(){
        val input=FloatBuffer.wrap(FloatArray(12))
        for(count in listOf(0,2,4_000_001)){
            assertThrows(IllegalArgumentException::class.java){NativeVertexUploads.each(input,count){_,_->fail("Invalid upload")}}
            assertEquals(0,input.position())
        }
    }
    @Test fun aFailedConsumerStopsBeforeTheNextChunk(){
        val input=FloatBuffer.wrap(FloatArray((NativeVertexUploads.CHUNK_VERTICES+1)*12))
        var calls=0;val failure=IllegalStateException("upload rejected")
        assertSame(failure,assertThrows(IllegalStateException::class.java){NativeVertexUploads.each(input,NativeVertexUploads.CHUNK_VERTICES+1){_,_->calls++;throw failure}})
        assertEquals(1,calls);assertEquals(0,input.position())
    }
}
