package com.blockcolc.preview.world

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.world.generation.WorldEnvironment
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.world.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class IrisWorldExportTest {
    @get:Rule val temp=TemporaryFolder()
    private val now=1792929600000L
    private val options=WorldRenderOptions(now,"UTC",weather=NativeWeatherOverride(NativeWeatherKind.CLEAR))

    private fun command(document:DomainDocument,name:String,vararg fields:Pair<String,Any?>,time:Long=now):DomainDocument =
        DomainEngine.execute(document,DomainEngine.command(name,*fields),time).also { check(it.ok) { it.error.toString() } }.state

    @Test fun committedTownViewsRestoreExactlyAndRepairDamagedSections() {
        var document=DomainEngine.initial("UTC")
        for(i in 1..8) {
            document=command(document,"CreateProject","projectId" to "p$i","title" to "Project $i",
                "blueprintId" to "builtin-small-workshop","subtasks" to JSONArray().put(JSONObject().put("id","t$i").put("title","Build")))
        }
        document=command(document,"SwitchActiveProject","projectId" to "p1")
        val beforeConstruction=document
        document=command(document,"StartFocus","sessionId" to "s1","subtaskId" to "t1","plannedDurationMs" to 1000)
        document=command(document,"CompleteFocus",time=now+1000)
        document=command(document,"ReportSubtaskProgress","reportId" to "r1","subtaskId" to "t1",
            "focusSessionIds" to JSONArray(listOf("s1")),"progressBasisPoints" to 5000,time=now+1000)
        val planner=WorldPlanBuilder()
        val compiler=NativeWorldPacketCompiler()
        val fixtureRoot=System.getenv("BLOCKCOLC_IRIS_FIXTURES")?.takeIf { it.isNotBlank() }?.let { File(it) }
        try {
            for((index,environment) in WorldEnvironment.entries.withIndex()) {
                val dir=File(temp.newFolder(environment.wireValue),"bridge")
                val exporter=IrisWorldExport(dir)
                val state=command(document,"ConfigureWorldEnvironment","environmentStyle" to environment.wireValue)
                val plan=planner.terrain(planner.prepare(WorldFacts.from(state)))
                val identity=WorldRequestIdentity("fixture.db",2,index.toLong())
                val frame=compiler.prepare(identity,plan,options)
                val initial=exporter.publish(plan,frame,options){false}
                fun current()=File(dir,"current").readText()
                fun manifest()=JSONObject(File(dir,"objects/"+current()+".json").readText())
                assertEquals(initial,current())
                val scene=manifest()
                assertEquals(identity.irisSource(),scene.getString("source"))
                val receipt=File(dir,"geometry").readText()
                assertEquals(129,receipt.length)
                val sections=scene.getJSONArray("sections")
                assertTrue(sections.length()>1)
                if(index==0) {
                    val previousState=command(beforeConstruction,"ConfigureWorldEnvironment","environmentStyle" to environment.wireValue)
                    val priorPlan=planner.terrain(planner.prepare(WorldFacts.from(previousState)))
                    val restored=WorldRequestIdentity(identity.database,3,0)
                    exporter.publish(priorPlan,compiler.prepare(restored,priorPlan,options),options){false}
                    assertEquals(restored.irisSource(),manifest().getString("source"))
                    assertNotEquals(sections.toString(),manifest().getJSONArray("sections").toString())
                    assertEquals(initial,exporter.publish(plan,frame,options){false})
                }
                assertEquals(frame.scene.animals?.initial?.agents?.size?:0,scene.getJSONArray("animals").length())
                val furnishings=listOf(NativeInteriorItem("globe",1.0,1.0,-3.5),NativeInteriorItem("armchair",-2.5,0.0,2.0,quarterTurns=1))
                val study=NativeInteriorCompiler().prepare(frame.scene.camera,frame.scene.orbitTargets,furnishings,exportFurnishings=true)
                exporter.interior(identity.irisSource(),"/study/test",study)
                assertNotEquals(initial,current())
                assertTrue(manifest().getJSONArray("furnishings").length()>4)
                assertEquals(identity.irisSource()+"/study/test",manifest().getString("source"))
                exporter.interior(identity.irisSource(),"",null)
                assertEquals(initial,current())
                val hash=sections.getJSONObject(0).getString("hash")
                val objectFile=File(dir,"objects/$hash.blocks")
                objectFile.writeBytes(ByteArray(objectFile.length().toInt()))
                val restarted=IrisWorldExport(dir)
                assertEquals(initial,restarted.publish(plan,frame,options){false})
                assertEquals(receipt,File(dir,"geometry").readText())
                assertEquals(hash,MessageDigest.getInstance("SHA-256").digest(objectFile.readBytes())
                    .joinToString("") { "%02x".format(it.toInt() and 255) })
                val facts=NativeAtmosphereInputs("UTC",weather=NativeWeatherOverride(NativeWeatherKind.SNOW),timeMinutes=720).sample(now)
                exporter.atmosphere(identity.irisSource(),facts)
                val atmosphere=JSONObject(File(dir,"atmosphere.json").readText())
                assertTrue(atmosphere.getBoolean("snowing"))
                assertEquals(6000,atmosphere.getInt("dayTicks"))
                assertEquals(initial,current())
                if(index==0) {
                    File(dir,"objects/"+receipt.substringAfter('/')+".terrain").writeText("damaged geometry index")
                    assertEquals(initial,IrisWorldExport(dir).publish(plan,frame,options){false})
                    assertEquals(receipt,File(dir,"geometry").readText())
                }
                fixtureRoot?.let { root ->
                    val output=File(root,environment.wireValue)
                    check(!output.exists()) { "Use an empty fixture output directory" }
                    check(dir.copyRecursively(output))
                }
                compiler.clear()
                planner.clear()
            }
        } finally { compiler.close(); planner.clear() }
    }
}
