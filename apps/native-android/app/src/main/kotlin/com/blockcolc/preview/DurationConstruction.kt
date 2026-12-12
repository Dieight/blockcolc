package com.blockcolc.preview

import androidx.compose.runtime.compositionLocalOf
import com.blockcolc.domain.StrictJson
import com.blockcolc.presentation.WorldAssetKind
import com.blockcolc.presentation.WorldBlueprintReference
import com.blockcolc.presentation.WorldBuildingFact
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONObject
import java.util.Collections

/** A private display layer. It never enters DomainDocument, CloudWorkspace or
 * a calendar. Neither a date nor a completed focus round can be inferred here. */
internal val LocalDurationConstruction = compositionLocalOf<DurationConstruction?> { null }

data class ConstructionBalance(val roundMs:Long, val targetRounds:Int, val totalMs:Long) {
    init { require(roundMs in 60000L..10800000L && roundMs % 60000L == 0L &&
        targetRounds in 10..30 && totalMs in 1L..864000000000L) }
    val wholeRounds get() = totalMs / roundMs
    val buildings get() = wholeRounds / targetRounds
    val remainingRounds get() = wholeRounds % targetRounds
    val remainderMs get() = totalMs % roundMs
}

class DurationConstruction private constructor(
    val digest:String, val totalMs:Long, val rows:Int, val untrustedRows:Int, val untrustedMs:Long,
    balances:List<ConstructionBalance>, buildings:List<Building>
) {
    data class Building(val id:String,val blueprintId:String,val policy:Int)
    val balances:List<ConstructionBalance> = Collections.unmodifiableList(balances.toList())
    val buildings:List<Building> = Collections.unmodifiableList(buildings.toList())

    // Indices are temporary. Ordinary plots, pinned sites and future normal
    // creations remain owned by the workspace. These never become editable.
    internal fun monuments(firstIndex:Long):List<WorldBuildingFact> {
        if (firstIndex !in 0..(9_007_199_254_740_992L-buildings.size)) return emptyList()
        return buildings.mapIndexed { i,b ->
            WorldBuildingFact(b.id,TITLE,null,"monument","duration-credit",false,firstIndex+i,
                WorldBlueprintReference(b.blueprintId,WorldAssetKind.BUILTIN),
                10000,10000,emptyList(),emptyList())
        }
    }

    companion object {
        const val TITLE = "外部专注-不可追溯"
        private val hash = Regex("[0-9a-f]{64}")
        private fun JSONObject.fields(names:String) = require(keys().asSequence().toSet() == names.split(' ').toSet())
        private fun JSONObject.integer(name:String,range:LongRange):Long {
            val number = get(name) as Number
            val n = number.toLong()
            require(n in range && n.toDouble()==number.toDouble())
            return n
        }

        /** Called on a background lane, never during composition. Match the exact
         * portable snapshot before using its built-in counterpart by ID, so no
         * large media transfer or placeholder is necessary. */
        internal fun read(wire:String,account:String,epoch:String,prior:DurationSnapshot?=null):DurationSnapshot {
            val root = StrictJson.parse(wire,65536) as JSONObject
            root.fields("kind accountId epoch revision projection digest")
            require(root.get("kind")=="duration-construction-v1" && root.get("accountId")==account &&
                root.get("epoch")==epoch && epoch.isNotBlank() && account.isNotBlank())
            val revision = root.integer("revision",0L..9007199254740991L)
            val digest = root.remove("digest") as String
            require(hash.matches(digest) && StrictJson.sha(StrictJson.render(root))==digest)
            if (prior != null && prior.account==account && prior.epoch==epoch) {
                require(revision>=prior.revision)
                if (revision==prior.revision) {
                    require(digest==prior.digest)
                    return prior
                }
            }
            if (root.isNull("projection")) return DurationSnapshot(account,epoch,revision,digest,null)
            require(revision>0)
            val p = root.getJSONObject("projection")
            p.fields("traceable rows totalMs untrustedRows untrustedMs balances buildings")
            require(p.get("traceable")==false)
            val rows = p.integer("rows",1L..10000L).toInt()
            val total = p.integer("totalMs",1L..86400000L*rows)
            val untrusted = p.integer("untrustedRows",0L..rows.toLong()).toInt()
            val untrustedMs = p.integer("untrustedMs",0L..minOf(total,86400000L*untrusted))
            require((untrusted==0)==(untrustedMs==0L) && total-untrustedMs<=86400000L*(rows-untrusted))
            val rawBalances = p.getJSONArray("balances")
            require(rawBalances.length() in 1..32)
            val prices = List(rawBalances.length()) { index ->
                val b = rawBalances.getJSONObject(index)
                b.fields("roundMs targetRounds totalMs")
                ConstructionBalance(b.integer("roundMs",60000L..10800000L),
                    b.integer("targetRounds",10L..30L).toInt(),b.integer("totalMs",1L..total))
            }
            require(prices.sumOf { it.totalMs }==total &&
                prices.map { it.roundMs to it.targetRounds }.toSet().size==prices.size)
            val rawBuildings = p.getJSONArray("buildings")
            require(rawBuildings.length() in 0..128 && prices.sumOf { it.buildings }==rawBuildings.length().toLong())
            val counts = LongArray(prices.size)
            val ids = mutableSetOf<String>()
            val assets = mutableMapOf<String,String?>()
            val display = List(rawBuildings.length()) { index ->
                val row=rawBuildings.getJSONObject(index)
                row.fields("id blueprintId asset policy")
                val id=row.get("id") as String
                val blueprint=row.get("blueprintId") as String
                val policy=row.integer("policy",0L..prices.lastIndex.toLong()).toInt()
                counts[policy]++
                require(hash.matches(id) && ids.add(id))
                val asset = if (row.isNull("asset")) null else row.get("asset") as String
                require(asset==null || hash.matches(asset))
                require(!assets.containsKey(blueprint) || assets[blueprint]==asset)
                assets[blueprint]=asset
                Building("duration-credit:"+id,blueprint,policy)
            }
            require(prices.indices.all { prices[it].buildings==counts[it] })
            val catalog = BuiltinBlueprintCatalog.load()
            for ((id,asset) in assets) {
                val row = requireNotNull(catalog.find(id))
                when (row.category) {
                    "native" -> require(asset==null)
                    "supplemental" -> {
                        val portable=NativeBlueprintLibrary.importedSnapshot(catalog.content(id).json())
                        require(StrictJson.sha(StrictJson.render(portable))==asset)
                    }
                    else -> error("Unsupported construction blueprint")
                }
            }
            val result=DurationConstruction(digest,total,rows,untrusted,untrustedMs,prices,display)
            return DurationSnapshot(account,epoch,revision,digest,result)
        }
    }
}

internal data class DurationSnapshot(val account:String,val epoch:String,val revision:Long,val digest:String,val display:DurationConstruction?)
internal data class BoundConstruction(val snapshot:DurationSnapshot,val database:String,val generation:Long) {
    fun visibleFor(accountId:String?,activeDatabase:String?,activeGeneration:Long):DurationConstruction? =
        snapshot.display?.takeIf { snapshot.account==accountId && database==activeDatabase && generation==activeGeneration }
}
