package com.blockcolc.world.generation

import java.text.Collator
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlin.math.*

data class FootprintBounds(val minX:Long,val maxX:Long,val minZ:Long,val maxZ:Long){
    constructor(minX:Int,maxX:Int,minZ:Int,maxZ:Int):this(minX.toLong(),maxX.toLong(),minZ.toLong(),maxZ.toLong())
    init{require(minX<=maxX&&minZ<=maxZ&&listOf(minX,maxX,minZ,maxZ).all{it in -9_007_199_254_740_991L..9_007_199_254_740_991L})}
    val width get()=maxX-minX+1
    val depth get()=maxZ-minZ+1
}
data class Position2(val x:Double,val z:Double)
data class Position3(val x:Double,val y:Double,val z:Double)
data class Footprint(val width:Double,val depth:Double)
data class RoadCell(val x:Int,val z:Int)
data class VillageInput(val settlementIndex:Long,val bounds:FootprintBounds)
data class GridSite(val x:Int, val z:Int, val turns:Int, val elevation:Int = 0) {
    init { require(x in -112..112 && z in -112..112 && turns in 0..3 && elevation in -2..8) }
}
data class GridLot(val x:Int, val z:Int, val size:Int) {
    init { require(x in -112..112 && z in -112..112 && size in 9..65) }
}
data class GridRoadNode(val x:Int, val z:Int, val kind:String = "plaza") {
    init { require(x in -112..112 && z in -112..112 && kind in setOf("plaza", "junction")) }
}
data class GridPlan(
    val plots:Map<Long,GridSite> = emptyMap(),
    val lots:List<GridLot> = emptyList(),
    val hub:RoadCell? = null,
    val layoutPreset:String? = null,
    val roadStyle:String? = null,
    val roadNodes:List<GridRoadNode> = emptyList(),
    val terrainEdits:List<TerrainStampSpec> = emptyList(),
) {
    val automatic get()=plots.isEmpty() && lots.isEmpty() && hub==null &&
        (layoutPreset==null || layoutPreset=="spiral") &&
        roadStyle==null && roadNodes.isEmpty() && terrainEdits.isEmpty()
}

data class StyledRoadNetwork(
    val cells:List<RoadCell>,
    val mainCells:Set<RoadCell>,
    val lamps:List<RoadCell>,
    val style:String = "cobble",
)

data class VillagePlacement(val settlementIndex:Long,val worldPosition:Position3,val rotationY:Double,val footprint:Footprint,val blueprintOffset:Position2,val entrance:RoadCell,val elevationOffset:Int = 0)
data class DecorationInput(val rewardId:String,val resourceId:String,val date:String,val projectId:String,val bounds:FootprintBounds,val localPosition:Position2,val quarterTurns:Int){
    init{require(quarterTurns in 0..3&&localPosition.x.isFinite()&&localPosition.z.isFinite())}
}
data class DecorationHost(val projectId:String,val placement:VillagePlacement)
data class DecorationPlacement(val input:DecorationInput,val worldPosition:Position3,val rotationY:Double,val footprint:Footprint,val blueprintOffset:Position2)

/** V4 spatial layout from the actual blueprint bounds. No fixture count,
 * prebuilt world or progress threshold participates in placement. Coordinates
 * stay Double until the renderer boundary. Cancellation never adopts a partial
 * village; this computation belongs on a generation worker, not the writer. */
