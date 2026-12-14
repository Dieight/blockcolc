package com.blockcolc.world

import com.blockcolc.world.generation.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException

class VillageLayoutTest {
    private val oracle by lazy{JSONObject(javaClass.getResource("/generation-oracle.json")!!.readText())}
    private fun rows(a:JSONArray)=List(a.length()){a.getJSONObject(it)}
    private fun bounds(x:JSONObject)=FootprintBounds(x.getLong("minX"),x.getLong("maxX"),x.getLong("minZ"),x.getLong("maxZ"))
    private fun point(x:JSONObject)=Position2(x.getDouble("x"),x.getDouble("z"))
    private fun road(x:JSONObject)=RoadCell(x.getInt("x"),x.getInt("z"))
    private fun position(label:String,expected:JSONObject,actual:Position3){
        assertEquals("$label x",expected.getDouble("x"),actual.x,1e-9);assertEquals("$label y",expected.getDouble("y"),actual.y,1e-9);assertEquals("$label z",expected.getDouble("z"),actual.z,1e-9)
    }
    private fun spatial(label:String,expected:JSONObject,actualPosition:Position3,rotation:Double,footprint:Footprint,offset:Position2){
        position(label,expected.getJSONObject("worldPosition"),actualPosition)
        assertEquals("$label rotation",expected.getDouble("rotationY"),rotation,1e-12)
        val footprintExpected=expected.getJSONObject("footprint")
        assertEquals("$label width",footprintExpected.getDouble("width"),footprint.width,0.0);assertEquals("$label depth",footprintExpected.getDouble("depth"),footprint.depth,0.0)
        val offsetExpected=expected.getJSONObject("blueprintOffset")
        assertEquals("$label offset x",offsetExpected.getDouble("x"),offset.x,1e-12);assertEquals("$label offset z",offsetExpected.getDouble("z"),offset.z,1e-12)
    }
    @Test fun fixedHouseReservedLotAndHubKeepTheSameFootprintInTheMapAndWorld() {
        val input=listOf(VillageInput(0,FootprintBounds(2,12,5,23)),VillageInput(1,FootprintBounds(0,10,0,10)))
        val map=GridPlan(mapOf(0L to GridSite(44,25,1)),listOf(GridLot(0,0,21)),RoadCell(24,-32))
        val layout=VillageLayout.planned(input,map)
        assertEquals(VillageLayout.generate(input),VillageLayout.planned(input,GridPlan()))
        assertEquals(19.0,layout[0].footprint.width,0.0)
        assertEquals(44.0,layout[0].worldPosition.x,0.0)
        assertTrue(layout[0].entrance.x>53)
        val roads=VillageLayout.plannedRoads(layout,map)
        assertTrue(layout.all{it.entrance in roads})
        assertTrue(map.hub in roads)
        assertFalse(roads.any {kotlin.math.abs(it.x)<=10&&kotlin.math.abs(it.z)<=10})
        assertEquals(layout,VillageLayout.planned(input.reversed(),map).reversed())
        assertThrows(CancellationException::class.java){VillageLayout.planned(input,map){true}}
    }
    @Test fun streetsReachEveryDoorWithoutCrossingHomesOrReservedLots() {
        val plan=GridPlan(lots=listOf(GridLot(-53,50,13)),hub=RoadCell(63,60))
        for((w,d,n) in listOf(Triple(13,13,14), Triple(9,25,12), Triple(25,9,12), Triple(12,12,14))) {
            val inputs=List(n){VillageInput(it.toLong(),FootprintBounds(0,w-1,0,d-1))}
            val plots=VillageLayout.planned(inputs,plan)
            val cells=VillageLayout.plannedRoads(plots,plan).toHashSet()
            for(cell in cells) {
                assertFalse("Reserved plot $cell",kotlin.math.abs(cell.x+53)<=6 && kotlin.math.abs(cell.z-50)<=6)
                assertFalse("Paved a house at $cell",plots.any {
                    kotlin.math.abs(cell.x-it.worldPosition.x)<=it.footprint.width/2 &&
                        kotlin.math.abs(cell.z-it.worldPosition.z)<=it.footprint.depth/2
                })
            }
            val reached=hashSetOf<RoadCell>()
            val pending=ArrayDeque<RoadCell>()
            pending.add(checkNotNull(plan.hub))
            while(pending.isNotEmpty()) {
                val p=pending.removeFirst()
                if(p !in cells || !reached.add(p)) continue
                pending.add(RoadCell(p.x+1,p.z))
                pending.add(RoadCell(p.x-1,p.z))
                pending.add(RoadCell(p.x,p.z+1))
                pending.add(RoadCell(p.x,p.z-1))
            }
            for(plot in plots) assertTrue("Disconnected ${w}x$d: $plot",plot.entrance in reached)
        }
    }

