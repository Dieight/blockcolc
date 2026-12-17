package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldInkHandoffTest {
    @Test fun reversingTheSameClockKeepsItsDigitsButNeverBorrowsAnotherTimersInk() {
        val quick = WorldInterfaceScene(WorldInterfaceSite.CLOCK, "", emptyList(),
            WorldInterfaceShot.QUICK, WorldInterfaceTimeScale(45, 1, 180, 1), "house")
        val armed = quick.copy(shot = WorldInterfaceShot.ARMED, timeScale = quick.timeScale!!.copy(minutes = 62))
        val restored = armed.copy(shot = WorldInterfaceShot.QUICK)
        assertTrue(WorldInkHandoff.sharesDuration(quick, armed))
        assertTrue(WorldInkHandoff.sharesDuration(armed, restored))
        assertTrue(WorldInkHandoff.sharesDuration(quick, restored))
        assertFalse(WorldInkHandoff.sharesDuration(null, restored))
        assertFalse(WorldInkHandoff.sharesDuration(armed, restored.copy(buildingId = "tower")))
        assertFalse(WorldInkHandoff.sharesDuration(armed.copy(timeScale = null), restored))
        assertFalse(WorldInkHandoff.sharesDuration(armed, quick.copy(shot = WorldInterfaceShot.FOCUS, timeScale = null)))
        assertFalse(WorldInkHandoff.sharesDuration(armed, restored.copy(site = WorldInterfaceSite.TASKS)))
    }

    @Test fun confirmingTimeNeverMakesTheReadoutTransparentWhileTheOldControlsExpire(){
        val departure=WorldInkHandoff(10,WorldInkVisibility(1f,1f),true,false)
        assertEquals(WorldInkVisibility(1f,1f),departure.outgoing(10))
        assertEquals(WorldInkVisibility(.5f,1f),departure.outgoing(110_000_010))
        assertEquals(WorldInkVisibility(0f,1f),departure.outgoing(900_000_010))
        for((travel,age) in listOf(.28 to 0L,.5 to 90_000_000L,.82 to 200_000_000L,1.0 to 400_000_000L)){
            assertEquals(1f,WorldInkHandoff.arrival(travel,age,true,false).readout,0f)
        }
        assertTrue(WorldInkHandoff.arrival(.56,160_000_000L,true,false).structure in .1f.. .95f)
    }
    @Test fun distantLabelsWaitForTheNewCameraAndAColdUploadGetsItsOwnGradualAppearance(){
        val fade=WorldInkHandoff(0,WorldInkVisibility(.80f,.60f),false,false)
        assertEquals(WorldInkVisibility(.4f,.3f),fade.outgoing(110_000_000))
        assertTrue(fade.finished(220_000_000));assertEquals(WorldInkVisibility(0f,0f),fade.outgoing(300_000_000))
        assertEquals(0f,WorldInkHandoff.arrival(.5,500_000_000L,false,false).structure,0f)
        assertEquals(.5f,WorldInkHandoff.arrival(1.0,75_000_000L,false,false).structure,.001f)
        assertEquals(WorldInkVisibility(1f,1f),WorldInkHandoff.arrival(1.0,150_000_000L,false,false))
        assertEquals(WorldInkVisibility(1f,1f),WorldInkHandoff.arrival(.0,0L,false,true))
    }
}
