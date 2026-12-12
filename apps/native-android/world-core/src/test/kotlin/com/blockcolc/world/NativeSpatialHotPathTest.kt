package com.blockcolc.world

import com.blockcolc.world.generation.BlockBox
import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.BlockTransform
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import kotlin.math.min
import kotlin.random.Random

class NativeSpatialHotPathTest {
    @Test fun unboundedTapOutsideTownRejectsTheRootBeforeOpeningAnyInstance() {
        // An unbounded tap starts at +infinity. A missed slab also reports +infinity.
        var boundsRead = 0
        val bounds = object : PickBounds {
            override val size = 4096
            override fun low(index: Int, axis: Int): Double {
                boundsRead++
                return if (axis == 0) index * 2.0 else -1.0
            }
            override fun high(index: Int, axis: Int) = if (axis == 0) index * 2.0 + 1.0 else 1.0
        }
        val sky = NativePickRay(BlockPoint(-5.0, 8.0, 0.0), BlockPoint(1.0, 0.0, 0.0))
        for (ordered in listOf(false, true)) {
            val tree = PickTree(bounds, spatialOrder = ordered) { false }
            boundsRead = 0
            var opened = 0
            val result = tree.visit(sky, Double.POSITIVE_INFINITY) { _, before -> opened++; before }
            assertEquals(Double.POSITIVE_INFINITY, result, 0.0)
            assertEquals("A miss must skip the whole town", 0, opened)
            assertEquals("A rejected subtree never reads individual bounds", 0, boundsRead)
        }
    }

    @Test fun rayBetweenTwoHousesSkipsBothLeafEntriesButKeepsGrazingHits() {
        fun box(z: Double) = PickBox(doubleArrayOf(5.0, -1.0, z), doubleArrayOf(6.0, 1.0, z + 1.0))
        val tree = PickTree(arrayOf(box(-2.0), box(1.0))) { false }
        fun opened(z: Double, limit: Double): List<Int> {
            val ray = NativePickRay(BlockPoint(0.0, 0.0, z), BlockPoint(1.0, 0.0, 0.0))
            val indices = mutableListOf<Int>()
            tree.visit(ray, limit) { id, before -> indices += id; before }
            return indices
        }
        assertEquals(emptyList<Int>(), opened(0.0, Double.POSITIVE_INFINITY))
        assertEquals(listOf(1), opened(1.0, Double.POSITIVE_INFINITY))
        assertEquals(listOf(0), opened(-1.0, 5.0))
        assertEquals(emptyList<Int>(), opened(-1.0, 4.999))
    }

    @Test fun transformedBoundsMatchCornerOracleIncludingReflectionsAndShears() {
        val random=Random(20261116)
        repeat(300){
            val matrix=DoubleArray(16){0.0}
            for(column in 0..2)for(row in 0..2)matrix[column*4+row]=random.nextDouble(-5.0,5.0)
            for(i in 12..14)matrix[i]=random.nextDouble(-10000.0,10000.0)
            matrix[15]=1.0
            val transform=BlockTransform.fromElements(matrix)
            val low=DoubleArray(3){random.nextDouble(-100.0,0.0)}
            val high=DoubleArray(3){random.nextDouble(0.0,100.0)}
            val box=BlockBox(BlockPoint(low[0],low[1],low[2]),BlockPoint(high[0],high[1],high[2]))
            val corners=(0..7).map{mask->transform.point(BlockPoint(if(mask and 4==0)low[0]else high[0],if(mask and 2==0)low[1]else high[1],if(mask and 1==0)low[2]else high[2]))}
            val result=transform.box(box)
            for(axis in 0..2){assertEquals(corners.minOf{it[axis]},result.min[axis],0.0);assertEquals(corners.maxOf{it[axis]},result.max[axis],0.0)}
        }
    }

    @Test fun largePickTreeRetainsTheNearestHitAndCooperativelyCancelsDuringItsScan() {
        var reads=0;var cancelAfter=Int.MAX_VALUE
        val bounds=object:PickBounds {
            override val size=65536
            override fun low(index:Int,axis:Int):Double {reads++;return if(axis==0)index*2.0 else -1.0}
            override fun high(index:Int,axis:Int)=if(axis==0)index*2.0+1 else 1.0
        }
        val tree=PickTree(bounds){reads>=cancelAfter}
        val ray=NativePickRay(BlockPoint(-5.0,0.0,0.0),BlockPoint(1.0,0.0,0.0))
        assertEquals(5.0,tree.visit(ray,Double.POSITIVE_INFINITY){i,before->min(before,bounds.near(i,ray,before))},0.0)
        reads=0;cancelAfter=9000
        assertThrows(CancellationException::class.java){PickTree(bounds){reads>=cancelAfter}}
        assertTrue("Cancellation must not wait for the full large scan",reads<25000)
    }

    @Test fun pickTreeRejectsAnInterruptedThreadEvenForEmptyInput() {
        val bounds=object:PickBounds {override val size=0;override fun low(index:Int,axis:Int)=0.0;override fun high(index:Int,axis:Int)=0.0}
        Thread.currentThread().interrupt()
        try{assertThrows(CancellationException::class.java){PickTree(bounds){false}}}
        finally{Thread.interrupted()}
    }
}
