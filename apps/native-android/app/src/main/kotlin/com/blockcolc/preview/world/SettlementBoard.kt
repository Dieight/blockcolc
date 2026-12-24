package com.blockcolc.preview.world

import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.HistoryPlot
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.world.generation.*
import kotlin.math.*

internal data class BoardPlot(val plot:HistoryPlot, val asset:NativeBlueprintItem?, val placement:VillagePlacement) {
    val x get() = placement.worldPosition.x.roundToInt()
    val z get() = placement.worldPosition.z.roundToInt()
    val turns get() = (placement.rotationY / (PI/2)).roundToInt().mod(4)
    val width get() = placement.footprint.width
    val depth get() = placement.footprint.depth
}

/** The editor and album use the same placement solver as the live world, with
 * just the saved dimensions. No terrain generation or voxel parse on touch. */
internal data class SettlementBoard(
    val book:SettlementHistory, val plots:List<BoardPlot>, val roads:List<RoadCell>,
    val plan:SettlementPlan, val junction:RoadCell, val roadDates:Map<RoadCell,Long> = emptyMap(),
) {
    fun free(x:Int,z:Int,w:Double,d:Double,except:Long?=null,claim:ReservedLot?=null,hub:Boolean=false):Boolean {
        fun conflict(cx:Int,cz:Int,cw:Double,cd:Double) =
            abs(x-cx) < (w+cw)/2+3 && abs(z-cz) < (d+cd)/2+3
        if (plan.sites.any { (index, pin) -> index != except && x==pin.x && z==pin.z }) return false
        return plots.none { it.plot.index != except && conflict(it.x,it.z,it.width,it.depth) } &&
            plan.lots.none { it != claim && conflict(it.x,it.z,it.size.toDouble(),it.size.toDouble()) } &&
            (hub || (
                plan.plaza?.let { !conflict(it.first,it.second,5.0,5.0) } != false &&
                plan.roadNodes.none { node ->
                    val sz = if (node.kind == "plaza") 5.0 else 3.0
                    conflict(node.x, node.z, sz, sz)
                }
            ))
    }

    fun canPlace(plot:BoardPlot, site:PlotSite):Boolean {
        val swap=(site.turns-plot.turns).mod(2)!=0
        val lot=plan.lots.firstOrNull { it.contains(site) }
        if (plot.plot.index !in plan.sites && plan.sites.size >= 1024) return false
        if(lot!=null && (lot.kind!="any" && lot.kind!=plot.plot.kind || max(plot.width,plot.depth)>lot.size)) return false
        return free(site.x,site.z,if(swap) plot.depth else plot.width,if(swap) plot.width else plot.depth, plot.plot.index,lot)
    }

    companion object {
        fun build(book:SettlementHistory, library:NativeBlueprintLibrary, changes:SettlementPlan=book.plan,
                  creation:HistoryPlot?=null, dateStreets:Boolean=false, cancelled:()->Boolean={false}):SettlementBoard {
            val items=book.plots + listOfNotNull(creation)
            val assets=items.map { library.resolveForBuilding(it.buildingId,it.blueprintId) }
            val grid=changes.gridPlan()
            val inputs=items.mapIndexed { i,plot ->
                val item=assets[i]
                VillageInput(plot.index, FootprintBounds(0,(item?.width?.takeIf { it>0 } ?: 13)-1,0,
                    (item?.depth?.takeIf { it>0 } ?: 13)-1))
            }
            val positions=VillageLayout.planned(inputs,grid,cancelled)
            val dates = HashMap<RoadCell,Long>()
            val roads = if (!dateStreets) VillageLayout.plannedRoads(positions,grid,cancelled) else {
                val births = items.associate { it.index to it.born }
                VillageLayout.roadNetwork(positions,grid,cancelled) { index, cell ->
                    val date = births.getValue(index)
                    if (date < (dates[cell] ?: Long.MAX_VALUE)) dates[cell] = date
                }
            }
            return SettlementBoard(book, items.mapIndexed { i,plot -> BoardPlot(plot,assets[i],positions[i]) },
                roads,changes,VillageLayout.roadJunction(positions,grid,cancelled),dates)
        }
    }
}