    @Test fun displaySuffixKeepsOrdinaryPlotsAcrossGapsAndLegacyOrdering() {
        val bounds=FootprintBounds(0,8,0,12)
        val plan=GridPlan(lots=listOf(GridLot(0,0,17)),hub=RoadCell(-20,40))
        for((prefix,tail) in listOf(
            listOf(0L,3L,7L) to listOf(8L,9L),
            listOf(3L,0L,7L) to listOf(1L,2L),
            listOf(0L,3L) to listOf(9999L),
            listOf(0L,9999L) to listOf(10000L,10001L),
        )) {
            val ordinary=prefix.map { VillageInput(it,bounds) }
            val all=ordinary+tail.map { VillageInput(it,FootprintBounds(0,17,0,11)) }
            val result=VillageLayout.withDisplaySuffix(all,plan,tail.size)
            assertEquals(VillageLayout.planned(ordinary,plan),result.take(prefix.size))
            assertEquals(all.map { it.settlementIndex },result.map { it.settlementIndex })
            assertEquals(all.size,result.distinctBy { it.worldPosition }.size)
        }
    }

    @Test fun cancelledPlanningNeverPublishesAPartialStreetNetwork() {
        val plan=GridPlan(hub=RoadCell(110,110))
        val plots=VillageLayout.planned(listOf(VillageInput(0,FootprintBounds(0,9,0,11))),plan)
        var checks=0
        assertThrows(CancellationException::class.java) { VillageLayout.plannedRoads(plots,plan) { ++checks>5 } }
        val visits=mutableSetOf<RoadCell>()
        val roads=VillageLayout.roadNetwork(plots,plan,{false}) { id,cell ->
            assertEquals(0L,id)
            visits+=cell
        }
        assertTrue(plots.single().entrance in visits)
        assertTrue(visits.all { it in roads })
        assertEquals(roads,VillageLayout.plannedRoads(plots,plan))
    }

    @Test fun mapJunctionFollowsTheAutomaticPlazaAndItsDisplacement() {
        val inputs=listOf(VillageInput(0,FootprintBounds(0,12,0,12)))
        val placement=VillageLayout.generate(inputs)
        val standard=VillageLayout.roadJunction(placement,GridPlan())
        assertEquals(VillageLayout.plaza(placement),standard)
        assertFalse(standard==RoadCell(0,0))
        val plan=GridPlan(lots=listOf(GridLot(standard.x,standard.z,13)))
        val moved=VillageLayout.roadJunction(placement,plan)
        assertFalse(moved==standard)
        val network=VillageLayout.plannedRoads(placement,plan)
        for(dx in -2..2)for(dz in -2..2)assertTrue(RoadCell(moved.x+dx,moved.z+dz) in network)
        val manual=plan.copy(hub=RoadCell(-20,-20))
        assertEquals(manual.hub,VillageLayout.roadJunction(placement,manual))
    }

    @Test fun sparseVisitPreservesTheRealSlotKeysWithoutScanningMissingHistory() {
        val distant=9_007_199_254_740_990L
        val bounds=FootprintBounds(0,9,0,12)
        val items=listOf(VillageInput(distant,bounds),VillageInput(0,bounds))
        var steps=0
        val placed=VillageLayout.generate(items){ ++steps>1000 }
        assertEquals(listOf(distant,0L),placed.map{it.settlementIndex})
        assertEquals(VillageLayout.generate(items.reversed()).reversed(),placed)
        val normal=VillageLayout.generate(listOf(VillageInput(19,bounds)))
        assertEquals(normal.single(),VillageLayout.generate(List(19){
            VillageInput(it.toLong(),FootprintBounds(0,12,0,12))
        }+VillageInput(19,bounds)).last())
    }

