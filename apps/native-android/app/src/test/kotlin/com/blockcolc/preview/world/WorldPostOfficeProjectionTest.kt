package com.blockcolc.preview.world

import com.blockcolc.preview.CloudView
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.world.WorldInterfaceRole
import com.blockcolc.world.WorldInterfaceSite
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorldPostOfficeProjectionTest {
    @Test fun stationShowsBothNamesAndVisitsKeepPrivateHistoryOutOfPendingInvites() {
        val accepted = JSONObject().put("id", "river").put("name", "小河")
            .put("status", "accepted").put("historyRevision", "2026-11-10:7")
        val pending = JSONObject().put("id", "hill").put("name", "青山")
            .put("status", "pending").put("incoming", true)
        val view = CloudView(ready = true, account = JSONObject().put("friendsEnabled", true),
            friends = listOf(accepted, pending))
        val station = WorldWorkspaceProjection.scene("friends", WorkspaceUiState(ready = true),
            WorldWorkspaceDraft(), 1_800_000_000_000L,
            listOf(WorldFriendRow("river", "小河", "专注中"), WorldFriendRow("hill", "青山", "待接受")),
            friendsEnabled = true)
        assertEquals(WorldInterfaceSite.FRIENDS, station.site)
        assertEquals("2", station.objects.single { it.id == "display" }.value)
        val entries = station.objects.filter { it.role == WorldInterfaceRole.ENTRY }
        assertEquals(listOf("小河", "青山"), entries.map { it.text })
        assertEquals(listOf("专注中", "待接受"), entries.map { it.value.trim() })
        assertEquals(listOf("friend/river", "friend/hill"), entries.map { it.action })
        assertEquals(WorldPageDepth.INDEX, WorldPageDepth.from(station, "", editing = false, cloudDetail = false))

        val office = WorldPostOffice()
        office.enter("river")
        val visit = office.scene(station, view, false)
        assertEquals("小河", visit.title)
        assertSame(accepted, office.detail(view))
        assertTrue(visit.objects.none { it.role == WorldInterfaceRole.CELL })
        assertTrue(visit.objects.any { it.text == "返回驿站" && it.action == "cloud/back" })

        office.enter("hill")
        val invite = office.scene(station, view, false)
        assertEquals("青山", invite.title)
        assertNull(office.detail(view))
        assertTrue(invite.objects.none { it.role == WorldInterfaceRole.CELL })
        assertTrue(invite.objects.any { it.text == "接受邀请" && it.action == "cloud/accept" })
        assertTrue(invite.objects.any { it.text == "返回驿站" && it.action == "cloud/back" })
    }
}
