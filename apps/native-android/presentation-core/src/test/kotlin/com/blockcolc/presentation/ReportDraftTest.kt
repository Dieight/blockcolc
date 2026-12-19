package com.blockcolc.presentation

import com.blockcolc.domain.*
import com.blockcolc.focus.FocusProjection
import com.blockcolc.storage.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReportDraftTest {
    private val now=DomainTime.millis("2026-10-24T08:00:00.000Z")
    private fun state():Pair<DomainDocument,RecoveryContext>{
        var doc=DomainEngine.initial();var at=now
        fun run(cmd:JSONObject){val result=DomainEngine.execute(doc,cmd,at);check(result.ok){result.error?:"Failed"};doc=result.state}
        for((p,t) in listOf("first" to "one","second" to "two"))run(DomainEngine.command("CreateProject","projectId" to p,"title" to p,"blueprintId" to "cottage","subtasks" to JSONArray().put(JSONObject().put("id",t).put("title",t))))
        run(DomainEngine.command("CreateHabitProject","projectId" to "habit","title" to "Walk","blueprintId" to "cottage","targetRounds" to 10))
        run(DomainEngine.command("SwitchActiveProject","projectId" to "first"))
        for((index,ms) in listOf(60000L,90000L,120000L).withIndex()){
            run(DomainEngine.command("StartFocus","sessionId" to "f$index","projectId" to "first","subtaskId" to null,"plannedDurationMs" to ms,"marathon" to true,"deferredSettlement" to true))
            at+=ms;run(DomainEngine.command("CompleteFocus"))
        }
        return doc to RecoveryContext(SavedPlan("plan","first",null,PlanMode.MINIMAL,3,listOf("f0","f1","f2"),PlanPhase.REPORT,120000,0))
    }
    @Test fun pastedBomIsNotARequiredNoteOrAnInvalidReport() {
        val (doc, recovery) = state()
        val pool = ReportPool.from(doc, recovery)!!
        val blank = "\uFEFF\u00a0 \u3000\uFEFF"
        val draft = ReportDraft("plan", listOf(TaskAllocation("second", "two", 0, 1)),
            listOf(HabitAllocation("habit", 1)), nextSteps = mapOf(
                "task:two" to "${blank}继续练习$blank", "habit:habit" to blank))
        val command = draft.command(pool) { "report" }
        assertEquals("继续练习", command.getJSONArray("entries").getJSONObject(0).getString("nextStep"))
        assertFalse(command.getJSONArray("habitAllocations").getJSONObject(0).has("nextStep"))
        val partial = draft.partialHabitCommand(pool, "habit", 1)
        assertFalse(partial.getJSONArray("habitAllocations").getJSONObject(0).has("nextStep"))
        val result = DomainEngine.execute(doc, command, now + 400000)
        assertTrue(result.error, result.ok)
    }
    @Test fun partiallyAllocatedReportAssignsFullRoundsFirstAndLeavesUnassignedShortRoundsUnknown(){
        val(doc,recovery)=state();val pool=ReportPool.from(doc,recovery)!!
        // Pool has f0=60s, f1=90s, f2=120s (nominal 120s). Ordered slots: [f2=120s, f0=60s, f1=90s].
        val draft=ReportDraft("plan",listOf(TaskAllocation("second","two",0,1)),listOf(HabitAllocation("habit",1)),
            allocationOrder=listOf("task:two","habit:habit"))
        assertEquals(mapOf("task:two" to 120000L,"habit:habit" to 60000L),draft.assignedDurations(pool))
        val result=DomainEngine.execute(doc,draft.command(pool){"report"},now+400000)
        assertTrue(result.error,result.ok)
        val a=FocusProjection.reportedAttribution(result.state).getJSONArray("sessions")
        val byId=(0 until a.length()).map{a.getJSONObject(it)}.associateBy{it.getString("sessionId")}
        // f2 (120s) -> task:two, f0 (60s) -> habit, f1 (90s) -> unallocated (never swept into allocated rounds!)
        assertEquals("two",byId.getValue("f2").getString("subtaskId"))
        assertEquals(120000L,FocusProjection.reportedDuration(byId.getValue("f2")))
        assertEquals("habit-project",byId.getValue("f0").getString("kind"))
        assertEquals(60000L,FocusProjection.reportedDuration(byId.getValue("f0")))
        assertEquals("unallocated",byId.getValue("f1").getString("kind"))
        assertEquals(90000L,FocusProjection.reportedDuration(byId.getValue("f1")))
        assertTrue(ReportPool.from(result.state,recovery)!!.sessions.isEmpty())
    }
    @Test fun oneFullAndOneShortRoundNeverStealsUnallocatedShortRoundAndMatchesTodayTimeline(){
        var doc=DomainEngine.initial("UTC");var at=now
        fun run(cmd:JSONObject){val r=DomainEngine.execute(doc,cmd,at);check(r.ok){r.error!!};doc=r.state}
        run(DomainEngine.command("CreateHabitProject","projectId" to "habit","title" to "阅读","blueprintId" to "cottage","targetRounds" to 10))
        // Pre-fill 9 completed sessions so only 1 round remains on this habit building
        for(i in 0 until 9){
            run(DomainEngine.command("StartFocus","sessionId" to "pre$i","projectId" to "habit","subtaskId" to null,"plannedDurationMs" to 3600000L))
            at+=3600000L;run(DomainEngine.command("CompleteFocus"))
        }
        // New day: 1 full 1.0H round + 1 shortened 0.9H round (54 min)
        val dayAt=DomainTime.millis("2026-10-25T08:00:00.000Z")
        at=dayAt
        run(DomainEngine.command("StartFocus","sessionId" to "r1","projectId" to "habit","subtaskId" to null,"plannedDurationMs" to 3600000L,"marathon" to true,"deferredSettlement" to true))
        at+=3600000L;run(DomainEngine.command("CompleteFocus"))
        run(DomainEngine.command("StartFocus","sessionId" to "r2","projectId" to "habit","subtaskId" to null,"plannedDurationMs" to 3240000L,"marathon" to true,"deferredSettlement" to true))
        at+=3240000L;run(DomainEngine.command("CompleteFocus"))
        val recovery=RecoveryContext(SavedPlan("p-repro","habit",null,PlanMode.MINIMAL,2,listOf("r1","r2"),PlanPhase.REPORT,3600000L,0))
        val pool=ReportPool.from(doc,recovery)!!
        val draft=ReportDraft("p-repro",habits=listOf(HabitAllocation("habit",1)),allocationOrder=listOf("habit:habit"))
        // Preview must show exactly 1.0H (3600s), NOT 1.9H!
        assertEquals(mapOf("habit:habit" to 3600000L),draft.assignedDurations(pool))
        val settled=DomainEngine.execute(doc,draft.command(pool){"rep"},at+1000)
        assertTrue(settled.error,settled.ok)
        val ws=WorkspaceProjection.from(settled.state,at+1000)
        val day=ws.days.first{it.date=="2026-10-25"}
        val normalHabit=day.targets.filter{!it.unknown}.sumOf{it.durationMs}
        val normalUnknown=day.targets.filter{it.unknown}.sumOf{it.durationMs}
        val minimal=ws.todayTimeline!!
        val minHabit=minimal.series.filter{!it.unallocated}.sumOf{it.totalMs}
        val minUnknown=minimal.series.filter{it.unallocated}.sumOf{it.totalMs}
        assertEquals(3600000L,normalHabit);assertEquals(3240000L,normalUnknown)
        assertEquals(normalHabit,minHabit);assertEquals(normalUnknown,minUnknown)
    }
    @Test fun partialExtensionTailAttachesOnlyToTheFinalAllocatedRound(){
        var doc=DomainEngine.initial("UTC");var at=DomainTime.millis("2026-10-25T08:00:00.000Z")
        fun run(cmd:JSONObject){val r=DomainEngine.execute(doc,cmd,at);check(r.ok){r.error!!};doc=r.state}
        run(DomainEngine.command("CreateProject","projectId" to "first","title" to "First","blueprintId" to "cottage","subtasks" to JSONArray()
            .put(JSONObject().put("id","a").put("title","A")).put(JSONObject().put("id","b").put("title","B"))))
        for(i in 0..1){
            run(DomainEngine.command("StartFocus","sessionId" to "s$i","projectId" to "first","subtaskId" to null,"plannedDurationMs" to 600000L,"marathon" to true,"deferredSettlement" to true))
            at+=600000L;run(DomainEngine.command("CompleteFocus"))
        }
        val plan=SavedPlan("p-ext","first",null,PlanMode.MINIMAL,2,listOf("s0","s1"),PlanPhase.REPORT,600000L,0,extendAfterPlan=true,extensionStartedAt=DomainTime.format(at),extensionRounds=0)
        val tailId=plan.extensionSessionId(1)
        run(DomainEngine.command("StartFocus","sessionId" to tailId,"projectId" to "first","subtaskId" to null,"plannedDurationMs" to 600000L,"marathon" to true,"deferredSettlement" to true))
        at+=180000L // 3 min (< 5 min half round) -> sub-half interrupted tail
        run(DomainEngine.command("FinishExtendedRound"))
        val pool=ReportPool.from(doc,RecoveryContext(plan))!!
        // Allocating only 1 of 2 rounds gives exact integer 10 min (no tail added yet!)
        val one=ReportDraft("p-ext",listOf(TaskAllocation("first","b",0,1)),allocationOrder=listOf("task:b"))
        assertEquals(mapOf("task:b" to 600000L),one.assignedDurations(pool))
        assertFalse(one.command(pool){"r1"}.has("partialExtensionSessionId"))
        // Allocating 2 of 2 rounds attaches the 3 min tail ONLY to the last clicked target (task:a)!
        val both=ReportDraft("p-ext",listOf(TaskAllocation("first","a",0,1),TaskAllocation("first","b",0,1)),allocationOrder=listOf("task:b","task:a"))
        assertEquals(mapOf("task:b" to 600000L,"task:a" to 780000L),both.assignedDurations(pool))
        var n=0
        val saved=DomainEngine.execute(doc,both.command(pool){"r${++n}"},at+1000)
        assertTrue(saved.error,saved.ok)
        val ws=WorkspaceProjection.from(saved.state,at+1000)
        val day=ws.days.first{it.date=="2026-10-25"}
        assertEquals(600000L,day.targets.first{it.taskId=="b"}.durationMs)
        assertEquals(780000L,day.targets.first{it.taskId=="a"}.durationMs)
        assertEquals(600000L,ws.todayTimeline!!.series.first{it.title.endsWith("B")}.totalMs)
        assertEquals(780000L,ws.todayTimeline!!.series.first{it.title.endsWith("A")}.totalMs)
    }
    @Test fun partialHabitSettlementAndNonActiveNextBlueprintAllowContinuingSameReport(){
        var doc=DomainEngine.initial("UTC");var at=now
        fun run(cmd:JSONObject){val r=DomainEngine.execute(doc,cmd,at);check(r.ok){r.error!!};doc=r.state}
        run(DomainEngine.command("CreateProject","projectId" to "host","title" to "Host","blueprintId" to "cottage","subtasks" to JSONArray().put(JSONObject().put("id","t1").put("title","T1"))))
        run(DomainEngine.command("CreateHabitProject","projectId" to "habit","title" to "Walk","blueprintId" to "cottage","targetRounds" to 10))
        for(i in 0 until 9){
            run(DomainEngine.command("StartFocus","sessionId" to "h$i","projectId" to "habit","subtaskId" to null,"plannedDurationMs" to 600000L))
            at+=600000L;run(DomainEngine.command("CompleteFocus"))
        }
        // Switch active project away from habit to test non-active SelectNextHabitBuilding!
        run(DomainEngine.command("SwitchActiveProject","projectId" to "host"))
        run(DomainEngine.command("StartFocus","sessionId" to "m1","projectId" to "host","subtaskId" to null,"plannedDurationMs" to 600000L,"marathon" to true,"deferredSettlement" to true))
        at+=600000L;run(DomainEngine.command("CompleteFocus"))
        run(DomainEngine.command("StartFocus","sessionId" to "m2","projectId" to "host","subtaskId" to null,"plannedDurationMs" to 420000L,"marathon" to true,"deferredSettlement" to true))
        at+=420000L;run(DomainEngine.command("CompleteFocus"))
        val recovery=RecoveryContext(SavedPlan("pm","host",null,PlanMode.MINIMAL,2,listOf("m1","m2"),PlanPhase.REPORT,600000L,0))
        val pool1=ReportPool.from(doc,recovery)!!
        val partial=ReportDraft("pm").partialHabitCommand(pool1,"habit",1)
        val afterPartial=DomainEngine.execute(doc,partial,at+1000)
        assertTrue(afterPartial.error,afterPartial.ok)
        val pool2=ReportPool.from(afterPartial.state,recovery)!!
        assertEquals(listOf("m2"),pool2.sessions.map{it.id})
        assertTrue(pool2.targets.single{it.projectId=="habit"}.awaitingBuilding)
        // Pick next blueprint for non-active habit while report is still open!
        val selectCmd=WorkspaceCommands.encode(WorkspaceMutation.NextHabitBuilding("habit","tower",10)).command
        val afterSelect=DomainEngine.execute(afterPartial.state,selectCmd,at+2000)
        assertTrue(afterSelect.error,afterSelect.ok)
        val pool3=ReportPool.from(afterSelect.state,recovery)!!
        val habitTarget=pool3.targets.single{it.projectId=="habit"}
        assertFalse(habitTarget.awaitingBuilding)
        assertEquals(1,habitTarget.maxRounds)
        val finalDraft=ReportDraft("pm",habits=listOf(HabitAllocation("habit",1)),allocationOrder=listOf("habit:habit"))
        val afterFinal=DomainEngine.execute(afterSelect.state,finalDraft.command(pool3){"rep"},at+3000)
        assertTrue(afterFinal.error,afterFinal.ok)
        assertTrue(ReportPool.from(afterFinal.state,recovery)!!.sessions.isEmpty())
    }
    @Test fun habitOverflowSubmitsDirectlyAndCreditsNextBlueprintChosenOutsideReport(){
        var doc=DomainEngine.initial("UTC");var at=now
        fun run(cmd:JSONObject){val r=DomainEngine.execute(doc,cmd,at);check(r.ok){r.error!!};doc=r.state}
        run(DomainEngine.command("CreateProject","projectId" to "host","title" to "Host","blueprintId" to "cottage","subtasks" to JSONArray().put(JSONObject().put("id","t1").put("title","T1"))))
        run(DomainEngine.command("CreateHabitProject","projectId" to "habit","title" to "Walk","blueprintId" to "cottage","targetRounds" to 10))
        for(i in 0 until 8){
            run(DomainEngine.command("StartFocus","sessionId" to "h$i","projectId" to "habit","subtaskId" to null,"plannedDurationMs" to 600000L))
            at+=600000L;run(DomainEngine.command("CompleteFocus"))
        }
        run(DomainEngine.command("SwitchActiveProject","projectId" to "host"))
        val sessionIds=(1..5).map{idx->
            val id="m$idx"
            run(DomainEngine.command("StartFocus","sessionId" to id,"projectId" to "host","subtaskId" to null,"plannedDurationMs" to 600000L,"marathon" to true,"deferredSettlement" to true))
            at+=600000L;run(DomainEngine.command("CompleteFocus"))
            id
        }
        val recovery=RecoveryContext(SavedPlan("ov-plan","host",null,PlanMode.MINIMAL,5,sessionIds,PlanPhase.REPORT,600000L,0))
        val pool=ReportPool.from(doc,recovery)!!
        val habitTarget=pool.targets.single{it.projectId=="habit"}
        assertEquals(5,habitTarget.maxRounds)
        val draft=ReportDraft("ov-plan",habits=listOf(HabitAllocation("habit",5)),allocationOrder=List(5){"habit:habit"})
        val submitted=DomainEngine.execute(doc,draft.command(pool){"rep"},at+1000)
        assertTrue(submitted.error,submitted.ok)
        val wsAfterSubmit=WorkspaceProjection.from(submitted.state,at+1000)
        val habitDetailsAfterSubmit=wsAfterSubmit.projects.single{it.id=="habit"}
        assertTrue(habitDetailsAfterSubmit.awaitingBuilding)
        assertEquals(3,habitDetailsAfterSubmit.habitApplied)
        // Select next blueprint outside the report: all 3 overflow rounds automatically credit to the new building!
        val selected=DomainEngine.execute(submitted.state,WorkspaceCommands.encode(WorkspaceMutation.NextHabitBuilding("habit","tower",10)).command,at+2000)
        assertTrue(selected.error,selected.ok)
        val wsAfterSelect=WorkspaceProjection.from(selected.state,at+2000)
        val habitDetailsAfterSelect=wsAfterSelect.projects.single{it.id=="habit"}
        assertFalse(habitDetailsAfterSelect.awaitingBuilding)
        assertEquals(3,habitDetailsAfterSelect.habitApplied)
        assertEquals(2,habitDetailsAfterSelect.habitCycle)
    }
    @Test fun advancingWithoutRoundsIsRejectedButKeepingProgressWithoutRoundsAndDiscardingAreValid(){
        val(doc,recovery)=state();val pool=ReportPool.from(doc,recovery)!!
        assertTrue(runCatching{ReportDraft("plan",listOf(TaskAllocation("first","one",2500,0))).validate(pool)}.isFailure)
        val unchanged=ReportDraft("plan",listOf(TaskAllocation("first","one",0,0)))
        assertEquals(0,unchanged.command(pool){"id"}.getJSONArray("entries").length())
        val discarded=DomainEngine.execute(doc,ReportDraft("plan").command(pool){"id"},now+400000)
        assertTrue(discarded.error,discarded.ok)
        val rows=FocusProjection.attribution(discarded.state).getJSONArray("sessions")
        assertTrue((0 until rows.length()).all{rows.getJSONObject(it).getString("reason")=="discarded"})
    }
    @Test fun reportTimeIncludesTheShortExtensionWithoutOfferingItAsAnAllocatableRound(){
        val (doc,recovery)=state()
        val plan=recovery.plan!!
        val start=now+270000L
        val id=plan.extensionSessionId(1)
        val active=DomainEngine.execute(doc,DomainEngine.command("StartFocus","sessionId" to id,"projectId" to plan.projectId,
            "subtaskId" to null,"plannedDurationMs" to plan.focusDurationMs,"marathon" to true,"deferredSettlement" to true),start)
        assertTrue(active.error,active.ok)
        for(tail in listOf(0L,59000L,60000L)){
            val stopped=DomainEngine.execute(active.state,DomainEngine.command("FinishExtendedRound"),start+tail)
            assertTrue(stopped.error,stopped.ok)
            val credited=if(tail>=plan.focusDurationMs/2)1 else 0
            val extended=plan.copy(extendAfterPlan=true,extensionStartedAt=DomainTime.format(start),extensionRounds=credited)
            val pool=ReportPool.from(stopped.state,recovery.copy(plan=extended))!!
            assertEquals(270000L+tail,pool.totalDurationMs)
            assertEquals(3+credited,pool.totalRounds)
            val draft=ReportDraft(plan.id,listOf(TaskAllocation("first","one",2500,3+credited)))
            assertEquals(270000L+tail,draft.assignedDurations(pool)["task:one"])
            val ids=draft.command(pool){"report"}.getJSONArray("focusSessionIds")
            assertEquals(3+credited,ids.length())
            if(credited==1)assertEquals(id,ids.getString(3))
            val saved=DomainEngine.execute(stopped.state,draft.command(pool){"report"},start+tail+1)
            assertTrue(saved.error,saved.ok)
            val allocations=FocusProjection.reportedAttribution(saved.state).getJSONArray("sessions")
            val rows=List(allocations.length()){allocations.getJSONObject(it)}
            assertEquals(270000L+tail,rows.sumOf(FocusProjection::reportedDuration))
            assertEquals(270000L+tail,rows.filter{it.optString("subtaskId")=="one"}.sumOf(FocusProjection::reportedDuration))
            assertEquals(3+credited,rows.count{it.optString("subtaskId")=="one"})
        }
    }
    @Test fun stalePoolDuplicateTargetsOverAllocationAndExceedingHabitCapacityFailBeforeAnyCommand(){
        val(doc,recovery)=state();val pool=ReportPool.from(doc,recovery)!!;val original=doc.canonical
        val invalid=listOf(
            ReportDraft("old"),
            ReportDraft("plan",listOf(TaskAllocation("first","one",0,1),TaskAllocation("first","one",0,1))),
            ReportDraft("plan",listOf(TaskAllocation("first","one",0,3)),listOf(HabitAllocation("habit",1))),
            ReportDraft("plan",listOf(TaskAllocation("second","one",0,1))),
            ReportDraft("plan",habits=listOf(HabitAllocation("habit",4))))
        for(draft in invalid)assertTrue(runCatching{draft.command(pool){"id"}}.isFailure)
        val reduced=pool.copy(targets=pool.targets.map{if(it.taskId==null)it.copy(maxRounds=1)else it})
        assertTrue(runCatching{ReportDraft("plan",habits=listOf(HabitAllocation("habit",2))).validate(reduced)}.isFailure)
        assertEquals(original,doc.canonical)
    }
    @Test fun ordinaryRoundCannotBeAllocatedToAnotherTaskOrDiscarded(){
        val(doc,recovery)=state();val saved=recovery.plan!!
        val ordinary=ReportPool.from(doc,recovery.copy(plan=saved.copy(mode=PlanMode.ROUNDS,subtaskId="one",completedSessionIds=listOf("f2"))))!!
        assertEquals(listOf("one"),ordinary.targets.map{it.taskId})
        assertTrue(runCatching{ReportDraft("plan").validate(ordinary)}.isFailure)
        assertTrue(runCatching{ReportDraft("plan",listOf(TaskAllocation("second","two",0,1))).validate(ordinary)}.isFailure)
        val command=ReportDraft("plan",listOf(TaskAllocation("first","one",2500,1))).command(ordinary){"report"}
        assertEquals("ReportSubtaskProgress",command.getString("type"));assertEquals("f2",command.getJSONArray("focusSessionIds").getString(0))
    }
}
