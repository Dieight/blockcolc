package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class AnimalDailyLifeTest {
    private val bounds = AnimalBounds(-48.0,48.0,-48.0,48.0)
    private val home = AnimalPoint(0.0,0.0,0.0)
    private val meadow = AnimalSurface(-48.0,48.0,-48.0,48.0,0.0,false,true)

    @Test fun roofIsRealAndRemovedDuringTheSameSession() {
        val roof = AnimalSolid("roof","building:1",8.0,10.0,0.0,6.0,-1.0,1.0)
        val bird = NativeAnimalAgent(1,"finch","bird",home.copy(y=.08),0.0,"perch",0.0,1.0)
        val initial = AnimalInitialState(bounds,home,emptyList(),13L,0L,0.0,listOf(bird))
        for (paper in listOf(false,true)) {
            val runtime=NativeAnimalRuntime(AnimalHabitatInput(listOf(meadow),listOf(roof)), initial, .45,paper)
            val a=runtime.community.agents.single()
            runtime.habitat.dailyLife.environment(NativeSurfaceState(nightFactor=1f))
            repeat(145) { runtime.community.update(.1,true) }
            assertEquals("perch",a.activity)
            assertEquals(6.08,a.position.y,1e-4)
            runtime.replaceOwner("building:1",emptyList())
            assertEquals(.08,a.position.y,1e-4)
            assertNull(runtime.habitat.dailyLife.perch(a,listOf(a),.03))
            runtime.close()
        }
    }

    @Test fun herdMovesToGrassNearOtherSheepAndSleepsAfterDark() {
        val seeds = listOf(AnimalPoint(-7.0,0.0,0.0), AnimalPoint(9.0,0.0,0.0))
        val habitat = NativeAnimalHabitat(AnimalHabitatInput(listOf(meadow),emptyList()),bounds,home,seeds)
        val sheep = NativeAnimalAgent(1,"sheep","land",home,0.0,"graze",1.0,.4)
        val flock = listOf(sheep,NativeAnimalAgent(2,"sheep","land",home.copy(x=11.0),0.0,"graze",8.0,.3))
        val life = habitat.dailyLife
        assertEquals(seeds.last(),life.grazingSpot(sheep,flock,.5))
        val community = NativeAnimalCommunity(habitat,23,flock,life=life)
        repeat(5) { community.update(.1,true) }
        assertTrue(sheep.nibble>0.0)
        life.environment(NativeSurfaceState(nightFactor=.93f,season=SeasonalPalette(0f,0f,0f,1f,true)))
        repeat(7) { community.update(.1,true) }
        assertEquals("rest",sheep.activity)
        assertTrue(life.frozen)
        life.environment(NativeSurfaceState(season=SeasonalPalette(0f,0f,0f,1f,false)))
        assertFalse(life.frozen)
        assertFalse(life.roost)
        community.close()
    }
}
