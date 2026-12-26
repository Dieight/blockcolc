package com.blockcolc.preview

import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.StrictJson
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.blueprints.NativeBlueprintSection
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.NativeUi
import com.blockcolc.preview.ui.durationBuildingLabel
import com.blockcolc.preview.world.WorldPlanBuilder
import com.blockcolc.preview.world.projectedWorld
import com.blockcolc.storage.CloudWorkspace
import com.blockcolc.world.generation.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DurationConstructionTest {
    private val initial=DomainEngine.initial("Asia/Shanghai")
    private val catalog by lazy { BuiltinBlueprintCatalog.load() }
    private fun envelope(credit:JSONObject?,revision:Int=1):String {
        val root=JSONObject().put("kind","duration-construction-v1").put("accountId","sample").put("epoch","a")
            .put("revision",revision).put("projection",credit ?: JSONObject.NULL)
        root.put("digest",StrictJson.sha(StrictJson.render(root)))
        return StrictJson.render(root)
    }
    private fun credit():JSONObject {
        fun flatten(s:NativeBlueprintSection):List<NativeBlueprintItem> =
            if(s.collections.isEmpty()) s.items else s.collections.flatMap(::flatten)
        val picker=NativeBlueprintLibrary.from(initial,catalog).selectableSections().flatMap(::flatten)
        val buildings=JSONArray()
        for (index in 0 until 58) {
            val b=picker[(10+index)%picker.size]
            val content=if(b.category=="native") JSONObject.NULL else
                StrictJson.sha(StrictJson.render(NativeBlueprintLibrary.importedSnapshot(catalog.content(b.id).json())))
            buildings.put(JSONObject().put("id",StrictJson.sha("test-"+index)).put("blueprintId",b.id)
                .put("asset",content).put("policy",0))
        }
        val balance=JSONObject().put("roundMs",2700000).put("targetRounds",10).put("totalMs",1570037000)
        return JSONObject().put("traceable",false).put("rows",325).put("untrustedRows",103).put("untrustedMs",360000000)
            .put("totalMs",1570037000).put("balances",JSONArray().put(balance)).put("buildings",buildings)
    }

    @Test fun externalConstructionAndSettlementLabelsUseTheSelectedLanguage() {
        val en=NativeUi(UiResources.load(),"en",false,false)
        val zh=en.copy(language="zh-CN")
        assertEquals("External focus · untraceable",en.text(DurationConstruction.TITLE))
        assertEquals("External focus · untraceable · Building 2",en.durationBuildingLabel(2))
        assertEquals("外部专注-不可追溯 · 第 2 座",zh.durationBuildingLabel(2))
    }

    @Test fun authenticCatalogCanBuildAll58ActualMeshesAndNeverChangesTheWorkspace() {
        val wire=envelope(credit())
        val snapshot=DurationConstruction.read(wire,"sample","a")
        val data=checkNotNull(snapshot.display)
        val b=data.balances.single()
        assertEquals(581L,b.wholeRounds)
        assertEquals(58L,b.buildings)
        assertEquals(1L,b.remainingRounds)
        assertEquals(1337000L,b.remainderMs)
        val original=DomainEngine.execute(initial,DomainEngine.command("CreateHabitProject","projectId" to "habit",
            "title" to "Study","blueprintId" to "builtin-small-workshop","targetRounds" to 10),1733000000000).state
        val entries=CloudWorkspace.split(original).entries
        val ordinary=projectedWorld(original,null)
        assertEquals(1,ordinary.buildings.size)
        val current=projectedWorld(original,data)
        assertEquals(59,current.buildings.size)
        assertEquals(ordinary.buildings,current.buildings.take(1))
        assertEquals(ordinary.activeProjectId,current.activeProjectId)
        val plan=WorldPlanBuilder().prepare(current)
        val all=plan.buildings.drop(1)
        assertEquals(58,all.size)
        assertEquals("builtin-local-bottle-lighthouse-cove",all.first().blueprint.id)
        assertTrue(all.last().blueprint.id.startsWith("builtin-local-atlas-"))
        assertEquals(58,all.count { catalog.find(it.blueprint.id)?.category=="supplemental" })
        for (prepared in all) {
            assertEquals(prepared.fact.blueprint.id,prepared.blueprint.id)
            assertTrue(prepared.fact.rewards.isEmpty() && !prepared.fact.active && prepared.fact.completion==10000)
            assertTrue(prepared.blueprint.voxels.isNotEmpty())
            assertTrue(prepared.originalGeometry.sourceCount>0)
            assertTrue(prepared.originalGeometry.batches.any { it.instanceCount>0 })
        }
        assertEquals(59,plan.buildings.map { it.placement.settlementIndex }.distinct().size)
        assertEquals(entries,CloudWorkspace.split(original).entries)
        assertEquals(ordinary.buildings,projectedWorld(original,null).buildings)
        println("duration proof: "+all.size+" buildings / "+all.sumOf { it.originalGeometry.sourceCount }+
            " source voxels / "+all.sumOf { it.originalGeometry.batches.sumOf { batch->batch.instanceCount.toLong() } }+" draw instances")

        assertSame(snapshot,DurationConstruction.read(wire,"sample","a",snapshot))
        val binding=BoundConstruction(snapshot,"db",1L)
        assertSame(data,binding.visibleFor("sample","db",1L))
        assertNull(binding.visibleFor("other","db",1L))
        assertNull(binding.visibleFor(null,"db",1L))
        assertNull(binding.visibleFor("sample","other",1L))
        assertNull(binding.visibleFor("sample","db",2L))
        val removed=DurationConstruction.read(envelope(null,2),"sample","a",snapshot)
        assertNull(removed.display)
        assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(wire,"sample","a",removed) }
    }

    @Test fun noAccountOrEpochConfusionUnknownFieldsWrongDigestOrForgedAward() {
        val p=credit()
        val text=envelope(p)
        for ((account,epoch) in listOf("wrong" to "a","sample" to "b")) {
            assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(text,account,epoch) }
        }
        assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(text.replace("1570037000","1570038000"),"sample","a") }
        assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(envelope(p.put("startedAt","fake")),"sample","a") }
        p.remove("startedAt")
        p.getJSONArray("buildings").getJSONObject(0).put("asset","0".repeat(64))
        assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(envelope(p),"sample","a") }
        p.getJSONArray("buildings").remove(0)
        assertThrows(IllegalArgumentException::class.java) { DurationConstruction.read(envelope(p),"sample","a") }
    }

    @Test fun displacedOrdinaryPlotsAndReservedLotsWinAgainstTheEntireSuffix() {
        val ordinary=List(13){VillageInput(it.toLong(),FootprintBounds(0,12,0,12))}
        val plan=GridPlan(mapOf(3L to GridSite(34,36,1)),listOf(GridLot(0,0,29)),RoadCell(-25,36))
        val before=VillageLayout.planned(ordinary,plan)
        val all=ordinary+List(58) { VillageInput(it.toLong()+13,FootprintBounds(0,18,0,13)) }
        val planned=VillageLayout.withDisplaySuffix(all,plan,58)
        assertEquals(before,planned.take(ordinary.size))
        assertEquals(71,planned.map { it.worldPosition }.distinct().size)
        for (plot in planned.drop(13)) {
            assertTrue(kotlin.math.abs(plot.worldPosition.x)>=(29+plot.footprint.width)/2 ||
                kotlin.math.abs(plot.worldPosition.z)>=(29+plot.footprint.depth)/2)
        }
    }
}
