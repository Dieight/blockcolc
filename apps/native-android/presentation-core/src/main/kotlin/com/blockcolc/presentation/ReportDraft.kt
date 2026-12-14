package com.blockcolc.presentation

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.domain.FocusReportTime
import com.blockcolc.domain.ReportedFocusTime
import com.blockcolc.storage.PlanMode
import com.blockcolc.storage.PlanPhase
import com.blockcolc.storage.RecoveryContext
import org.json.JSONArray
import org.json.JSONObject

data class ReportSession(val id:String,val durationMs:Long,val plannedMs:Long)
data class ReportTarget(val projectId:String,val projectTitle:String,val taskId:String?,val title:String,val progress:Int,val maxRounds:Int,
    val projectProgress:Int=0,val habitCycle:Int?=null,val habitCompleted:Int?=null,val habitTarget:Int?=null,val awaitingBuilding:Boolean=false)
data class ReportPool(val planId:String,val mode:PlanMode,val sessions:List<ReportSession>,val targets:List<ReportTarget>,
    val partialExtension:ReportSession?=null){
    val totalRounds get()=sessions.size
    val partialExtensionMs get()=partialExtension?.durationMs?:0L
    val totalDurationMs get()=sessions.sumOf{it.durationMs}+partialExtensionMs
    /** Sessions ordered full nominal rounds first, shortened final round(s) last. */
    val orderedSlots:List<ReportSession> get()=FocusReportTime.orderFullFirst(sessions,{it.durationMs},{it.plannedMs})
    companion object {
        fun from(domain:DomainDocument,recovery:RecoveryContext):ReportPool? {
            if(recovery.plan?.phase!=PlanPhase.REPORT)return null
            return from(domain.json(),recovery)
        }
        fun from(s:JSONObject,recovery:RecoveryContext):ReportPool? {
            val plan=recovery.plan?.takeIf{it.phase==PlanPhase.REPORT}?:return null
            fun rows(key:String)=s.getJSONArray(key).let{a->List(a.length()){a.getJSONObject(it)}}
            fun ids(x:JSONObject,key:String)=x.getJSONArray(key).let{a->List(a.length()){a.getString(it)}}
            val projects=rows("projects")
            val used=(rows("progressReports").flatMap{ids(it,"focusSessionIds")}+
                rows("habitBuildings").flatMap{ids(it,"focusSessionIds")}+
                projects.flatMap{it.optJSONObject("habit")?.let{h->ids(h,"completedFocusSessionIds")}.orEmpty()}).toSet()
            val history=rows("focusHistory")
            fun session(row:JSONObject)=ReportSession(row.getString("id"),row.getLong("actualDurationMs"),row.getLong("plannedDurationMs"))
            val sessions=history.filter{plan.completed(it.getString("id"))&&it.getString("id") !in used&&
                it.getString("status")!="interrupted"&&!it.has("settledAt")}
                .sortedWith(compareBy<JSONObject>{DomainTime.millis(it.getString("completedAt"))}.thenBy{it.getString("id")})
                .map(::session)
            val partialExtension=plan.extensionStartedAt?.let{
                val tailId=plan.extensionSessionId(plan.extensionRounds+1)
                history.firstOrNull{row->row.getString("id")==tailId&&row.getString("status")=="interrupted"&&
                    row.optString("interruptionReason")=="user-cancelled"&&!row.has("settledAt")}?.let(::session)
            }
            val targets=projects.filter{it.getString("status")!="deleted"}.flatMap{p->
                val projectId=p.getString("id");val title=p.getString("title")
                if(plan.mode==PlanMode.ROUNDS&&projectId!=plan.projectId)emptyList()
                else if(p.getString("kind")=="habit"){
                    val h=p.getJSONObject("habit")
                    val awaiting=h.getBoolean("awaitingNextBuilding")
                    if(plan.mode==PlanMode.ROUNDS)emptyList()
                    else if(awaiting)listOf(ReportTarget(projectId,title,null,title,0,0,
                        habitCycle=h.getInt("cycleNumber"),habitCompleted=0,habitTarget=h.getInt("targetRounds"),awaitingBuilding=true))
                    else listOf(ReportTarget(projectId,title,null,title,0,minOf(sessions.size,h.getInt("targetRounds")-h.getJSONArray("completedFocusSessionIds").length()),
                        habitCycle=h.getInt("cycleNumber"),habitCompleted=h.getJSONArray("completedFocusSessionIds").length(),habitTarget=h.getInt("targetRounds")))
                }else p.getJSONArray("subtasks").let{a->
                    val tasks=List(a.length()){a.getJSONObject(it)}
                    val progress=if(tasks.isEmpty())0 else tasks.sumOf{it.getLong("progressBasisPoints")}.div(tasks.size).toInt()
                    tasks.filter{if(plan.mode==PlanMode.ROUNDS)it.getString("id")==plan.subtaskId else it.getInt("progressBasisPoints")<10000}
                        .map{ReportTarget(projectId,title,it.getString("id"),it.getString("title"),it.getInt("progressBasisPoints"),sessions.size,projectProgress=progress)}
                }
            }
            return ReportPool(plan.id,plan.mode,sessions,targets,partialExtension)
        }
    }
}