object VillageLayout {
    private data class Rect(val minX:Double,val maxX:Double,val minZ:Double,val maxZ:Double)
    private fun checkpoint(cancelled:()->Boolean){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("World generation superseded")}
    fun generate(inputs:List<VillageInput>,cancelled:()->Boolean={false}):List<VillagePlacement>{
        checkpoint(cancelled)
        require(inputs.all{it.settlementIndex in 0..9_007_199_254_740_991L}){"Invalid settlement index"}
        val byIndex=inputs.associateBy{it.settlementIndex};require(byIndex.size==inputs.size){"Duplicate settlement index"}
        if(inputs.isEmpty())return emptyList()
        val placements=HashMap<Long,VillagePlacement>();val occupied=ArrayList<Rect>()
        // Normal gaps left by deleted projects keep their V4 slots. Never
        // scan up to an untrusted, extremely sparse backup/visitor index.
        val last=byIndex.keys.max()
        val indices:Iterable<Long> = if(last+1-inputs.size<=512L) 0..last else byIndex.keys.sorted()
        // Occupancy only grows. A previously rejected candidate cannot become
        // valid for another building with exactly the same dimensions.
        val nextCandidate=HashMap<Footprint,Long>()
        for(index in indices){
            checkpoint(cancelled)
            val source=byIndex[index]?.bounds
            val sourceWidth=source?.width?.toDouble()?:13.0;val sourceDepth=source?.depth?.toDouble()?:13.0
            val offset=source?.let{Position2(-(it.minX+it.maxX)/2.0,-(it.minZ+it.maxZ)/2.0)}?:Position2(0.0,0.0)
            val size=Footprint(sourceWidth,sourceDepth)
            var candidateIndex=nextCandidate[size] ?: 0L
            while(true){
                if(candidateIndex%64==0L)checkpoint(cancelled)
                val candidate=spiral(candidateIndex++)
                val rotation=rotation(candidate.x,candidate.z);val turn=abs(sin(rotation))>.5
                val width=if(turn)sourceDepth else sourceWidth;val depth=if(turn)sourceWidth else sourceDepth
                val rect=rect(candidate.x,candidate.z,width,depth)
                if(occupied.any{overlap(rect,it,3.0)})continue
                occupied+=rect
                nextCandidate[size]=candidateIndex
                if(source!=null){
                    val entranceDistance=depth/2+2
                    placements[index]=VillagePlacement(index,Position3(candidate.x,terrainHeightAt(candidate.x,candidate.z),candidate.z),rotation,Footprint(width,depth),offset,
                        RoadCell(jsRoundInt(candidate.x+sin(rotation)*entranceDistance),jsRoundInt(candidate.z+cos(rotation)*entranceDistance)))
                }
                break
            }
        }
        return inputs.map{placements.getValue(it.settlementIndex)}
    }
    /** Preserve the V4 solution for every unaffected house. Only an auto plot
     * blocked by a reservation or a fixed house needs a new spiral search. */
    fun planned(inputs:List<VillageInput>, plan:GridPlan, cancelled:()->Boolean={false}):List<VillagePlacement> =
        withDisplaySuffix(inputs,plan,0,cancelled)

