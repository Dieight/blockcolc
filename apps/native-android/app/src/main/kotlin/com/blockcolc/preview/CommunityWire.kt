package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure
import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.ConstructionDay
import com.blockcolc.presentation.HistoryPlot
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import org.json.JSONObject
import java.time.LocalDate

/** Only the owner can grant a preview. Never infer it from presence or legacy fields. */
internal data class VillagePermit(val visit: Boolean, val canVisit: Boolean) {
    companion object {
        fun read(input: JSONObject) = VillagePermit(input.opt("visit") == true, input.opt("canVisit") == true)

        // Beta 1/2 servers require both flags in a per-peer write. The retired
        // flag is only sent when the owner explicitly changes this preview.
        fun update(peer: String, visit: Boolean) = JSONObject()
            .put("id", peer).put("visit", visit).put("build", false)
    }
}

internal data class DesignReceipt(
    val id:String,val title:String,val blocks:Int,val state:String,val release:String?,
)

internal object CommunityWire {
    const val byteLimit=8*1024*1024
    const val blockLimit=60000

    /** Strip sign text, local resource ID, and the source coordinate origin
     * on the device too. Only the selected model is uploaded. */
    fun submission(item:NativeBlueprintItem,credit:String):String {
        require(item.category=="user" && credit.length<=48)
        if(item.voxelCount>blockLimit)throw CloudFailure("SUBMISSION_TOO_LARGE")
        val source=checkNotNull(item.previewCanonical())
        if(source.length>byteLimit)throw CloudFailure("SUBMISSION_TOO_LARGE")
        val blueprint=JSONObject(source)
        val title=item.displayName.trim()
        if(title.isEmpty()||title.length>80)throw CloudFailure("SUBMISSION_TITLE")
        blueprint.put("id","submitted").put("title",title)
        val bounds=blueprint.getJSONObject("bounds")
        val rows=blueprint.getJSONArray("voxels")
        if(rows.length()>blockLimit)throw CloudFailure("SUBMISSION_TOO_LARGE")
        val x=bounds.getLong("minX");val y=bounds.getLong("minY");val z=bounds.getLong("minZ")
        for(i in 0 until rows.length()){
            val v=rows.getJSONObject(i)
            v.remove("sign")
            v.put("x",v.getLong("x")-x).put("y",v.getLong("y")-y).put("z",v.getLong("z")-z)
            if(!v.has("stage"))v.put("stage",when{
                v.getInt("buildOrder")<1800->"foundation"
                v.getInt("buildOrder")<3800->"frame"
                v.getInt("buildOrder")<6500->"walls"
                v.getInt("buildOrder")<8800->"roof"
                else->"details"
            })
        }
        for(axis in listOf("X","Y","Z")){
            bounds.put("max"+axis,bounds.getLong("max"+axis)-bounds.getLong("min"+axis))
            bounds.put("min"+axis,0)
        }
        val text=JSONObject().put("permission","original-apache-2.0-v1")
            .put("credit",credit.trim()).put("blueprint",blueprint).toString()
        if(text.toByteArray().size>byteLimit)throw CloudFailure("SUBMISSION_TOO_LARGE")
        return text
    }

    fun receipt(input:JSONObject)=DesignReceipt(input.getString("id"),input.getString("title"),
        input.getInt("blocks"),input.getString("state"),input.opt("release") as? String)

    fun snapshot(response:JSONObject,library:NativeBlueprintLibrary,hidden:String):SettlementHistory {
        val today=LocalDate.now().toEpochDay()
        val rows=response.getJSONArray("plots")
        val originals=library.items.filter { it.original && it.selectable }.associateBy { it.id }
        val pins=mutableMapOf<Long,PlotSite>()
        val plots=List(rows.length()){i->
            val row=rows.getJSONObject(i)
            val asset=originals[row.optString("blueprint")]
            val index=row.getLong("index")
            row.optJSONObject("site")?.let { pins[index]=PlotSite.read(it) }
            val state=ConstructionDay(today,row.getInt("progress").coerceIn(0,10000),0,emptyList(),true)
            HistoryPlot(index,"visit/$i",asset?.displayName ?: hidden,"finite",asset?.id ?: "builtin-unknown-placeholder",today,listOf(state))
        }
        return SettlementHistory(today,response.getString("environment"),SettlementPlan(sites=pins),0,plots)
    }
}
