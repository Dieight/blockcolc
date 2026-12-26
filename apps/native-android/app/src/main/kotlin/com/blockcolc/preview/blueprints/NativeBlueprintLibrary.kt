package com.blockcolc.preview.blueprints

import com.blockcolc.domain.DomainDocument
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONObject
import java.util.Collections

data class NativeBlueprintSection(
    val key: String,
    val label: String,
    val items: List<NativeBlueprintItem>,
    val defaultExpanded: Boolean = false,
    val collections: List<NativeBlueprintSection> = emptyList(),
)

private val originalBlueprintCollections = listOf(
    "founding" to "村史第一卷",
    "bottle" to "微缩瓶景",
    "redrock" to "赤岩绿洲",
    "snowline" to "霜岭山站",
    "tidal" to "潮汐港",
    "woodland" to "林间工艺村",
    "friends" to "Dieight和他的朋友们的神秘建筑",
    "hakimi-catcafe" to "哈基米的猫爪小馆",
    "hakimi-astral" to "暮云星廊",
    "hakimi-bamboo" to "青瓦竹院",
    "atlas-huizhou" to "徽州雨巷",
    "atlas-vermilion" to "朱阙秋声",
    "atlas-lotus" to "莲灯水市",
    "atlas-cobalt" to "钴蓝海阶",
    "atlas-silk" to "琉彩商道",
    "atlas-sunhigh" to "赤日高原",
    "atlas-marble" to "白石旧都",
    "atlas-whale" to "鲸骨海岬",
    "atlas-tulip" to "郁金运河",
    "atlas-hazel" to "榛果小镇",
    "atlas-iris" to "鸢尾王庭",
    "atlas-brass" to "黄铜制造局",
    "atlas-express" to "远方专列",
    "atlas-metro" to "不夜都会",
    "atlas-sunset" to "日落公路",
    "atlas-concrete" to "清水与松",
    "atlas-whitesail" to "白帆未来港",
    "atlas-starclub" to "午夜星社",
    "atlas-mycelium" to "伞下微光",
    "atlas-baroque" to "糖霜巴洛克",
    "atlas-elftree" to "精灵树庭",
    "atlas-crystal" to "地底晶脉",
    "atlas-skycraft" to "浮空工坊",
    "atlas-abyss" to "深海科考",
    "atlas-lunar" to "月面前哨",
    "atlas-origami" to "折纸动物馆",
    "atlas-stationery" to "巨人文具铺",
    "atlas-fairground" to "汽笛游园会",
    "atlas-seashell" to "贝壳王国",
    "atlas-neonport" to "霓虹夜埠",
)

private fun originalBlueprintCollection(id: String): String = when {
    !id.startsWith("builtin-local-") || id.startsWith("builtin-local-founding-") -> "founding"
    id.startsWith("builtin-local-bottle-") -> "bottle"
    id.startsWith("builtin-local-redrock-oasis-") -> "redrock"
    id.startsWith("builtin-local-snowline-") -> "snowline"
    id.startsWith("builtin-local-tidal-harbor-") -> "tidal"
    id.startsWith("builtin-local-woodland-craft-") -> "woodland"
    id.startsWith("builtin-local-hakimi-catcafe-") -> "hakimi-catcafe"
    id.startsWith("builtin-local-hakimi-astral-") -> "hakimi-astral"
    id.startsWith("builtin-local-hakimi-bamboo-") -> "hakimi-bamboo"
    id.startsWith("builtin-local-atlas-") -> "atlas-" + id.removePrefix("builtin-local-atlas-").substringBefore('-')
    else -> "friends"
}

data class NativeBlueprintItem(val id:String,val displayName:String,val description:String,val category:String,
    val localized:Boolean=false,val locked:Boolean=false,val canonical:String?=null,val voxelCount:Int=0,
    val width:Int=0,val depth:Int=0,val height:Int=0,val complexity:String="simple",val content:NativeBlueprintContent?=null) {
    val original get() = category == "native" || category == "supplemental"
    val selectable get() = (original || category == "user") && !locked
    fun previewCanonical():String?=if(locked)null else canonical?:content?.read()
}

/** Library rows keep metadata until an actual preview/selection needs geometry.
 * The source is an immutable committed document, never a borrowed JSON tree. */