    /** Resolve every ordinary plot (including displaced automatic ones) before
     * admission of any display-only monuments. They own no planner positions. */
    fun withDisplaySuffix(inputs:List<VillageInput>, plan:GridPlan, suffix:Int,
        cancelled:()->Boolean={false}):List<VillagePlacement>{
        require(suffix in 0..inputs.size)
        val automatic = generate(inputs,cancelled)
        if(plan.automatic) return automatic
        val occupied = plan.lots.map { rect(it.x.toDouble(), it.z.toDouble(), it.size.toDouble(), it.size.toDouble()) }.toMutableList()
        plan.hub?.let { occupied += rect(it.x.toDouble(),it.z.toDouble(),5.0,5.0) }
        for (node in plan.roadNodes) {
            val sz = if (node.kind == "plaza") 5.0 else 3.0
            occupied += rect(node.x.toDouble(), node.z.toDouble(), sz, sz)
        }
        val preset = plan.layoutPreset?.takeIf { it == "waterfront" || it == "courtyard" }
        fun presetCandidate(i:Long):Pair<Position2,Double> {
            return when (preset) {
                "waterfront" -> {
                    val row = (i / 10L).toInt()
                    val col = (i % 10L).toInt()
                    val signed = if (col == 0) 0 else if (col % 2 == 1) (col + 1) / 2 else -(col / 2)
                    val x = signed * 14.0
                    val curve = floor(sin(x * 0.045) * 6.0 + 0.5)
                    val side = if (row % 2 == 0) 1 else -1
                    val band = (row / 2) + 1
                    val z = curve + side * (7.0 + band * 14.0)
                    val angle = if (side > 0) PI else 0.0
                    Position2(x, z) to angle
                }
                "courtyard" -> {
                    val ring = (i / 8L).toInt() + 1
                    val slot = (i % 8L).toInt()
                    val r = 17.0 + (ring - 1) * 16.0
                    val a = slot * (PI / 4.0) + if (ring % 2 == 0) PI / 8.0 else 0.0
                    val x = floor(cos(a) * r + 0.5)
                    val z = floor(sin(a) * r + 0.5)
                    Position2(x, z) to rotation(x, z)
                }
                else -> {
                    val pos = spiral(i)
                    pos to rotation(pos.x, pos.z)
                }
            }
        }
        fun place(p:VillagePlacement,x:Double,z:Double,angle:Double,elevation:Int=0):VillagePlacement {
            val swap = abs(sin(angle-p.rotationY)) > .5
            val w = if(swap) p.footprint.depth else p.footprint.width
            val d = if(swap) p.footprint.width else p.footprint.depth
            // The first street tile is two cells past the last occupied
            // centre. Use the rotated frontage and mirror both directions.
            val reach = floor((if(abs(sin(angle))>.5) w else d)/2) + 2
            return p.copy(worldPosition=Position3(x,terrainHeightAt(x,z),z),rotationY=angle,footprint=Footprint(w,d),
                entrance=RoadCell(jsRoundInt(x+sin(angle)*reach),jsRoundInt(z+cos(angle)*reach)),elevationOffset=elevation)
        }
        fun admit(p:VillagePlacement):Boolean {
            val r = rect(p.worldPosition.x,p.worldPosition.z,p.footprint.width,p.footprint.depth)
            if(occupied.any { overlap(it,r,3.0) }) return false
            occupied+=r
            return true
        }
        val result = mutableMapOf<Long,VillagePlacement>()
        fun settle(batch:List<VillagePlacement>, ordinary:Boolean) {
            val order=batch.sortedBy { it.settlementIndex }
            if (ordinary) for(p in order) {
                checkpoint(cancelled)
                val pin=plan.plots[p.settlementIndex] ?: continue
                val fixed=place(p,pin.x.toDouble(),pin.z.toDouble(),pin.turns*PI/2,pin.elevation)
                // An old archive may have a different blueprint at this index.
                if(admit(fixed)) result[p.settlementIndex]=fixed
            }
            if (preset == null) {
                for(p in order) if(p.settlementIndex !in result && admit(p)) {
                    // Keep the V4 position and heading but rotate the entrance correctly.
                    result[p.settlementIndex]=place(p,p.worldPosition.x,p.worldPosition.z,p.rotationY)
                }
            }
            // Displaced or preset-arranged plots processed in deterministic input order.
            for(p in batch) if(p.settlementIndex !in result) {
                var i=0L
                var candidate:VillagePlacement
                do {
                    if(i%64L==0L) checkpoint(cancelled)
                    val (pos, angle) = if (preset != null && i < 160L) presetCandidate(i++) else {
                        val sp = spiral(if (preset != null) i++ - 160L else i++)
                        sp to rotation(sp.x, sp.z)
                    }
                    candidate=place(p,pos.x,pos.z,angle)
                } while(!admit(candidate))
                result[p.settlementIndex]=candidate
            }
        }
        if(suffix==0) settle(automatic,true)
        else {
            val original=automatic.subList(0,automatic.size-suffix)
            val display=automatic.subList(original.size,automatic.size)
            // Appended indices cannot influence any earlier spiral candidate,
            // unless the archive crosses V4's sparse-history threshold. Keep
            // the independent solve for that case or interleaved legacy keys.
            val last=original.maxOfOrNull { it.settlementIndex } ?: -1L
            val sameMode=(last+1-original.size<=512L)==
                (automatic.maxOf { it.settlementIndex }+1-automatic.size<=512L)
            val reuse=sameMode && display.all { it.settlementIndex>last }
            settle(if(reuse) original else generate(inputs.dropLast(suffix),cancelled),true)
            settle(display,false)
        }
        return automatic.map { result.getValue(it.settlementIndex) }
    }

    fun roads(placements:List<VillagePlacement>,cancelled:()->Boolean={false}) =
        plannedRoads(placements, GridPlan(), cancelled)

    fun plannedRoads(placements:List<VillagePlacement>,plan:GridPlan,cancelled:()->Boolean={false}) =
        roadNetwork(placements,plan,cancelled,null)

