package com.blockcolc.presentation

import com.blockcolc.domain.DomainDocument
import org.json.JSONObject

data class ProjectCompletion(val projectId:String,val title:String,val habit:Boolean=false){
    companion object {
        /** Same committed-event boundary as the formal completion ceremony.
         * Replayed receipts and imported finished projects do not celebrate. */
        fun from(domain:DomainDocument,events:List<String>,replayed:Boolean=false):ProjectCompletion? {
            if(replayed)return null
            val first=events.map{JSONObject(it)}.firstOrNull(::isSeal)?:return null
            return resolve(domain,first)
        }

        fun all(domain:DomainDocument,events:List<String>,replayed:Boolean=false):List<ProjectCompletion> {
            if(replayed)return emptyList()
            val sealed=events.map{JSONObject(it)}.filter(::isSeal)
            if(sealed.isEmpty())return emptyList()
            val projects=domain.focusControlJson().getJSONArray("projects")
            val byId=(0 until projects.length()).map{projects.getJSONObject(it)}.associateBy{it.getString("id")}
            return sealed.mapNotNull{ev->
                val id=ev.optString("projectId")
                val project=byId[id]?:return@mapNotNull null
                ProjectCompletion(id,project.getString("title"),ev.optString("type")=="HabitBuildingCompleted")
            }
        }

        private fun isSeal(ev:JSONObject)=
            ev.optString("type")=="ProjectSealedAsMonument"||
                ev.optString("type")=="HabitBuildingCompleted"&&ev.optString("buildingId").isNotBlank()

        private fun resolve(domain:DomainDocument,ev:JSONObject):ProjectCompletion? {
            val id=ev.optString("projectId")
            val projects=domain.focusControlJson().getJSONArray("projects")
            val project=(0 until projects.length()).map{projects.getJSONObject(it)}.firstOrNull{it.getString("id")==id}?:return null
            return ProjectCompletion(id,project.getString("title"),ev.optString("type")=="HabitBuildingCompleted")
        }
    }
}
