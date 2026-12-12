package com.blockcolc.preview.world

import com.blockcolc.world.WorldOpeningOutline
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldOpeningSvgTest {
    private val stamp = WorldOpeningStamp("p2-example.db", 4, "a".repeat(64))
    private val building = WorldOpeningView.buildingKey("archive-house")
    private val art = WorldOpeningArt(
        WorldOpeningOutline(144, 312, "M19 42v36M19 42h40", "M0 81h144"),
        clock = WorldOpeningPosition(310, 760),
        summary = WorldOpeningPosition(704, 185),
        databaseKey = stamp.diskKey, generation = stamp.generation, domainSha = stamp.domainSha,
        view = WorldOpeningView("cinematic", WorldInterfaceShot.QUICK, -1.25, building, building, WorldOpeningLook.SETTLEMENT)
    )

    @Test fun aWrittenSnapshotRoundTripsBothContoursAndThePhysicalAnchors() {
        assertEquals(art, WorldOpeningSvg.decode(WorldOpeningSvg.encode(art)))
        val single = art.copy(view=art.view.copy(look=WorldOpeningLook.MAQUETTE))
        assertEquals(single, WorldOpeningSvg.decode(WorldOpeningSvg.encode(single)))
        val old = WorldOpeningSvg.encode(art).replace("data-format=\"3\"", "data-format=\"2\"")
            .replace(";SETTLEMENT</metadata>", "</metadata>")
        assertEquals(art, WorldOpeningSvg.decode(old))
    }

    @Test fun incompleteAndModifiedSvgAreDiscarded() {
        val source = WorldOpeningSvg.encode(art)
        assertNull(WorldOpeningSvg.decode(source.substringBefore("</svg>")))
        assertNull(WorldOpeningSvg.decode(source.replace("M19 42v36", "M19 42C0 0 1 1 1 1")))
        assertNull(WorldOpeningSvg.decode(source.replace("data-format=\"3\"", "data-format=\"1\"")))
        assertNull(WorldOpeningSvg.decode(source.replace(";SETTLEMENT</metadata>", ";UNKNOWN</metadata>")))
        assertNull(WorldOpeningSvg.decode(source.replace("<metadata>", "<image href=\"http://invalid/\">")))
    }

    @Test fun authoredShotCanOnlyBeRestoredForTheSameWorkspaceAndViewport() {
        val quick = WorldInterfaceScene(WorldInterfaceSite.CLOCK, "Quick", emptyList(), WorldInterfaceShot.QUICK, buildingId="archive-house")
        assertTrue(art.belongsTo(stamp))
        assertFalse(art.belongsTo(stamp.copy(database="p2-restored.db")))
        assertFalse(art.belongsTo(stamp.copy(generation=5)))
        assertFalse(art.belongsTo(stamp.copy(domainSha="b".repeat(64))))
        assertTrue(art.fits(1080f,2340f))
        assertFalse(art.fits(2340f,1080f))
        val settlement = WorldOpeningLook.SETTLEMENT
        assertTrue(art.view.matches(quick, "cinematic", settlement))
        assertFalse(art.view.matches(quick, "paper", settlement))
        assertFalse(art.view.matches(quick, "cinematic", WorldOpeningLook.SKY))
        assertFalse(art.view.matches(quick.copy(buildingId="workshop"), "cinematic", settlement))
        assertFalse(art.view.matches(quick.copy(shot=WorldInterfaceShot.FOCUS), "cinematic", settlement))
    }
}