    /** Hierarchical multi-node road solver with main avenues, narrow entrance lanes,
     * and automatic roadside streetlamp markers along primary avenues. */
    fun styledRoads(placements:List<VillagePlacement>,plan:GridPlan,cancelled:()->Boolean={false}):StyledRoadNetwork {
        checkpoint(cancelled)
        val style = plan.roadStyle ?: "cobble"
        if (plan.roadNodes.isEmpty()) {
            val cells = roadNetwork(placements, plan, cancelled, null)
            val main = cells.toHashSet()
            val lamps = if (plan.roadStyle == null) emptyList() else placeAvenueLamps(cells, placements, plan.lots)
            return StyledRoadNetwork(cells, main, lamps, style)
        }
        val cells = LinkedHashSet<RoadCell>()
        val mainCells = LinkedHashSet<RoadCell>()
        val primary = roadJunction(placements, plan, cancelled)
        val hubs = buildList {
            add(GridRoadNode(primary.x, primary.z, "plaza"))
            for (node in plan.roadNodes) {
                if (node.x != primary.x || node.z != primary.z) add(node)
            }
        }
        val blocked = HashSet<RoadCell>()
        val occupied = HashSet<RoadCell>()
        fun blockPlot(x:Int, z:Int, halfWidth:Int, halfDepth:Int) {
            for (i in -halfWidth-1..halfWidth+1) for (j in -halfDepth-1..halfDepth+1) {
                val cell = RoadCell(x + i, z + j)
                blocked += cell
                if (abs(i) <= halfWidth && abs(j) <= halfDepth) occupied += cell
            }
        }
        for (lot in plan.lots) blockPlot(lot.x, lot.z, lot.size / 2, lot.size / 2)
        for (p in placements) {
            checkpoint(cancelled)
            blockPlot(p.worldPosition.x.toInt(), p.worldPosition.z.toInt(),
                p.footprint.width.toInt() / 2, p.footprint.depth.toInt() / 2)
        }
        fun markCell(point:RoadCell, isMain:Boolean) {
            if (point in occupied) return
            cells += point
            if (isMain) mainCells += point
        }
        for (hub in hubs) {
            val r = if (hub.kind == "plaza") 2 else 1
            for (x in hub.x - r..hub.x + r) for (z in hub.z - r..hub.z + r) markCell(RoadCell(x, z), true)
        }
        val extent = maxOf(
            hubs.maxOf { max(abs(it.x), abs(it.z)) },
            placements.maxOfOrNull { max(abs(it.entrance.x), abs(it.entrance.z)) } ?: 0,
        )
        val limit = extent + 72
        fun searchFrom(origin:RoadCell, obs:Set<RoadCell>):RouteSearch =
            if (limit in 1..512) GridStreetSearch(origin, obs, limit, cancelled)
            else StreetSearch(origin, obs, 0L, limit, cancelled)

        // Prim MST connecting all plaza/junction nodes into 3-wide main avenues.
        val connected = HashSet<Int>().apply { add(0) }
        val avenueSpine = ArrayList<RoadCell>()
        while (connected.size < hubs.size) {
            checkpoint(cancelled)
            var bestFrom = 0
            var bestTo = -1
            var bestDist = Double.POSITIVE_INFINITY
            for (u in connected) for (v in hubs.indices) {
                if (v in connected) continue
                val d = hypot((hubs[u].x - hubs[v].x).toDouble(), (hubs[u].z - hubs[v].z).toDouble())
                if (d < bestDist) { bestDist = d; bestFrom = u; bestTo = v }
            }
            if (bestTo < 0) break
            connected += bestTo
            val start = RoadCell(hubs[bestFrom].x, hubs[bestFrom].z)
            val goal = RoadCell(hubs[bestTo].x, hubs[bestTo].z)
            val path = searchFrom(start, blocked).route(goal) ?: searchFrom(start, occupied).route(goal) ?: listOf(start, goal)
            for (index in path.indices) {
                val pt = path[index]
                avenueSpine += pt
                markCell(pt, true)
                val before = path[maxOf(0, index - 1)]
                val after = path[minOf(path.lastIndex, index + 1)]
                if (before.x != after.x) { markCell(RoadCell(pt.x, pt.z - 1), true); markCell(RoadCell(pt.x, pt.z + 1), true) }
                else { markCell(RoadCell(pt.x - 1, pt.z), true); markCell(RoadCell(pt.x + 1, pt.z), true) }
            }
        }

        // Route each building entrance to its nearest hub (preferring narrow 2-wide lanes).
        val searchCache = HashMap<RoadCell, Pair<RouteSearch, Lazy<RouteSearch>>>()
        fun searchesFor(hubCell:RoadCell) = searchCache.getOrPut(hubCell) {
            searchFrom(hubCell, blocked) to lazy { searchFrom(hubCell, occupied) }
        }
        for (p in placements) {
            checkpoint(cancelled)
            val entry = p.entrance
            val nearest = hubs.minBy { hypot((it.x - entry.x).toDouble(), (it.z - entry.z).toDouble()) }
            val hubCell = RoadCell(nearest.x, nearest.z)
            val (wide, narrow) = searchesFor(hubCell)
            val path = (if (entry in blocked) null else wide.route(entry)) ?: narrow.value.route(entry) ?: listOf(entry)
            for (index in path.indices) {
                val pt = path[index]
                markCell(pt, false)
                val before = path[maxOf(0, index - 1)]
                val after = path[minOf(path.lastIndex, index + 1)]
                // 2-wide residential lane (center + 1 shoulder) keeps lanes distinct from 3-wide main avenues.
                if (before.x != after.x) markCell(RoadCell(pt.x, pt.z + 1), false)
                else markCell(RoadCell(pt.x + 1, pt.z), false)
            }
        }
        val sorted = cells.sortedWith(compareBy<RoadCell> { it.x }.thenBy { it.z })
        val lamps = placeAvenueLamps(if (avenueSpine.isNotEmpty()) avenueSpine else sorted, placements, plan.lots, cells)
        return StyledRoadNetwork(sorted, mainCells, lamps, style)
    }

