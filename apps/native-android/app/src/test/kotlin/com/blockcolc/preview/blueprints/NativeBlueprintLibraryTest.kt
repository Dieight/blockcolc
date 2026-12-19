package com.blockcolc.preview.blueprints

import com.blockcolc.domain.*
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeBlueprintLibraryTest {
    @Test fun completeLibraryHidesUnacquiredRewardsAndChangesOnlyFromCommittedFacts(){
        val catalog=BuiltinBlueprintCatalog.load();var state=DomainEngine.initial("UTC")
        val before=NativeBlueprintLibrary.from(state,catalog)
        assertEquals(20,before.items.count{it.category=="holiday"&&it.locked&&it.displayName=="???"&&it.canonical==null})
        assertTrue(before.items.single{it.category=="birthday"}.locked)
        assertEquals(catalog.entries.count{it.category=="daily"},before.items.count{it.category=="daily"})
        assertEquals(catalog.entries.count{it.category in setOf("native","supplemental")},before.items.count{it.selectable})
        val now=DomainTime.millis("2026-10-01T12:00:00.000Z")
        fun commit(type:String,vararg values:Pair<String,Any?>){val result=DomainEngine.execute(state,DomainEngine.command(type,*values),now);assertTrue("$type: ${result.error}",result.ok);state=result.state}
        commit("ConfigureBirthday","enabled" to true,"month" to 10,"day" to 1)
        commit("ObserveBirthday")
        commit("CreateProject","projectId" to "p","title" to "P","blueprintId" to "builtin-small-workshop","subtasks" to JSONArray().put(JSONObject().put("id","t").put("title","T")))
        commit("StartFocus","sessionId" to "focus","subtaskId" to "t","plannedDurationMs" to 1)
        val completed=DomainEngine.execute(state,DomainEngine.command("CompleteFocus"),now+1);assertTrue(completed.ok);state=completed.state
        val after=NativeBlueprintLibrary.from(state,catalog)
        assertFalse(after.items.single{it.category=="birthday"}.locked)
        assertTrue(after.items.filter{it.category=="holiday"&&!it.locked}.isNotEmpty())
        for(item in after.items.filter{it.category=="holiday"&&!it.locked})assertEquals(catalog.find(item.id)!!.displayName,item.displayName)
        assertTrue(before.items.filter{it.category=="holiday"}.all{it.locked})
    }
    @Test fun waitingSculptureCanBeSelectedBuiltAndRestoredAsAnOrdinaryProject(){
        val catalog=BuiltinBlueprintCatalog.load()
        val initial=DomainEngine.initial("UTC")
        val library=NativeBlueprintLibrary.from(initial,catalog)
        val sculpture=library.selectableSections().flatMap{it.items}.single{it.id==BuiltinBlueprintCatalog.QUESTION_MARK_ID}
        assertEquals("问号雕塑",sculpture.displayName)
        assertTrue(sculpture.selectable)
        assertEquals("native",sculpture.category)
        val command=DomainEngine.command("CreateProject","projectId" to "mark","title" to "建造问号",
            "blueprintId" to sculpture.id,"subtasks" to JSONArray().put(JSONObject().put("id","t").put("title","T")))
        val created=DomainEngine.execute(initial,command,0)
        assertTrue(created.error,created.ok)
        val restored=DomainDocument.parse(created.state.canonical)
        val savedId=restored.projectionJson().getJSONArray("projects").getJSONObject(0).getString("blueprintId")
        assertEquals(sculpture.id,savedId)
        assertEquals(sculpture,NativeBlueprintLibrary.from(restored,catalog).resolveForBuilding("mark",savedId))
        val voxels=catalog.resolve(savedId).json().getJSONArray("voxels")
        assertEquals(13,voxels.length())
        for(i in 0 until voxels.length())assertEquals("minecraft:cyan_terracotta",voxels.getJSONObject(i).getString("sourceBlockId"))
        assertEquals("builtin-unknown-placeholder",catalog.resolve("missing-old-blueprint").entry.id)
    }
    @Test fun importedNamesRemainUserTextAndSupplementalSnapshotsRemainIndependent(){
        val catalog=BuiltinBlueprintCatalog.load();val entry=catalog.entries.first{it.category=="supplemental"}
        val source=NativeBlueprintLibrary.importedSnapshot(catalog.content(entry.id).json())
        var state=DomainEngine.initial()
        val bp=JSONObject(source.toString()).put("id","user-test").put("title","不翻译 User 名称")
        val imported=DomainEngine.execute(state,DomainEngine.command("ImportBuildingBlueprint","blueprint" to bp),0);assertTrue(imported.ok);state=imported.state
        val renamed=DomainEngine.execute(state,DomainEngine.command("RenameBuildingBlueprint","blueprintId" to "user-test","displayName" to "手写中文 Custom"),0);assertTrue(renamed.ok)
        val item=NativeBlueprintLibrary.from(renamed.state,catalog).items.single{it.id=="user-test"}
        assertFalse(item.localized);assertEquals("手写中文 Custom",item.displayName);assertTrue(item.selectable)
        val restored=DomainDocument.parse(renamed.state.canonical)
        assertEquals(item,NativeBlueprintLibrary.from(restored,catalog).items.single{it.id==item.id})
        assertFalse(item.content!!.materialized)
        assertFalse(catalog.content(entry.id).json().getJSONArray("voxels").getJSONObject(0).has("stage"))
        assertTrue(JSONObject(item.previewCanonical()!!).getJSONArray("voxels").getJSONObject(0).has("stage"))
        assertTrue(item.content.materialized)
    }
    @Test fun ownedCountsExcludeAwaitingHabitDuplicatesAndDeletedProjectsAndTrackLastUsedBlueprint(){
        val catalog=BuiltinBlueprintCatalog.load()
        var state=DomainEngine.initial("UTC")
        var at=DomainTime.millis("2026-10-01T08:00:00.000Z")
        fun run(cmd:JSONObject){val r=DomainEngine.execute(state,cmd,at);assertTrue(r.error,r.ok);state=r.state;at+=1000}
        val cottage="builtin-small-workshop"
        val tower="builtin-stone-tower"
        run(DomainEngine.command("CreateProject","projectId" to "p1","title" to "P1","blueprintId" to cottage,"subtasks" to JSONArray().put(JSONObject().put("id","t1").put("title","T1"))))
        run(DomainEngine.command("CreateHabitProject","projectId" to "h1","title" to "H1","blueprintId" to cottage,"targetRounds" to 10))
        repeat(10){i->
            run(DomainEngine.command("StartFocus","sessionId" to "s$i","projectId" to "h1","subtaskId" to null,"plannedDurationMs" to 1000L))
            at+=1000
            run(DomainEngine.command("CompleteFocus"))
        }
        // p1 (in-progress finite cottage) + h1 cycle 1 monument (cottage) = 2 cottages; h1 is now awaitingNextBuilding so must NOT be counted a 3rd time!
        val afterComplete=NativeBlueprintLibrary.from(state,catalog)
        assertEquals(2,afterComplete.ownedCount(cottage))
        assertEquals(1,afterComplete.inProgressCount(cottage))
        assertEquals(0,afterComplete.ownedCount(tower))
        assertEquals(cottage,afterComplete.lastUsedBlueprintId)
        // Select tower for h1 cycle 2, then create & delete a tower project -> tower count stays 1!
        run(DomainEngine.command("SelectNextHabitBuilding","projectId" to "h1","blueprintId" to tower,"targetRounds" to 10))
        run(DomainEngine.command("CreateProject","projectId" to "p2","title" to "P2","blueprintId" to tower,"subtasks" to JSONArray().put(JSONObject().put("id","t2").put("title","T2"))))
        run(DomainEngine.command("DeleteActiveProject","projectId" to "p2"))
        val afterSelect=NativeBlueprintLibrary.from(state,catalog)
        assertEquals(2,afterSelect.ownedCount(cottage))
        assertEquals(1,afterSelect.ownedCount(tower))
        assertEquals(1,afterSelect.inProgressCount(tower))
    }
}