data class TaskAllocation(val projectId:String,val taskId:String,val progress:Int,val rounds:Int=0)
data class HabitAllocation(val projectId:String,val rounds:Int)
data class ReportDraft(
    val planId:String,
    val tasks:List<TaskAllocation> = emptyList(),
    val habits:List<HabitAllocation> = emptyList(),
    val allocationOrder:List<String> = emptyList(),
    val nextSteps:Map<String,String> = emptyMap(),
){
    private fun JSONObject.withStep(key:String):JSONObject {
        // The domain, like JS trim, treats a pasted BOM as whitespace too.
        nextSteps[key]?.trim { it.isWhitespace() || it == '\uFEFF' }
            ?.takeIf(String::isNotEmpty)?.let { put("nextStep", it) }
        return this
    }
    val allocated get()=tasks.sumOf{it.rounds.toLong()}+habits.sumOf{it.rounds.toLong()}

    /** Updates [allocationOrder] when a target's round count changes so earlier
     * clicks always keep full integer rounds and the final click absorbs any
     * shortened round or sub-half extension tail. */
    fun withOrderAdjusted(key:String,newRounds:Int):List<String>{
        val current=allocationOrder.count{it==key}
        if(newRounds==current)return allocationOrder
        if(newRounds>current)return allocationOrder+List(newRounds-current){key}
        var toDrop=current-newRounds
        val out=ArrayList<String>(allocationOrder.size-toDrop)
        for(i in allocationOrder.indices.reversed()){
            val item=allocationOrder[i]
            if(item==key&&toDrop>0)toDrop-- else out.add(item)
        }
        out.reverse()
        return out
    }

    /** Normalized per-round recipient keys matching exact counts of [habits] & [tasks]. */
    fun resolvedOrder():List<String>{
        val remaining=linkedMapOf<String,Int>()
        for(h in habits)remaining["habit:${h.projectId}"]=h.rounds
        for(t in tasks)if(t.rounds>0)remaining["task:${t.taskId}"]=t.rounds
        val out=ArrayList<String>(allocated.toInt())
        for(key in allocationOrder){
            val left=remaining[key]?:0
            if(left>0){out.add(key);remaining[key]=left-1}
        }
        for((key,left) in remaining)repeat(left){out.add(key)}
        return out
    }

    fun validate(pool:ReportPool){
        require(pool.planId==planId&&pool.totalRounds>0){"This report is no longer pending"}
        require(tasks.map{it.taskId}.distinct().size==tasks.size&&habits.map{it.projectId}.distinct().size==habits.size){"Duplicate allocation"}
        require(tasks.all{it.rounds>=0}&&habits.all{it.rounds>0})
        require(allocated<=pool.totalRounds){"Too many allocated rounds"}
        for(task in tasks){
            val target=pool.targets.find{it.projectId==task.projectId&&it.taskId==task.taskId}?:error("Task is no longer available")
            require(task.progress in target.progress..10000&&task.rounds<=target.maxRounds){"Invalid task progress or rounds"}
            require(task.rounds>0||task.progress==target.progress){"Advancing progress requires an explicit round"}
        }
        for(habit in habits){
            val target=pool.targets.find{it.projectId==habit.projectId&&it.taskId==null&&!it.awaitingBuilding}?:error("Habit is no longer available")
            require(habit.rounds<=target.maxRounds){"The habit building cannot receive these rounds"}
        }
        if(pool.mode==PlanMode.ROUNDS){
            require(tasks.size==1&&tasks.single().rounds==pool.totalRounds&&habits.isEmpty()){"An ordinary report belongs to its pending subtask"}
        }
    }
    /** Builds a partial settlement command for finishing a single habit building
     * mid-report so the user can pick its next blueprint and continue allocating
     * the remaining rounds in the same report session. */
    fun partialHabitCommand(pool:ReportPool,habitProjectId:String,rounds:Int):JSONObject{
        require(pool.planId==planId&&pool.mode!=PlanMode.ROUNDS){"Partial habit settlement requires unified report"}
        val target=pool.targets.find{it.projectId==habitProjectId&&it.taskId==null&&!it.awaitingBuilding}?:error("Habit is no longer available")
        require(rounds in 1..target.maxRounds&&rounds<pool.totalRounds){"Partial settlement requires remaining rounds"}
        val picked=pool.orderedSlots.take(rounds)
        return DomainEngine.command(
            "ReportMarathonFocus",
            "focusSessionIds" to JSONArray(picked.map{it.id}),
            "entries" to JSONArray(),
            "habitAllocations" to JSONArray().put(JSONObject().put("projectId",habitProjectId).put("rounds",rounds).withStep("habit:$habitProjectId")),
        )
    }
    /** Rebuilt against saved state immediately before submit; caller supplies
     * fresh report IDs. No shared/guessed attribution or optimistic progress. */
    fun command(pool:ReportPool,newId:()->String):JSONObject {
        validate(pool)
        if(pool.mode==PlanMode.ROUNDS){val t=tasks.single();return DomainEngine.command("ReportSubtaskProgress","reportId" to newId(),
            "subtaskId" to t.taskId,"focusSessionIds" to JSONArray(pool.sessions.map{it.id}),"progressBasisPoints" to t.progress)
            .withStep("task:${t.taskId}").also{command->pool.partialExtension?.let{command.put("partialExtensionSessionId",it.id)}}}
        val entries=JSONArray(tasks.filter{it.rounds>0}.map{t->JSONObject().put("reportId",newId()).put("projectId",t.projectId)
            .put("subtaskId",t.taskId).put("progressBasisPoints",t.progress).put("rounds",t.rounds).withStep("task:${t.taskId}")})
        val habitEntries=JSONArray(habits.map{JSONObject().put("projectId",it.projectId).put("rounds",it.rounds).withStep("habit:${it.projectId}")})
        val order=resolvedOrder()
        return DomainEngine.command("ReportMarathonFocus","focusSessionIds" to JSONArray(pool.sessions.map{it.id}),"entries" to entries,"habitAllocations" to habitEntries)
            .also{command->
                if(order.isNotEmpty())command.put("allocationOrder",JSONArray(order))
                if(allocated==pool.totalRounds.toLong())pool.partialExtension?.let{command.put("partialExtensionSessionId",it.id)}
            }
    }
    fun assignedDurations(pool:ReportPool):Map<String,Long>{
        validate(pool)
        val slots=pool.orderedSlots
        val order=resolvedOrder()
        val assignedIds=slots.take(order.size).map{it.id}
        val reported=pool.sessions.map{ReportedFocusTime(it.id,it.durationMs,it.plannedMs,interrupted=false)}+
            listOfNotNull(pool.partialExtension?.let{ReportedFocusTime(it.id,it.durationMs,it.plannedMs,interrupted=true)})
        val durations=FocusReportTime.distribute(reported,assignedIds)
        val result=linkedMapOf<String,Long>()
        order.forEachIndexed{index,key->
            val session=slots[index]
            result[key]=(result[key]?:0L)+(durations[session.id]?:session.durationMs)
        }
        return result
    }
}