    private fun placeAvenueLamps(
        spine:List<RoadCell>,
        placements:List<VillagePlacement>,
        lots:List<GridLot>,
        allRoads:Set<RoadCell> = spine.toHashSet(),
    ):List<RoadCell> {
        val lamps = ArrayList<RoadCell>()
        val candidates = spine.distinct()
        for (i in candidates.indices step 10) {
            val pt = candidates[i]
            val spot = listOf(RoadCell(pt.x + 2, pt.z), RoadCell(pt.x - 2, pt.z), RoadCell(pt.x, pt.z + 2), RoadCell(pt.x, pt.z - 2))
                .firstOrNull { cand ->
                    cand !in allRoads &&
                        lamps.none { hypot((it.x - cand.x).toDouble(), (it.z - cand.z).toDouble()) < 9.0 } &&
                        placements.none { abs(cand.x - it.worldPosition.x) <= it.footprint.width / 2 + 1.5 && abs(cand.z - it.worldPosition.z) <= it.footprint.depth / 2 + 1.5 } &&
                        lots.none { abs(cand.x - it.x) <= it.size / 2.0 + 1.5 && abs(cand.z - it.z) <= it.size / 2.0 + 1.5 }
                }
            if (spot != null) {
                lamps += spot
                if (lamps.size >= 28) break
            }
        }
        return lamps
    }

    /** The editor must start on the actual junction, including displaced automatic plazas. */
    fun roadJunction(placements:List<VillagePlacement>,plan:GridPlan,cancelled:()->Boolean={false}):RoadCell{
        val nominal=plan.hub ?: plaza(placements)
        fun free(spot: RoadCell) = placements.none { p ->
            abs(spot.x-p.worldPosition.x) < p.footprint.width/2+3 && abs(spot.z-p.worldPosition.z)<p.footprint.depth/2+3
        } && plan.lots.none { abs(spot.x-it.x)<it.size/2.0+3 && abs(spot.z-it.z)<it.size/2.0+3 }
        return if(plan.automatic || free(nominal)) nominal else {
            var i=1L
            var candidate:RoadCell
            do {
                checkpoint(cancelled)
                val offset=spiral(i++)
                candidate=RoadCell(nominal.x+offset.x.toInt(),nominal.z+offset.z.toInt())
            } while(!free(candidate))
            candidate
        }
    }