    @Test fun actualFormalSourceIsBoundToTheLayoutOracle(){
        val root=generateSequence(File(System.getProperty("user.dir"))){it.parentFile}.first{File(it,"packages/voxel/src/village.ts").isFile}
        val hashes=oracle.getJSONObject("sourceHashes")
        hashes.keys().forEach{path->val actual=MessageDigest.getInstance("SHA-256").digest(File(root,path).readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)};assertEquals("Stale generation oracle: $path",hashes.getString(path),actual)}
    }
    @Test fun arbitraryBlueprintBoundsCountsMissingPlotsAndRewardsMatchTheFormalGenerator(){
        val layouts=rows(oracle.getJSONArray("layouts"));assertTrue(layouts.size>20)
        for(case in layouts){
            val name=case.getString("name")
            val inputs=rows(case.getJSONArray("inputs")).map{VillageInput(it.getLong("settlementIndex"),bounds(it.getJSONObject("blueprint").getJSONObject("bounds")))}
            val placements=VillageLayout.generate(inputs);val truth=rows(case.getJSONArray("placements"))
            assertEquals(name,truth.size,placements.size)
            for((i,p)in placements.withIndex()){
                assertEquals("$name index $i",truth[i].getLong("settlementIndex"),p.settlementIndex)
                spatial("$name:$i",truth[i],p.worldPosition,p.rotationY,p.footprint,p.blueprintOffset)
                assertEquals("$name entrance $i",road(truth[i].getJSONObject("entrance")),p.entrance)
            }
            assertEquals("$name plaza",road(case.getJSONObject("plaza")),VillageLayout.plaza(placements))
            val roads=VillageLayout.roads(placements);val expectedRoads=rows(case.getJSONArray("roads")).map(::road)
            assertEquals("$name road count",expectedRoads.size,roads.size)
            for(i in roads.indices)assertEquals("$name road $i",expectedRoads[i],roads[i])
            val hosts=rows(case.getJSONArray("hosts")).map{host->DecorationHost(host.getString("projectId"),placements.first{it.settlementIndex==host.getLong("settlementIndex")})}
            val decorations=rows(case.getJSONArray("decorations")).map{d->DecorationInput(d.getString("rewardId"),d.getString("resourceId"),d.getString("date"),d.getString("projectId"),bounds(d.getJSONObject("blueprint").getJSONObject("bounds")),point(d.getJSONObject("localPosition")),d.getInt("rotationQuarterTurns"))}
            val placed=VillageLayout.decorations(decorations,hosts,roads);val expected=rows(case.getJSONArray("decorationPlacements"))
            assertEquals("$name reward count",expected.size,placed.size)
            for((i,p)in placed.withIndex()){
                val e=expected[i];assertEquals("$name reward identity $i",e.getString("rewardId"),p.input.rewardId)
                spatial("$name reward $i",e,p.worldPosition,p.rotationY,p.footprint,p.blueprintOffset)
            }
        }
    }
    @Test fun placementGroundSamplingIncludesNegativeRoundingAndFractionalCoordinates(){
        val samples=rows(oracle.getJSONArray("heights"));assertTrue(samples.size>2000)
        for(p in samples)assertEquals("height at $p",p.getDouble("height"),VillageLayout.terrainHeightAt(p.getDouble("x"),p.getDouble("z")),0.0)
    }
    @Test fun invalidOrCancelledGenerationCannotReturnAPartialLayout(){
        val shape=FootprintBounds(-2,10,-2,10)
        assertThrows(IllegalArgumentException::class.java){VillageLayout.generate(listOf(VillageInput(-1,shape)))}
        assertThrows(IllegalArgumentException::class.java){VillageLayout.generate(listOf(VillageInput(0,shape),VillageInput(0,shape)))}
        assertThrows(IllegalArgumentException::class.java){VillageLayout.generate(listOf(VillageInput(9_007_199_254_740_992L,shape)))}
        assertThrows(IllegalArgumentException::class.java){VillageLayout.terrainHeightAt(Double.NaN,0.0)}
        var checks=0
        assertThrows(CancellationException::class.java){VillageLayout.generate(List(100){VillageInput(it.toLong(),shape)}){++checks>=4}}
        assertTrue(checks>=4)
        val first=VillageLayout.generate(listOf(VillageInput(0,shape)))
        assertThrows(CancellationException::class.java){VillageLayout.roads(first){true}}
        assertEquals(first,VillageLayout.generate(listOf(VillageInput(0,shape))))
    }
}
