package com.blockcolc.preview

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.*
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.presentation.WorkspaceCommands
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.storage.NativeStateStore
import com.blockcolc.storage.android.AndroidStateDatabase
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.UUID

/** Exercises the real SQLite -> foreground -> next habit command on a memory-constrained device.
 * Build a synthetic v15 save without parsing a second full copy of it in the test. */
class LargeHabitUpgradeTest {
    private val now = DomainTime.millis("2026-11-01T08:00:00.000Z")

    private fun completedHabit(): JSONObject {
        var state = DomainEngine.initial("UTC")
        fun step(at: Long, type: String, vararg fields: Pair<String, Any?>) {
            val result = DomainEngine.execute(state, DomainEngine.command(type, *fields), at)
            check(result.ok) { "$type: ${result.error}" }
            state = result.state
        }
        step(now, "CreateHabitProject", "projectId" to "habit", "title" to "读书",
            "blueprintId" to "library-0", "targetRounds" to 10)
        repeat(10) { i ->
            val at = now + i * 61_000L
            step(at, "StartFocus", "sessionId" to "focus-$i", "projectId" to "habit",
                "subtaskId" to JSONObject.NULL, "plannedDurationMs" to 60_000L)
            step(at + 60_000, "CompleteFocus")
        }
        return state.json()
    }

    private fun blueprint(id: String, height: Int): String = buildString {
        append("""{"bounds":{"maxX":63,"maxY":${height-1},"maxZ":7,"minX":0,"minY":0,"minZ":0},"id":"$id","schemaVersion":1,"title":"窗台","voxels":[""")
        for (y in 0 until height) for (z in 0..7) for (x in 0..63) {
            if (x + y + z != 0) append(',')
            append("""{"buildOrder":0,"materialId":"stone","stage":"foundation","x":$x,"y":$y,"z":$z}""")
        }
        append("]}")
    }

    private fun seed(database: AndroidStateDatabase) {
        val metadata = completedHabit()
        val owners = mutableMapOf<Pair<String,String>,String>()
        val bodies = (0 until 26).associate { i ->
            val id = "library-$i"
            metadata.getJSONArray("buildingBlueprintResources").put(JSONObject()
                .put("id", id).put("blueprint", JSONObject.NULL).put("displayName", id)
                .put("importedAt", DomainTime.format(now)))
            owners["buildingBlueprintResources" to id] = id
            id to blueprint(id, 18)
        }
        owners["projects" to "habit"] = "library-0"
        owners["habitBuildings" to "habit-building:habit:1"] = "library-0"
        val old = JSONObject(StrictJson.render(metadata)).put("schemaVersion", 15)
        listOf("countdown", "countdownTrophies", "discoveryFlags").forEach { old.remove(it) }
        for ((owner, id) in owners) {
            val rows = old.getJSONArray(owner.first)
            val row = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.getString("id") == owner.second }
            val slot = if (owner.first == "buildingBlueprintResources") "blueprint" else "importedBlueprint"
            row.put(slot, "@$id")
        }
        val skeleton = StrictJson.render(old)
        val hash = MessageDigest.getInstance("SHA-256")
        var cursor = 0
        for (match in Regex("\"@(library-[0-9]+)\"").findAll(skeleton)) {
            hash.update(skeleton.substring(cursor, match.range.first).toByteArray())
            hash.update(bodies.getValue(match.groupValues[1]).toByteArray())
            cursor = match.range.last + 1
        }
        hash.update(skeleton.substring(cursor).toByteArray())
        val sha = hash.digest().joinToString("") { "%02x".format(it) }
        val domain = DomainDocument.fromBlueprintParts(metadata, owners, bodies, 16 * 1024 * 1024)
        assertTrue(domain.canonicalLength > 16 * 1024 * 1024)
        NativeStateStore(database).initialize(domain)
        database.transaction {
            it.execute("DELETE FROM domain_values WHERE name='countdown'")
            it.execute("UPDATE domain_values SET canonical='15' WHERE name='schemaVersion'")
            it.execute("UPDATE state_meta SET domain_sha=?", listOf(sha))
        }
    }

    @Test fun upgradeForegroundSelectAndReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "large-upgrade-${UUID.randomUUID()}.db"
        try {
            AndroidStateDatabase(context, name).use { seed(it) }
            val savedSha = AndroidStateDatabase(context, name).use { db ->
                val c = FocusCoordinator(NativeStateStore(db), name)
                val before = c.observeLifecycle(true, "app-switch", now + 700_000) { "awake" }.state
                assertSame(before.domain, c.load().domain)
                // Exercise a new ~3 MiB building in addition to the old archive.
                val selected = blueprint("new", 78)
                val result = WorkspaceCommands.commit(c, "select-next", WorkspaceMutation.NextHabitBuilding("habit", "new", 20), now + 702_000) {
                    JSONObject(selected)
                }.state
                val after = result.domain
                assertTrue(after.matchesBlueprint("habitBuildings", "habit-building:habit:1", before.domain))
                assertTrue(after.matchesBlueprintCanonical("projects", "habit", selected))
                assertEquals(10, after.focusControlJson().getJSONArray("focusHistory").length())
                Log.i("LargeHabitUpgrade", "archive=${before.domain.canonicalLength} heap=${Runtime.getRuntime().maxMemory()} selected=${selected.length} saved=${after.canonicalLength}")
                after.sha256
            }
            AndroidStateDatabase(context, name).use { db ->
                assertEquals(savedSha, NativeStateStore(db).load()!!.domain.sha256)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
