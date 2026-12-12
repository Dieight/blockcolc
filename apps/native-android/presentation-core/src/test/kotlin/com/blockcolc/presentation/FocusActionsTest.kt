package com.blockcolc.presentation

import com.blockcolc.domain.*
import com.blockcolc.focus.*
import com.blockcolc.storage.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FocusActionsTest {
    @get:Rule val temporary=TemporaryFolder()
    private val now=DomainTime.millis("2026-10-24T08:00:00.000Z")
    private class Memory:PreferencesStorage{var text:String?=null;var fail=false;override fun read()=text;override fun write(canonical:String){check(!fail);text=canonical}}
    private fun initial():DomainDocument{
        val command=DomainEngine.command("CreateProject","projectId" to "p","title" to "写作","blueprintId" to "cottage",
            "subtasks" to JSONArray().put(JSONObject().put("id","t").put("title","一页")))
        val result=DomainEngine.execute(DomainEngine.initial(),command,now);check(result.ok);return result.state
    }
    @Test fun siteHistoryAndNotesStayWithTheirActualPlotAcrossBackupAndHabitRollover(){
        val prefs=PreferencesController(Memory())
        prefs.update { it.copy(focusMinutes=1,breakMinutes=0,autoContinueFocus=true) }
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("village.db")).use { db ->
            val store=NativeStateStore(db)
            store.initialize(initial())
            val c=FocusCoordinator(store,"device")
            val a=FocusActions(c,prefs)
            val pin=PlotSite(30,-30,3)
            val reserved=SettlementPlan(lots=listOf(ReservedLot(30,-30,21,"habit","读书角")),plaza=0 to 32)
            WorkspaceCommands.commit(c,"reserve",WorkspaceMutation.PlanVillage(SettlementPlan(),reserved),now)
            val add=WorkspaceMutation.CreateHabit("h","读书","cottage",10,site=pin)
            val state=WorkspaceCommands.commit(c,"create",add,now).state.domain
            val assigned=SettlementHistory.read(state,now)
            val habitIndex=assigned.plots.first{it.kind=="habit"}.index
            assertTrue(assigned.plan.lots.isEmpty())
            assertEquals(pin,assigned.plan.sites[habitIndex])
            assertTrue(runCatching { WorkspaceCommands.commit(c,"stale",WorkspaceMutation.PlanVillage(reserved,SettlementPlan()),now) }.isFailure)
            val plan=a.confirm("confirm",FocusDraft("p",null,PlanMode.MINIMAL,DraftSchedule.Rounds(12)),now).state.recovery.plan!!.id
            a.start("start",now)
            c.reconcile("complete",now+720000)
            a.reportPartialHabit("partial",plan,"h",10,now+721000,"第七章")
            val report=ReportDraft(plan,listOf(TaskAllocation("p","t",5000,2)),nextSteps=mapOf("task:t" to "  写结尾  "))
            val done=a.report("report",report,now+722000).state.domain
            val planBefore=SettlementHistory.read(done,now+722000)
            assertNotEquals(habitIndex,planBefore.pending["h"])
            assertTrue(a.report("report",report,now+723000).replayed)
            assertThrows(StorageConflict::class.java){a.report("report",report.copy(nextSteps=emptyMap()),now+723000)}
            val next=WorkspaceMutation.NextHabitBuilding("h","house",12,site=PlotSite(22,28))
            val current=WorkspaceCommands.commit(c,"next",next,now+86400000).state.domain
            val restored=BackupCodec.read(BackupCodec.write(current,DomainTime.format(now+86500000)))
            val doc=c.importBackup("restore-village",restored,now+86500001).state.domain
            val before=doc.canonical
            val history=SettlementHistory.read(doc,now+86500002)
            assertEquals(3,history.plots.size)
            val first=history.plots.single{it.index==habitIndex}
            assertEquals(10000,first.progress(history.today-1))
            assertEquals(600000L,first.days.sumOf{it.durationMs})
            assertEquals(0,first.progress(history.beginning))
            val work=history.plots.single{it.buildingId=="p"}
            assertEquals(5000,work.progress(history.today))
            assertEquals(120000L,work.days.sumOf{it.durationMs})
            assertEquals(pin,history.plan.sites[habitIndex])
            assertEquals(PlotSite(22,28),history.plan.sites[planBefore.pending.getValue("h")])
            val journal=WorldMemoryProjection.from(doc).journal
            assertEquals("第七章",journal.single{it.buildingId==first.buildingId}.text)
            assertEquals("写结尾",journal.single{it.buildingId=="p"}.text)
            assertEquals(before,doc.canonical)
        }
    }

    @Test fun confirmPersistsReadyWithoutStartingAndPreferenceChangesNeverRetimeTheSavedPlan(){
        val prefs=PreferencesController(Memory());prefs.update{it.copy(focusMinutes=25,breakMinutes=5)}
        val path=temporary.newFolder().toPath().resolve("state.db")
        JdbcStateDatabase(path).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val actions=FocusActions(c,prefs)
            val draft=FocusDraft("p","t",PlanMode.MARATHON,DraftSchedule.EndAt(now+27*60000))
            val ready=actions.confirm("confirm","plan",draft,now).state
            assertEquals(PlanPhase.READY,ready.recovery.plan!!.phase);assertTrue(ready.domain.json().isNull("activeFocusSession"))
            prefs.update{it.copy(focusMinutes=90,breakMinutes=0,autoContinueFocus=true)}
            val started=actions.start("start",now).state;val session=started.domain.json().getJSONObject("activeFocusSession")
            assertEquals(25*60000L,session.getLong("plannedDurationMs"));assertEquals(300000L,started.recovery.plan!!.restDurationMs)
        }
        JdbcStateDatabase(path,create=false).use{db->
            val c=FocusCoordinator(NativeStateStore(db),"test");val until=now+27*60000
            c.reconcile("focus-end",now+25*60000)
            assertEquals(PlanPhase.REST,c.load().recovery.plan!!.phase);assertEquals(DomainTime.format(until),c.load().recovery.plan!!.phaseEndsAt)
            c.reconcile("rest-end",until)
            assertEquals(PlanPhase.REPORT,c.load().recovery.plan!!.phase);assertEquals(1,c.load().domain.json().getJSONArray("focusHistory").length())
        }
    }
    @Test fun minimalStartCanReplaceOnlyTheUnstartedPlanShownByTheClock() {
        val preferences=PreferencesController(Memory())
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use { db ->
            val store=NativeStateStore(db)
            store.initialize(initial())
            val coordinator=FocusCoordinator(store,"test")
            val actions=FocusActions(coordinator,preferences)
            val ordinary=FocusDraft("p","t",PlanMode.ROUNDS,DraftSchedule.Rounds(2))
            val ready=actions.confirm("save-ordinary","ordinary",ordinary,now).state
            assertEquals(ready,coordinator.resume(now+1000){error("A draft cannot start when reopening the app")}.state)
            val minimal=FocusDraft("p",null,PlanMode.MINIMAL,DraftSchedule.EndAt(now+55*60000),"ordinary")
            assertThrows(FocusFailure::class.java) {
                actions.begin("stale-plan","minimal",minimal.copy(replacingUnstartedPlanId="other"),now+1000)
            }
            assertThrows(IllegalStateException::class.java) {
                actions.begin("expired-draft","minimal",minimal.copy(schedule=DraftSchedule.EndAt(now)),now+1000)
            }
            assertEquals(ready,coordinator.load())
            val started=actions.begin("begin-minimal","minimal",minimal,now+1000).state
            assertEquals(ready.token.revision+1,started.token.revision)
            assertEquals("minimal",started.recovery.plan?.id)
            assertEquals(PlanMode.MINIMAL,started.recovery.plan?.mode)
            assertTrue(started.domain.activeFocusSession()!!.isNull("subtaskId"))
            assertThrows(FocusFailure::class.java) {
                actions.begin("active-plan","another",minimal.copy(replacingUnstartedPlanId="minimal"),now+2000)
            }
            assertEquals(started,coordinator.load())
        }
    }

    @Test fun manualEarlyCompletionRevokesAutoAndTheLastRoundNeverResetsTheDenominator(){
        val memory=Memory();val prefs=PreferencesController(memory);prefs.update{it.copy(focusMinutes=1,breakMinutes=0,autoContinueFocus=true)}
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val a=FocusActions(c,prefs)
            a.confirm("confirm","plan",FocusDraft("p","t",PlanMode.MINIMAL,DraftSchedule.Rounds(2)),now);a.start("start1",now)
            c.manual("early",true,false,null,null,now+1000);c.reconcile("wait",now+100000)
            val waiting=c.load();assertEquals(PlanPhase.READY,waiting.recovery.plan!!.phase);assertNull(waiting.recovery.automatic);assertTrue(waiting.domain.json().isNull("activeFocusSession"))
            a.start("start2",now+101000);assertEquals(2,c.load().recovery.plan!!.totalRounds);assertEquals(1,c.load().recovery.plan!!.completedSessionIds.size)
            c.reconcile("due",now+161000);assertEquals(2,c.load().recovery.plan!!.completedSessionIds.size)
            val reported=a.report("report",ReportDraft("plan",listOf(TaskAllocation("p","t",2500,2))),now+161001){"r"}.state
            assertNull(reported.recovery.plan);assertEquals(2500,reported.domain.json().getJSONArray("projects").getJSONObject(0).getJSONArray("subtasks").getJSONObject(0).getInt("progressBasisPoints"))
            assertEquals(2,FocusProjection.attribution(reported.domain).getJSONArray("sessions").length())
        }
    }
    @Test fun badDraftAndFailedPreferencesLeaveTheConfirmedStateUntouched(){
        val memory=Memory();val prefs=PreferencesController(memory)
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val a=FocusActions(c,prefs);val before=c.load()
            val draft=FocusDraft("p","missing",PlanMode.ROUNDS,DraftSchedule.Rounds(3))
            assertTrue(runCatching{a.confirm("bad","plan",draft,now)}.isFailure);assertEquals(before,c.load())
            memory.fail=true;assertTrue(runCatching{prefs.update{it.copy(focusMinutes=5)}}.isFailure)
            a.confirm("good","plan",draft.copy(subtaskId="t"),now)
            assertEquals(45*60000L,c.load().recovery.plan!!.focusDurationMs)
            val confirmed=c.load();assertTrue(runCatching{a.confirm("overwrite","other",draft.copy(subtaskId="t"),now)}.isFailure);assertEquals(confirmed,c.load())
        }
    }
    @Test fun firstManualInterruptionIsNotANeverStartedPlanAndOldLocalEncodingKeepsThisDistinction(){
        val prefs=PreferencesController(Memory())
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val a=FocusActions(c,prefs)
            val draft=FocusDraft("p","t",PlanMode.MARATHON,DraftSchedule.Rounds(2))
            a.confirm("confirm1","unstarted",draft,now)
            assertEquals(TimerSurface.PREPARED,TimerPresentation.from(c.load().domain,c.load().recovery,prefs.load().value,now).surface)
            c.manual("cancel1",false,true,null,null,now);assertNull(c.load().recovery.plan)
            a.confirm("confirm2","started",draft,now);a.start("start",now)
            c.manual("interrupt",false,false,"other",null,now+1000)
            val ready=c.load();assertTrue(ready.recovery.plan!!.hasStarted)
            val view=TimerPresentation.from(ready.domain,ready.recovery,prefs.load().value,now+1000)
            assertEquals(TimerSurface.WAITING,view.surface);assertFalse(view.mayCancelUnstarted);assertFalse(view.mayCancelRunning)
            assertTrue(runCatching{c.manual("cancel-without-reason",false,true,null,null,now+1001)}.isFailure);assertEquals(ready,c.load())
            val legacy=JSONObject(ready.recovery.canonical());legacy.getJSONObject("plan").remove("hasStarted")
            db.transaction{it.execute("UPDATE local_recovery SET canonical=? WHERE id=1",listOf(legacy.toString()))}
            assertTrue(c.load().recovery.plan!!.hasStarted)
            c.manual("cancel2",false,true,"other",null,now+1002);assertNull(c.load().recovery.plan)
            a.confirm("confirm3","new",draft,now+1003)
            val fresh=JSONObject(c.load().recovery.canonical());fresh.getJSONObject("plan").remove("hasStarted")
            db.transaction{it.execute("UPDATE local_recovery SET canonical=? WHERE id=1",listOf(fresh.toString()))}
            assertFalse(c.load().recovery.plan!!.hasStarted)
        }
    }
    @Test fun confirmedAmendedAndStartedUiRequestsReplayTheirOriginalMeaningAfterRestart(){
        val path=temporary.newFolder().toPath().resolve("replay.db")
        val pref=PreferencesController(Memory())
        pref.update{it.copy(focusMinutes=1,breakMinutes=0)}
        val original=FocusDraft("p","t",PlanMode.ROUNDS,DraftSchedule.Rounds(2))
        val amended=original.copy(schedule=DraftSchedule.Rounds(1))
        val base:String
        val quick:FocusDraft
        JdbcStateDatabase(path).use{db->
            val store=NativeStateStore(db);store.initialize(initial())
            val a=FocusActions(FocusCoordinator(store,"device"),pref)
            base=checkNotNull(a.confirm("save",original,now).state.recovery.plan).id
            val changed=checkNotNull(a.amend("edit",base,amended,now).state.recovery.plan)
            quick=FocusDraft("p",null,PlanMode.MINIMAL,DraftSchedule.EndAt(now+2*60000),changed.id)
            assertNull(a.replayBegin("go",quick))
            a.begin("go",quick,now)
        }
        pref.update{it.copy(focusMinutes=60,autoContinueFocus=true)}
        JdbcStateDatabase(path,create=false).use{db->
            val c=FocusCoordinator(NativeStateStore(db),"device");val a=FocusActions(c,pref)
            val before=c.load()
            val late=now+3*60000
            assertTrue(a.confirm("save",original,late).replayed)
            assertTrue(a.amend("edit",base,amended,late).replayed)
            assertTrue(a.begin("go",quick,late,"app-switch").replayed)
            assertTrue(a.replayBegin("go",quick)!!.replayed)
            fun conflict(block:()->Unit)=assertEquals("REQUEST_ID_REUSED",assertThrows(StorageConflict::class.java){block()}.reason)
            conflict{a.confirm("save",amended,late)}
            conflict{a.amend("edit","different",amended,late)}
            conflict{a.begin("go",quick.copy(schedule=DraftSchedule.EndAt(late+60000)),late)}
            conflict{a.begin("go",quick.copy(replacingUnstartedPlanId=null),late)}
            conflict{a.replayBegin("go",quick.copy(replacingUnstartedPlanId=null))}
            assertEquals(before,c.load())
        }
    }

    @Test fun reportAndPartialHabitReplayAfterBothPoolsHaveClosedWithoutNewIdsOrNewSettlements(){
        val path=temporary.newFolder().toPath().resolve("report.db")
        val pref=PreferencesController(Memory());pref.update{it.copy(focusMinutes=1,breakMinutes=0,autoContinueFocus=true)}
        val final:ReportDraft
        JdbcStateDatabase(path).use{db->
            val store=NativeStateStore(db);store.initialize(initial())
            val c=FocusCoordinator(store,"device");val a=FocusActions(c,pref)
            c.command("habit",DomainEngine.command("CreateHabitProject","projectId" to "h","title" to "habit","blueprintId" to "cottage","targetRounds" to 10),now)
            val draft=FocusDraft("p",null,PlanMode.MINIMAL,DraftSchedule.Rounds(12))
            val ready=a.confirm("confirm",draft,now)
            val plan=checkNotNull(ready.state.recovery.plan).id
            a.start("start",now)
            c.reconcile("complete",now+720_000)
            val partial=a.reportPartialHabit("partial",plan,"h",10,now+721_000)
            assertEquals(2,ReportPool.from(partial.state.domain,partial.state.recovery)!!.totalRounds)
            assertTrue(a.reportPartialHabit("partial",plan,"h",10,now+722_000).replayed)
            final=ReportDraft(plan,listOf(TaskAllocation("p","t",5000,2)))
            assertNull(a.report("submit",final,now+723_000).state.recovery.plan)
        }
        pref.update{it.copy(autoContinueFocus=false)}
        JdbcStateDatabase(path,create=false).use{db->
            val c=FocusCoordinator(NativeStateStore(db),"device");val a=FocusActions(c,pref)
            val before=c.load();val late=now+1_000_000
            assertTrue(a.start("start",late).replayed)
            assertTrue(a.reportPartialHabit("partial",final.planId,"h",10,late).replayed)
            assertTrue(a.report("submit",final,late){error("A committed report must not ask for fresh IDs")}.replayed)
            assertEquals("REQUEST_ID_REUSED",assertThrows(StorageConflict::class.java){
                a.report("submit",final.copy(tasks=listOf(TaskAllocation("p","t",7500,2))),late)
            }.reason)
            assertEquals("REQUEST_ID_REUSED",assertThrows(StorageConflict::class.java){a.reportPartialHabit("partial",final.planId,"h",2,late)}.reason)
            assertThrows(FocusFailure::class.java){a.report("new-submit",final,late)}
            assertEquals(before,c.load())
            assertEquals(1,before.domain.projectionJson().getJSONArray("habitBuildings").length())
            assertEquals(1,before.domain.projectionJson().getJSONArray("progressReports").length())
        }
    }

    @Test fun interruptingOrdinarySingleRoundReturnsToIdleButDoesNotDestroyItsInterruptionFact(){
        val prefs=PreferencesController(Memory())
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val a=FocusActions(c,prefs)
            a.confirm("confirm","single",FocusDraft("p","t",PlanMode.ROUNDS,DraftSchedule.Rounds(1)),now);a.start("start",now)
            val saved=c.manual("interrupt",false,false,"other",null,now+1000).state
            assertNull(saved.recovery.plan);assertEquals("interrupted",saved.domain.json().getJSONArray("focusHistory").getJSONObject(0).getString("status"))
            assertEquals(TimerSurface.IDLE,TimerPresentation.from(saved.domain,saved.recovery,prefs.load().value,now+1001).surface)
        }
    }
    @Test fun ordinaryEarlyCompletionUsesFormalImmediateTaskCompletionWithoutAnEmptyReportOrAutomaticRestart(){
        val prefs=PreferencesController(Memory());prefs.update{it.copy(focusMinutes=1,breakMinutes=0,autoContinueFocus=true)}
        JdbcStateDatabase(temporary.newFolder().toPath().resolve("state.db")).use{db->
            val store=NativeStateStore(db);store.initialize(initial());val c=FocusCoordinator(store,"test");val a=FocusActions(c,prefs)
            c.command("second-task",DomainEngine.command("AddSubtask","subtaskId" to "other","title" to "下一件事"),now)
            a.confirm("confirm","ordinary",FocusDraft("p","t",PlanMode.ROUNDS,DraftSchedule.Rounds(2)),now);a.start("start",now)
            c.manual("early",true,false,null,null,now+1000)
            val saved=c.load();assertNull(saved.recovery.plan);assertNull(saved.recovery.automatic)
            val project=saved.domain.json().getJSONArray("projects").getJSONObject(0)
            assertEquals("active",project.getString("status"));assertEquals(10000,project.getJSONArray("subtasks").getJSONObject(0).getInt("progressBasisPoints"))
            assertEquals(1,saved.domain.json().getJSONArray("progressReports").length());assertTrue(saved.domain.json().isNull("activeFocusSession"))
            assertNull(ReportPool.from(saved.domain,saved.recovery))
            c.reconcile("later",now+100000)
            assertNull(c.load().recovery.plan);assertEquals(1,c.load().domain.json().getJSONArray("focusHistory").length())
        }
    }
}