    /** Optional ownership information lets a replay draw only streets that
     * serve an existing house. The route solver is shared with the live map. */
    fun roadNetwork(placements:List<VillagePlacement>,plan:GridPlan,cancelled:()->Boolean,
                    record:((Long,RoadCell)->Unit)?):List<RoadCell>{
        if (record == null && plan.roadNodes.isNotEmpty()) {
            return styledRoads(placements, plan, cancelled).cells
        }
        checkpoint(cancelled)
        val cells=LinkedHashSet<RoadCell>()
        val plaza=roadJunction(placements,plan,cancelled)
        for(x in plaza.x-2..plaza.x+2)for(z in plaza.z-2..plaza.z+2)cells+=RoadCell(x,z)
        val blocked=HashSet<RoadCell>()
        val occupied=HashSet<RoadCell>()
        fun blockPlot(x:Int,z:Int,halfWidth:Int,halfDepth:Int) {
            // Only a single cell on each side is needed for a 3-wide road.
            // Rounding both bounds outwards closes a legal three-cell lane.
            for(i in -halfWidth-1..halfWidth+1)for(j in -halfDepth-1..halfDepth+1) {
                val cell=RoadCell(x+i,z+j)
                blocked+=cell
                if(abs(i)<=halfWidth && abs(j)<=halfDepth) occupied+=cell
            }
        }
        for(lot in plan.lots) {
            blockPlot(lot.x,lot.z,lot.size/2,lot.size/2)
        }
        for(p in placements){
            checkpoint(cancelled)
            if(plan.automatic) {
                // Preserve established V4 streets in untouched settlements.
                val r=rect(p.worldPosition.x,p.worldPosition.z,p.footprint.width,p.footprint.depth)
                for(x in floor(r.minX-1).toInt()..ceil(r.maxX+1).toInt())
                    for(z in floor(r.minZ-1).toInt()..ceil(r.maxZ+1).toInt())blocked+=RoadCell(x,z)
            } else {
                blockPlot(p.worldPosition.x.toInt(),p.worldPosition.z.toInt(),
                    p.footprint.width.toInt()/2,p.footprint.depth.toInt()/2)
            }
        }
        // All planned streets share one destination. Expand out from it once
        // per draft, stopping as soon as the last entrance has been reached.
        val extent=maxOf(abs(plaza.x),abs(plaza.z),
            placements.maxOfOrNull { max(abs(it.entrance.x),abs(it.entrance.z)) } ?: 0)
        fun fromPlaza(obstacles:Set<RoadCell>):RouteSearch {
            val limit=extent+72
            // A bounded byte grid serves all doors in a planning drag. Keep
            // sparse storage for unusually distant imported plots.
            return if(limit in 1..512) GridStreetSearch(plaza,obstacles,limit,cancelled)
                else StreetSearch(plaza,obstacles,0L,limit,cancelled)
        }
        val network=if(plan.automatic) null else fromPlaza(blocked)
        val narrow by lazy { fromPlaza(occupied) }
        for(p in placements){
            checkpoint(cancelled)
            val entry=p.entrance
            val points=if(network==null) {
                val limit=maxOf(abs(entry.x),abs(entry.z),abs(plaza.x),abs(plaza.z))+18
                StreetSearch(entry,blocked,p.settlementIndex,limit,cancelled).route(plaza) ?: listOf(entry)
            } else {
                // In a narrow gap between even footprints, keep a connected
                // centreline and clip the shoulders at the neighbouring pads.
                val wide=if(entry in blocked) null else network.route(entry)
                wide ?: narrow.route(entry) ?: listOf(entry)
            }
            fun mark(point:RoadCell) {
                if(point in occupied) return
                cells+=point
                record?.invoke(p.settlementIndex,point)
            }
            for(index in points.indices){
                val point=points[index];mark(point)
                val before=points[maxOf(0,index-1)];val after=points[minOf(points.lastIndex,index+1)]
                if(before.x!=after.x){mark(RoadCell(point.x,point.z-1));mark(RoadCell(point.x,point.z+1))}
                else{mark(RoadCell(point.x-1,point.z));mark(RoadCell(point.x+1,point.z))}
            }
        }
        return cells.sortedWith(compareBy<RoadCell>{it.x}.thenBy{it.z})
    }
    fun plaza(placements:List<VillagePlacement>):RoadCell{
        val core=placements.minByOrNull{it.settlementIndex}?:return RoadCell(0,0)
        val dx=sign(core.entrance.x-core.worldPosition.x).toInt();val dz=sign(core.entrance.z-core.worldPosition.z).toInt()
        return RoadCell(core.entrance.x+dx*3,core.entrance.z+dz*3)
    }
    fun decorations(inputs:List<DecorationInput>,hosts:List<DecorationHost>,roads:List<RoadCell>,cancelled:()->Boolean={false}) =
        plannedDecorations(inputs, hosts, roads, emptyList(), cancelled)
    fun plannedDecorations(inputs:List<DecorationInput>,hosts:List<DecorationHost>,roads:List<RoadCell>,lots:List<GridLot>,cancelled:()->Boolean={false}):List<DecorationPlacement>{
        checkpoint(cancelled)
        val byProject=hosts.associateBy{it.projectId}
        val occupied=hosts.map{rect(it.placement.worldPosition.x,it.placement.worldPosition.z,it.placement.footprint.width+2,it.placement.footprint.depth+2)}.toMutableList()
        for(lot in lots) occupied+=rect(lot.x.toDouble(),lot.z.toDouble(),lot.size+2.0,lot.size+2.0)
        val roadKeys=roads.toHashSet();val result=ArrayList<DecorationPlacement>()
        val collator=Collator.getInstance(Locale.US)
        for(input in inputs.sortedWith{a,b->collator.compare(a.rewardId,b.rewardId)}){
            checkpoint(cancelled)
            val host=byProject[input.projectId]?.placement?:continue
            val cos=cos(host.rotationY);val sin=sin(host.rotationY)
            val intended=Position2(host.worldPosition.x+input.localPosition.x*cos+input.localPosition.z*sin,
                host.worldPosition.z-input.localPosition.x*sin+input.localPosition.z*cos)
            val rotation=host.rotationY+input.quarterTurns*PI/2;val turn=abs(kotlin.math.sin(rotation))>.5
            val width=(if(turn)input.bounds.depth else input.bounds.width).toDouble();val depth=(if(turn)input.bounds.width else input.bounds.depth).toDouble()
            var index=0L
            while(true){
                if(index%64==0L)checkpoint(cancelled)
                val offset=spiral(index++);val x=intended.x+offset.x;val z=intended.z+offset.z;val rect=rect(x,z,width,depth)
                if(occupied.any{overlap(rect,it,1.0)}||roadIntersects(rect,roadKeys))continue
                occupied+=rect
                result+=DecorationPlacement(input,Position3(x,terrainHeightAt(x,z),z),rotation,Footprint(width,depth),
                    Position2(-(input.bounds.minX+input.bounds.maxX)/2.0,-(input.bounds.minZ+input.bounds.maxZ)/2.0))
                break
            }
        }
        return result
    }
    fun terrainHeightAt(x:Double,z:Double):Double{
        require(x.isFinite()&&z.isFinite())
        val distance=hypot(x*.92,z)
        val broad=sin(x*.075+z*.032)*1.25+cos(z*.09-x*.022)*.9
        val local=((stableHash("hill:${jsRound(x/7)}:${jsRound(z/7)}")%7)-3)*.22
        val axis=sin(x*.065)*5.5+cos(x*.018)*2.5
        val cut=if(abs(z-axis)<1.15&&distance>13)1.35 else 0.0
        val adjusted=distance+broad+local-cut
        return when{adjusted<10->3.0;adjusted<20->2.0;adjusted<34->1.0;else->0.0}
    }
    private fun spiral(index:Long):Position2{
        if(index==0L)return Position2(0.0,0.0)
        val ring=ceil((sqrt(index+1.0)-1)/2).toLong();val side=ring*2;val first=(side-1)*(side-1);val offset=index-first
        val point=when{offset<side->(-ring+offset) to -ring;offset<side*2->ring to (-ring+offset-side)
            offset<side*3->(ring-offset+side*2) to ring;else->-ring to (ring-offset+side*3)}
        return Position2(point.first*4.0,point.second*4.0)
    }
    private fun rotation(x:Double,z:Double):Double=when{
        x==0.0&&z==0.0->0.0;abs(x)>abs(z)->if(x>0)-PI/2 else PI/2;z>0->PI;else->0.0
    }
    private fun rect(x:Double,z:Double,width:Double,depth:Double)=Rect(x-width/2,x+width/2,z-depth/2,z+depth/2)
    private fun overlap(a:Rect,b:Rect,gap:Double)=a.minX<b.maxX+gap&&a.maxX+gap>b.minX&&a.minZ<b.maxZ+gap&&a.maxZ+gap>b.minZ
    private fun roadIntersects(rect:Rect,roads:Set<RoadCell>):Boolean{
        for(x in floor(rect.minX-1).toInt()..ceil(rect.maxX+1).toInt())for(z in floor(rect.minZ-1).toInt()..ceil(rect.maxZ+1).toInt())if(RoadCell(x,z)in roads)return true
        return false
    }
    private fun interface RouteSearch { fun route(goal:RoadCell):List<RoadCell>? }