class NativeBlueprintContent(private val document:DomainDocument,private val section:String,private val id:String) {
    private val sliceLength=document.blueprintSliceLength(section,id)
    private val value=lazy{
        checkNotNull(document.blueprintCanonical(section,id))
    }
    val materialized get()=value.isInitialized()
    fun read():String=value.value
    override fun equals(other:Any?)=other is NativeBlueprintContent&&section==other.section&&id==other.id&&sliceLength==other.sliceLength&&document.matchesBlueprint(section,id,other.document)
    override fun hashCode()=31*(31*sliceLength+section.hashCode())+id.hashCode()
}
data class NativeBlueprintLibrary(
    val items:List<NativeBlueprintItem> = emptyList(),
    val monumentPreviews:Map<String,NativeBlueprintItem> = emptyMap(),
    val ownedCounts:Map<String,Int> = emptyMap(),
    val inProgressCounts:Map<String,Int> = emptyMap(),
    val lastUsedBlueprintId:String? = null,
) {
    val buildingCount get()=items.count{it.category=="user"}
    fun ownedCount(blueprintId:String):Int = ownedCounts[blueprintId] ?: 0
    fun inProgressCount(blueprintId:String):Int = inProgressCounts[blueprintId] ?: 0
    private fun originalSection(defaultExpanded: Boolean): NativeBlueprintSection {
        val originals = items.filter { it.original && it.selectable }
        val byCollection = originals.groupBy { originalBlueprintCollection(it.id) }
        val collections = originalBlueprintCollections.mapNotNull { (key, label) ->
            byCollection[key]?.let { NativeBlueprintSection("native/$key", label, it) }
        }
        return NativeBlueprintSection("native", "原生蓝图", originals, defaultExpanded, collections)
    }

    fun selectableSections(): List<NativeBlueprintSection> = listOf(
        originalSection(defaultExpanded = true),
        NativeBlueprintSection("user", "自添加图纸", items.filter { it.category == "user" && it.selectable }),
    )

    fun librarySections(): List<NativeBlueprintSection> = listOf(
        originalSection(defaultExpanded = false),
        NativeBlueprintSection("user", "自添加图纸", items.filter { it.category == "user" }),
        NativeBlueprintSection("daily", "每日奖励", items.filter { it.category == "daily" }),
        NativeBlueprintSection("holiday", "节日奖励", items.filter { it.category == "holiday" }),
        NativeBlueprintSection("birthday", "生日礼物", items.filter { it.category == "birthday" }),
    )

    fun resolveForBuilding(buildingId:String,blueprintId:String?):NativeBlueprintItem? =
        monumentPreviews[buildingId]?:blueprintId?.let{id->items.firstOrNull{it.id==id&&!it.locked}}
    companion object {
        const val DEFAULT_PROJECT_BLUEPRINT_ID = "builtin-local-bottle-sakura-pond"
        const val MAX_BUILDINGS=com.blockcolc.domain.MAX_BUILDING_BLUEPRINTS
        /** A read-only view of committed facts. Locked rewards expose neither
         * their actual name nor their geometry to the UI preview path. */
        fun from(document:DomainDocument,catalog:BuiltinBlueprintCatalog):NativeBlueprintLibrary = from(document.projectionJson(),catalog,document)
        fun from(state:JSONObject,catalog:BuiltinBlueprintCatalog,committed:DomainDocument?=null):NativeBlueprintLibrary {
            fun rows(key:String)=state.getJSONArray(key).let{a->List(a.length()){a.getJSONObject(it)}}
            fun voxelCount(body:JSONObject)=if(committed==null)body.getJSONArray("voxels").length()else body.optJSONArray("voxels")?.length()?:body.getInt("voxelCount")
            val unlocked=rows("holidayRewards").map{it.getString("holidayId")}.toSet()
            val birthday=rows("birthdayRewards").isNotEmpty()
            val dailyIds=rows("decorationBlueprintResources").map{it.getString("id")}.toSet()
            val result=catalog.entries.filter{it.category in setOf("native","supplemental","holiday","birthday")||it.category=="daily"&&it.id !in dailyIds}.map{e->
                val holidayId=e.holidayId
                val locked=e.category=="holiday"&&(holidayId==null||holidayId !in unlocked)||e.category=="birthday"&&!birthday
                NativeBlueprintItem(e.id,if(locked)"???" else e.displayName,
                    if(locked&&e.category=="holiday")"在对应节日完成一轮专注后会发现它" else e.description,e.category,true,locked,voxelCount=if(locked)0 else e.voxelCount,
                    width=if(locked)0 else (e.bounds.maxX-e.bounds.minX+1).toInt(),depth=if(locked)0 else (e.bounds.maxZ-e.bounds.minZ+1).toInt(),height=if(locked)0 else (e.bounds.maxY-e.bounds.minY+1).toInt(),complexity=e.complexity)
            }.toMutableList()
            result+=rows("buildingBlueprintResources").map{r->val b=r.getJSONObject("blueprint");val box=b.getJSONObject("bounds");val count=voxelCount(b)
                NativeBlueprintItem(r.getString("id"),r.getString("displayName"),"本机导入的建筑图纸","user",canonical=if(committed==null)b.toString()else null,voxelCount=count,
                    width=(box.getLong("maxX")-box.getLong("minX")+1).toInt(),depth=(box.getLong("maxZ")-box.getLong("minZ")+1).toInt(),height=(box.getLong("maxY")-box.getLong("minY")+1).toInt(),
                    complexity=if(count<1000)"simple"else if(count<4000)"moderate"else "detailed",content=committed?.let{NativeBlueprintContent(it,"buildingBlueprintResources",r.getString("id"))})}
            result+=rows("decorationBlueprintResources").map{r->val b=r.getJSONObject("blueprint");val e=catalog.find(r.getString("id"))
                NativeBlueprintItem(r.getString("id"),e?.displayName?:b.getString("title"),e?.description?:"完成每日目标可获得","daily",e!=null,canonical=if(committed==null)b.toString()else null,voxelCount=voxelCount(b),content=committed?.let{NativeBlueprintContent(it,"decorationBlueprintResources",r.getString("id"))})}
            val previews=LinkedHashMap<String,NativeBlueprintItem>()
            fun registerEmbedded(section:String,row:JSONObject){
                if(row.isNull("importedBlueprint"))return
                val ownerId=row.getString("id")
                val b=row.getJSONObject("importedBlueprint");val box=b.getJSONObject("bounds");val count=voxelCount(b)
                val blueprintId=row.getString("blueprintId")
                val entry=catalog.find(blueprintId)
                previews[ownerId]=NativeBlueprintItem(
                    id=blueprintId,
                    displayName=entry?.displayName?:b.optString("title",blueprintId),
                    description=entry?.description?:"纪念建筑图纸",
                    category=entry?.category?:"user",
                    localized=entry!=null,
                    canonical=if(committed==null)b.toString()else null,
                    voxelCount=count,
                    width=(box.getLong("maxX")-box.getLong("minX")+1).toInt(),
                    depth=(box.getLong("maxZ")-box.getLong("minZ")+1).toInt(),
                    height=(box.getLong("maxY")-box.getLong("minY")+1).toInt(),
                    complexity=if(count<1000)"simple"else if(count<4000)"moderate"else "detailed",
                    content=committed?.let{NativeBlueprintContent(it,section,ownerId)},
                )
            }
            val selectableIds=result.asSequence().filter{it.selectable}.map{it.id}.toSet()
            val owned=HashMap<String,Int>()
            val inProgress=HashMap<String,Int>()
            val latestHabitCompleted=HashMap<String,String>()
            var latestAt=""
            var latestBlueprint:String?=null
            fun noteLatest(at:String,bpId:String){
                if(bpId in selectableIds && at>=latestAt){latestAt=at;latestBlueprint=bpId}
            }
            for(habit in rows("habitBuildings")){
                if(habit.optBoolean("deleted",false))continue
                registerEmbedded("habitBuildings",habit)
                val bpId=habit.getString("blueprintId")
                owned[bpId]=(owned[bpId]?:0)+1
                val completedAt=habit.optString("completedAt","")
                val pid=habit.optString("habitProjectId","")
                if(pid.isNotBlank() && completedAt>(latestHabitCompleted[pid]?:""))latestHabitCompleted[pid]=completedAt
                noteLatest(completedAt,bpId)
            }
            for(project in rows("projects"))if(project.getString("status")!="deleted"){
                registerEmbedded("projects",project)
                val bpId=project.getString("blueprintId")
                val awaiting=project.getString("kind")=="habit"&&project.optJSONObject("habit")?.optBoolean("awaitingNextBuilding")==true
                if(!awaiting){
                    owned[bpId]=(owned[bpId]?:0)+1
                    if(project.getString("status")!="monument")inProgress[bpId]=(inProgress[bpId]?:0)+1
                }
                val pid=project.optString("id","")
                val createdAt=project.optString("createdAt","")
                // Active cycle-2+ habit selections don't overwrite project.createdAt, so beat their prior cycle's completedAt.
                val effectiveAt=if(!awaiting && pid in latestHabitCompleted) maxOf(createdAt,latestHabitCompleted.getValue(pid)+"~") else createdAt
                noteLatest(effectiveAt,bpId)
            }
            return NativeBlueprintLibrary(
                Collections.unmodifiableList(result),
                Collections.unmodifiableMap(previews),
                Collections.unmodifiableMap(owned),
                Collections.unmodifiableMap(inProgress),
                latestBlueprint,
            )
        }
        fun importedSnapshot(raw:JSONObject):JSONObject {
            val voxels=raw.getJSONArray("voxels")
            for(i in 0 until voxels.length()){val v=voxels.getJSONObject(i);val order=v.getInt("buildOrder")
                v.put("stage",when{order<1800->"foundation";order<3800->"frame";order<6500->"walls";order<8800->"roof";else->"details"})}
            return raw
        }
    }
}
