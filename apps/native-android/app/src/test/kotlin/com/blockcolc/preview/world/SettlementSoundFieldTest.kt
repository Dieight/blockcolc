package com.blockcolc.preview.world

import org.junit.Assert.*
import org.junit.Test

class SettlementSoundFieldTest {
    @Test fun orbitSwapsSideAndAttenuatesButCannotBoostRecordingOrSpatializeUserContent() {
        val field=SettlementSoundField(listOf(SoundPoint(12.0,0.0)),listOf(SoundPoint(-12.0,0.0)))
        fun hear(source:String="forest-birds",angle:Double=0.0,d:Double=20.0,inside:Boolean=false) =
            field.mix(source,0.0,0.0,d,angle,inside)
        val right=hear()
        assertTrue(right.right>right.left)
        assertTrue(right.right<=1f)
        val left=hear(angle=Math.PI)
        assertEquals(right.right,left.left,.0001f)
        assertEquals(right.left,left.right,.0001f)
        assertEquals(left,hear("shore-waves"))
        assertTrue(hear(d=210.0).right < right.right)
        assertTrue(hear(inside=true).rain<1f)
        assertTrue(hear(inside=true).right < right.right)
        assertEquals(ChannelBalance(),hear("0".repeat(64)))
        assertEquals(ChannelBalance(),SettlementSoundField.EMPTY.mix("forest-birds",0.0,0.0,120.0,.6,false))
    }
}