    /** Same breadth-first order as StreetSearch(seed=0). An impassable
     * perimeter lets the hot loop visit four neighbours without allocating
     * RoadCells. Only the returned path becomes objects. */
    private class GridStreetSearch(
        origin:RoadCell, blocked:Set<RoadCell>, limit:Int, private val cancelled:()->Boolean,
    ):RouteSearch {
        private val offset=limit+1
        private val stride=2*offset+1
        private val markers=ByteArray(stride*stride)
        private val queue=IntArray(markers.size)
        private val start=index(origin)
        private val steps=if(stableHash("road:0")%2==0L) intArrayOf(1,-1,stride,-stride)
            else intArrayOf(stride,-stride,1,-1)
        private var head=0
        private var tail=1
        private fun index(cell:RoadCell)=(cell.z+offset)*stride+cell.x+offset
        init {
            for(i in 0 until stride) {
                markers[i]=-1
                markers[markers.lastIndex-i]=-1
                markers[i*stride]=-1
                markers[i*stride+stride-1]=-1
            }
            for(cell in blocked) if(cell.x in -limit..limit && cell.z in -limit..limit) markers[index(cell)]=-1
            queue[0]=start
            markers[start]=5
        }
        override fun route(goal:RoadCell):List<RoadCell>? {
            val end=index(goal)
            while(head<tail && markers[end]<=0) {
                if(head%512==0) checkpoint(cancelled)
                val here=queue[head++]
                for(i in steps.indices) {
                    val next=here+steps[i]
                    if(markers[next].toInt()!=0 && (next!=end || markers[next]>0)) continue
                    markers[next]=(i+1).toByte()
                    queue[tail++]=next
                }
            }
            if(markers[end]<=0) return null
            val path=ArrayList<RoadCell>()
            var at=end
            while(at!=start) {
                path+=RoadCell(at%stride-offset,at/stride-offset)
                at-=steps[markers[at].toInt()-1]
            }
            path+=RoadCell(start%stride-offset,start/stride-offset)
            return path.asReversed()
        }
    }

