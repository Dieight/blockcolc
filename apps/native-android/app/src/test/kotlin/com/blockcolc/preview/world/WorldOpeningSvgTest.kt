package com.blockcolc.preview.world

import com.blockcolc.world.WorldOpeningOutline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorldOpeningSvgTest {
    private val art = WorldOpeningArt(
        WorldOpeningOutline(144, 312, "M19 42v36M19 42h40", "M0 81h144"),
        clock = WorldOpeningPosition(310, 760),
        summary = WorldOpeningPosition(704, 185)
    )

    @Test fun aWrittenSnapshotRoundTripsBothContoursAndThePhysicalAnchors() {
        assertEquals(art, WorldOpeningSvg.decode(WorldOpeningSvg.encode(art)))
    }

    @Test fun incompleteAndModifiedSvgAreDiscarded() {
        val source = WorldOpeningSvg.encode(art)
        assertNull(WorldOpeningSvg.decode(source.substringBefore("</svg>")))
        assertNull(WorldOpeningSvg.decode(source.replace("M19 42v36", "M19 42C0 0 1 1 1 1")))
        assertNull(WorldOpeningSvg.decode(source.replace("data-format=\"1\"", "data-format=\"999\"")))
        assertNull(WorldOpeningSvg.decode(source.replace("<metadata>", "<image href=\"http://invalid/\">")))
    }
}
