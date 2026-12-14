package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure
import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.RoadNode
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.domain.StrictJson
import com.blockcolc.domain.TerrainStamp
import com.blockcolc.storage.CloudWorkspace
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudSettlementWireTest {
    private val key = "\$/worldSettings"
    private val standard = SettlementPlan(sites = mapOf(3L to PlotSite(5, 8, 1)))
    private val extended = standard.copy(
        sites = mapOf(3L to PlotSite(5, 8, 1, 3)),
        layoutPreset = "waterfront", roadStyle = "boardwalk",
        roadNodes = listOf(RoadNode(9, 12)),
        terrainEdits = listOf(TerrainStamp("raise", 16, 24, 6, delta = 2)),
    )

    private fun wire(plan: SettlementPlan?, seed: Long = 56L) =
        StrictJson.render(JSONObject().put("seed", seed).apply {
            if (plan != null) put("villagePlan", plan.wire())
        })

    private fun entries(plan: SettlementPlan?, seed: Long = 56L) =
        mapOf(key to wire(plan, seed), "@plan" to """{"plan":null,"automaticEnabled":false}""")

    @Test fun oldServerReceivesOnlyLegacyLayoutAndOtherFactsAreUntouched() {
        val local = CloudWorkspace(entries(extended), mapOf("resource" to "blueprint bytes"))
        val outgoing = CloudSettlementWire.forCloud(local)
        assertEquals(entries(standard), outgoing.entries)
        assertSame(local.assets, outgoing.assets)
        assertEquals(entries(extended), local.entries)
        assertSame(outgoing, CloudSettlementWire.forCloud(outgoing))
    }

    @Test fun confirmedCloudRowsKeepTheirDigestsWhileLocalApplyRetainsEverySandboxEdit() {
        val incoming = entries(standard) + ("focusHistory/remote" to "new focus row")
        val applied = CloudSettlementWire.forLocalApply(incoming, entries(extended))
        assertEquals(wire(extended), applied.getValue(key))
        assertEquals("new focus row", applied["focusHistory/remote"])
        assertEquals(wire(standard), incoming.getValue(key))
    }

    @Test fun olderCloudWithNoCustomLayoutRetainsLocalTerrainAgainstEquivalentDefaults() {
        val stamps = SettlementPlan(terrainEdits = extended.terrainEdits)
        assertEquals(wire(stamps), CloudSettlementWire.forLocalApply(entries(null), entries(stamps))[key])
    }

    @Test fun incomingLayoutOrWorldChangesFailBeforeTheLocalTransaction() {
        val moved = standard.copy(sites = mapOf(3L to PlotSite(14, 8, 1)))
        for (remote in listOf(entries(moved), entries(standard, seed = 99L), entries(null))) {
            val local = entries(extended)
            val error = assertThrows(CloudFailure::class.java) {
                CloudSettlementWire.forLocalApply(remote, local)
            }
            assertEquals("LOCAL_SANDBOX_CONFLICT", error.code)
            assertEquals(wire(extended), local[key])
        }
    }

    @Test fun explicitCloudChoiceAllowsAChangedLegacyLayoutWithoutRewritingTheSavedLocalSource() {
        val local = entries(extended)
        val advancedElsewhere = entries(standard, seed = 90L)
        assertSame(advancedElsewhere, CloudSettlementWire.forLocalApply(advancedElsewhere, local, acceptCloudLayout = true))
        assertEquals(wire(extended), local.getValue(key))
    }

    @Test fun thisBetaDoesNotRewriteNewerCloudDataAsAnOldLayout() {
        val newer = entries(extended)
        val error = assertThrows(CloudFailure::class.java) {
            CloudSettlementWire.forLocalApply(newer, entries(standard))
        }
        assertEquals("CLOUD_SANDBOX_NEWER", error.code)
        assertEquals(wire(extended), newer[key])
    }
}