    private class StreetSearch(
        origin:RoadCell,private val blocked:Set<RoadCell>,seed:Long,
        private val limit:Int,private val cancelled:()->Boolean,
    ):RouteSearch {
        private val queue=java.util.ArrayDeque<RoadCell>().apply { add(origin) }
        private val parents=HashMap<RoadCell,RoadCell?>().apply { put(origin,null) }
        private val directions=if(stableHash("road:$seed")%2==0L)
            listOf(RoadCell(1,0),RoadCell(-1,0),RoadCell(0,1),RoadCell(0,-1))
            else listOf(RoadCell(0,1),RoadCell(0,-1),RoadCell(1,0),RoadCell(-1,0))

        override fun route(goal:RoadCell):List<RoadCell>? {
            var popped=0
            while(queue.isNotEmpty() && goal !in parents) {
                if(popped++%512==0) checkpoint(cancelled)
                val current=queue.removeFirst()
                for(direction in directions) {
                    val next=RoadCell(current.x+direction.x,current.z+direction.z)
                    if(abs(next.x)>limit || abs(next.z)>limit || next in parents) continue
                    if(next in blocked && next!=goal) continue
                    parents[next]=current
                    queue.addLast(next)
                }
            }
            if(goal !in parents) return null
            val reversed=ArrayList<RoadCell>()
            var next:RoadCell?=goal
            while(next!=null) {
                reversed+=next
                next=parents[next]
            }
            return reversed.asReversed()
        }
    }
    private fun stableHash(value:String):Long{var hash=0x811c9dc5.toInt();for(char in value)hash=(hash xor char.code)*0x01000193;return hash.toLong() and 0xffff_ffffL}
    private fun jsRound(value:Double)=floor(value+.5).toLong()
    private fun jsRoundInt(value:Double):Int{val rounded=jsRound(value);require(rounded in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()){"World coordinate exceeds grid range"};return rounded.toInt()}
}
