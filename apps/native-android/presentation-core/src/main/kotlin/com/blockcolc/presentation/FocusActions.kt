package com.blockcolc.presentation

import com.blockcolc.domain.DomainEngine
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.focus.FocusFailure
import com.blockcolc.focus.Operation
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** UI intent boundary shared by Android and host integration tests. The host
 * serializes calls on its IO actor; drafts do not own a second timer/state. */
class FocusActions(private val coordinator:FocusCoordinator,private val preferences:PreferencesController){
    private fun generatedId(key:String)=UUID.nameUUIDFromBytes("blockcolc/focus/$key".toByteArray(Charsets.UTF_8)).toString()
    fun confirm(requestId:String,draft:FocusDraft,now:Long)=confirm(requestId,generatedId("plan/$requestId"),draft,now)
    fun confirm(requestId:String,planId:String,draft:FocusDraft,now:Long)=
        plan(requestId,planId,draft,now,replace=null,start=false)
    fun start(requestId:String,now:Long,backgroundReason:String?=null)=
        coordinator.startFromUi(requestId,now,backgroundReason){preferences.load().value.autoContinueFocus}
    fun begin(requestId:String,draft:FocusDraft,now:Long,backgroundReason:String?=null)=
        begin(requestId,generatedId("plan/$requestId"),draft,now,backgroundReason)
    fun begin(requestId:String,planId:String,draft:FocusDraft,now:Long,backgroundReason:String?=null)=
        plan(requestId,planId,draft,now,draft.replacingUnstartedPlanId,true,backgroundReason)
    fun amend(requestId:String,expectedPlanId:String,draft:FocusDraft,now:Long)=
        amend(requestId,expectedPlanId,generatedId("plan/$requestId"),draft,now)
    fun amend(requestId:String,expectedPlanId:String,planId:String,draft:FocusDraft,now:Long)=
        plan(requestId,planId,draft,now,expectedPlanId,false)

    fun replayBegin(requestId:String,draft:FocusDraft)=
        coordinator.replayPlanDraft(requestId,planInput(generatedId("plan/$requestId"),draft),draft.replacingUnstartedPlanId,true)
    private fun planInput(planId:String,draft:FocusDraft):JSONObject{
        val input=DomainEngine.command("plan-draft","planId" to planId,"project" to draft.projectId,"task" to draft.subtaskId,
            "mode" to draft.mode.name,"draftReplaces" to draft.replacingUnstartedPlanId)
        when(val schedule=draft.schedule){
            is DraftSchedule.Rounds->input.put("rounds",schedule.count)
            is DraftSchedule.EndAt->input.put("endAt",schedule.epochMs)
        }
        return input
    }
    private fun plan(requestId:String,planId:String,draft:FocusDraft,now:Long,replace:String?,start:Boolean,backgroundReason:String?=null):Operation{
        return coordinator.submitPlanDraft(requestId,planInput(planId,draft),replace,start,now,backgroundReason){doc,recovery->
            val pref=preferences.load().value
            draft.prepare(planId,doc,recovery,pref,now) to pref.autoContinueFocus
        }
    }

    fun report(requestId:String,draft:ReportDraft,now:Long,newId:(()->String)?=null):Operation{
        val input=DomainEngine.command("report-draft","plan" to draft.planId,
            "tasks" to JSONArray(draft.tasks.map{JSONObject().put("project",it.projectId).put("task",it.taskId).put("progress",it.progress).put("rounds",it.rounds)}),
            "habits" to JSONArray(draft.habits.map{JSONObject().put("project",it.projectId).put("rounds",it.rounds)}),"order" to JSONArray(draft.allocationOrder))
        if(draft.nextSteps.isNotEmpty()) input.put("nextSteps",JSONObject(draft.nextSteps))
        return coordinator.submitReportDraft(requestId,input,now){doc,recovery->
            val pool=ReportPool.from(doc,recovery)?:throw FocusFailure("PLAN_NOT_REPORTING")
            var i=0
            draft.command(pool,newId?:{generatedId("report/$requestId/${i++}")})
        }
    }
    fun reportPartialHabit(requestId:String,planId:String,habitProjectId:String,rounds:Int,now:Long,nextStep:String=""):Operation{
        val input=DomainEngine.command("report-partial-habit","plan" to planId,"project" to habitProjectId,"rounds" to rounds)
        if(nextStep.isNotBlank()) input.put("nextStep",nextStep)
        return coordinator.submitReportDraft(requestId,input,now){doc,recovery->
            val pool=ReportPool.from(doc,recovery)?:throw FocusFailure("PLAN_NOT_REPORTING")
            ReportDraft(planId, nextSteps=mapOf("habit:$habitProjectId" to nextStep)).partialHabitCommand(pool,habitProjectId,rounds)
        }
    }
}
