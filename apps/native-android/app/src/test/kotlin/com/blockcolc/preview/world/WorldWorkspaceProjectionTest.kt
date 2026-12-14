package com.blockcolc.preview.world

import com.blockcolc.presentation.*
import com.blockcolc.preview.UiReceipt
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.storage.PlanMode
import com.blockcolc.world.WorldInterfaceRole
import com.blockcolc.world.WorldInterfaceSite
import org.junit.Assert.*
import org.junit.Test

class WorldWorkspaceProjectionTest {
    private class Writer:WorkspaceActions {
        val commands=mutableListOf<Any>()
        var prefs=ClientPreferences(interfaceStyle="immersive",lightingQuality="paper")
        override fun dispatch(mutation:WorkspaceMutation,uiRequest:String){commands+=mutation}
        override fun updatePreferences(change:(ClientPreferences)->ClientPreferences){prefs=change(prefs)}
        override fun confirmPlan(draft:FocusDraft,uiRequest:String?){commands+=draft}
        override fun beginFocus(draft:FocusDraft,uiRequest:String){commands+=draft}
        override fun startPlan(uiRequest:String?){commands+="start"}
        override fun amendPlan(planId:String,draft:FocusDraft,uiRequest:String){commands+=draft}
        override fun decideFocus(decision:FocusDecision,uiRequest:String){commands+=decision}
        override fun submitReport(draft:ReportDraft,uiRequest:String?){commands+=draft}
        override fun restore(root:String,uiRequest:String?){commands+=root}
        override fun refreshBackups(uiRequest:String){commands+="refresh backups"}
        override fun refreshWorkspace(uiRequest:String){commands+="refresh"}
        override fun finishTutorial(){commands+="finish tutorial"}
    }
    private val now=1_800_000_000_000L
    private val writer=Writer()
    private val draft=WorldWorkspaceDraft()
    private val project=ProjectChoice("p","Build house",false,true,true,listOf(TaskChoice("t","Roof",1000)))
    private val timer=TimerPresentation(TimerSurface.IDLE,null,null,0,1,"p",null,null,2700000,false,false,false)
    private val state=WorkspaceUiState(ready=true,choices=listOf(project),activeProject="p",timer=timer,preferences=writer.prefs)
    private fun click(action:String,s:WorkspaceUiState=state,d:WorldWorkspaceDraft=draft,p:String="timer")=
        WorldWorkspaceProjection.activate(action,p,s,d,writer,now)

    @Test fun idleTimerStartsOnlyOnceAndCancelledPlanChangesDoNotLeak(){
        val adjusted=click("plan/mode",d=click("open/plan").draft).draft
        assertEquals(PlanMode.MARATHON,adjusted.mode)
        val cancelled=click("back",d=adjusted).draft
        val launched=click("start",d=cancelled).draft
        click("start",d=launched)
        val requested=writer.commands.single() as FocusDraft
        assertEquals(PlanMode.ROUNDS,requested.mode)
        assertEquals(DraftSchedule.Rounds(1),requested.schedule)
        assertEquals("t",requested.subtaskId)
    }
    @Test fun runningFaceUsesStoredDeadlineOwnerAndConfirmation(){
        val t=timer.copy(surface=TimerSurface.FOCUS,planId="plan",mode=PlanMode.ROUNDS,totalRounds=2,
            taskTitle="Adopted roof",deadline=com.blockcolc.domain.DomainTime.format(now+90_000),mayCancelRunning=true)
        val s=state.copy(timer=t,planId="plan")
        val clock=WorldWorkspaceProjection.scene("timer",s,draft,now+30000).objects.single{it.id=="clock/focus"}
        assertEquals("Adopted roof",clock.text)
        assertEquals("01:00",clock.value)
        val confirmation=click("end/complete",s,click("clock",s).draft)
        assertTrue(writer.commands.isEmpty())
        click("confirm/yes",s,confirmation.draft)
        assertEquals(FocusDecision.CompleteEarly,writer.commands.single())
    }
    @Test fun absoluteFinishTicksBeforeStartAndDuringWaitWithoutChangingThePlan() {
        // Saved at 12:30:20 with a 13:10 finish. The snapshot stays at 39:40.
        val end = now + 2_380_000L
        for (surface in listOf(TimerSurface.PREPARED, TimerSurface.WAITING)) {
            val saved = timer.copy(surface = surface, planId = "later", mode = PlanMode.MARATHON,
                deadline = com.blockcolc.domain.DomainTime.format(end), remainingMs = 2_380_000L)
            val s = state.copy(timer = saved, planId = saved.planId)
            assertEquals(end, saved.worldClockOrigin())
            fun face(at: Long) = WorldWorkspaceProjection.scene("timer", s, draft, at)
                .objects.single { it.id == if (surface == TimerSurface.PREPARED) "clock/prepared" else "clock/waiting" }
            assertEquals("39:40", face(now).value)
            assertEquals("35:42", face(now + 238_000L).value)
            assertEquals("35:30", face(now + 250_000L).value)
            assertEquals("00:01", face(end - 1L).value)
            assertEquals("00:00", face(end + 4_000L).value)
            if (surface == TimerSurface.PREPARED) assertEquals("open/plan", face(now).action)
            val fixed = saved.copy(mode = PlanMode.ROUNDS, deadline = null, remainingMs = 133 * 60_000L)
            assertNull(fixed.worldClockOrigin())
            assertEquals("133:00", WorldWorkspaceProjection.scene("timer", s.copy(timer = fixed), draft, end)
                .objects.single { it.id.startsWith("clock/") && it.role == WorldInterfaceRole.DISPLAY }.value)
        }
        assertTrue(writer.commands.isEmpty())
    }

    @Test fun confirmationCannotActOnAnotherFocusOrItsAutomaticSuccessor() {
        val first=timer.copy(surface=TimerSurface.FOCUS,planId="p1",mode=PlanMode.ROUNDS,totalRounds=2,
            mayCancelRunning=true,deadline=com.blockcolc.domain.DomainTime.format(now+60_000))
        val active=state.copy(timer=first,planId=first.planId)
        val menu=click("open/end",active).draft
        val reasons=click("end/interrupt",active,menu).draft
        val question=click("reason/fatigue",active,reasons).draft
        for (next in listOf(first.copy(planId="p2"), first.copy(surface=TimerSurface.REST),
            first.copy(completedRounds=1), first.copy(deadline=com.blockcolc.domain.DomainTime.format(now+120_000)),
            first.copy(extensionStartedAt=com.blockcolc.domain.DomainTime.format(now)))) {
            val result=click("confirm/yes",active.copy(timer=next,planId=next.planId),question)
            assertEquals("",result.draft.section)
            assertNull(result.draft.focusBoundary)
            assertTrue(writer.commands.isEmpty())
        }
        val back=click("back",active,question).draft
        assertEquals("reasons",back.section)
        val retry=click("reason/task-blocked",active,back).draft
        click("confirm/yes",active.copy(timer=first.copy(remainingMs=1_000)),retry)
        assertEquals(FocusDecision.Interrupt(FocusEndReason.BLOCKED),writer.commands.single())
    }

    @Test fun finishingOvertimeNeverOffersTheCoordinatorAnInvalidInterruption() {
        val extension=timer.copy(surface=TimerSurface.FOCUS,planId="x",mode=PlanMode.ROUNDS,
            extensionStartedAt=com.blockcolc.domain.DomainTime.format(now))
        val s=state.copy(timer=extension,planId=extension.planId)
        val menu=click("open/end",s).draft
        val entries=WorldWorkspaceProjection.scene("timer",s,menu,now).objects.map { it.action }
        assertTrue("end/complete" in entries)
        assertFalse("end/interrupt" in entries || "end/cancel" in entries)
        val confirmation=click("end/complete",s,menu).draft
        click("confirm/yes",s,confirmation)
        assertEquals(FocusDecision.FinishExtension,writer.commands.single())
    }

    @Test fun cancellingDeletionKeepsTheConstructionParentByButtonAndSystemBack() {
        for (action in listOf("back","confirm/no")) {
            val tasks=draft.copy(section="subtasks",returnSection="project",project="p")
            val detail=click("inspect-task/t",state,tasks,"tasks").draft
            val confirmation=click("subtask/delete",state,detail,"tasks").draft
            val cancelled=click(action,state,confirmation,"tasks").draft
            val list=click("back",state,cancelled,"tasks").draft
            assertEquals("subtasks",list.section)
            assertEquals("project",list.returnSection)
            assertEquals("project",click("back",state,list,"tasks").draft.section)
            assertTrue(writer.commands.isEmpty())
        }
    }

    @Test fun leavingBreakControlsForClassicReturnsToTheSameRunningClock(){
        val t=timer.copy(surface=TimerSurface.REST,planId="same-plan",mode=PlanMode.MARATHON,totalRounds=2,
            taskTitle="Roof",deadline=com.blockcolc.domain.DomainTime.format(now+120000))
        val s=state.copy(timer=t,planId=t.planId)
        val controls=click("open/end",s).draft
        assertEquals("end",controls.section)
        val result=click("style/classic",s,controls)
        assertEquals("classic",writer.prefs.interfaceStyle)
        assertEquals("",result.draft.section)
        assertNull(result.host)
        assertTrue(writer.commands.isEmpty())
        val face=WorldWorkspaceProjection.scene("timer",s,result.draft,now+30000).objects.single{it.id=="clock/rest"}
        assertEquals("Roof",face.text)
        assertEquals("01:30",face.value)
        assertEquals(controls,click("style/classic",s.copy(preferencesReadFailed=true),controls).draft)
    }
    @Test fun calendarsHonorSavedDaysAndReverseRange(){
        val settings=WorkspaceSettings("Asia/Shanghai",emptyList(),IntegritySettings(false,1,10),BirthdaySettings(false,null,null),"mosaic-coast")
        val days=(1..4).map{n->DayStatistics("2026-11-0"+n,(n*3-2)*3600000L,1,0,3,emptyList())}
        val s=state.copy(workspace=WorkspaceProjection("2026-11-14",settings,emptyList(),emptyList(),days))
        val selection=click("day/2026-11-04",s).draft
        val range=click("day/2026-11-01",s,click("day/range",s,selection).draft).draft
        val scene=WorldWorkspaceProjection.scene("statistics",s,range,now)
        assertEquals(WorldInterfaceSite.STATISTICS,scene.site)
        val calendar=scene.objects.filter{it.role==WorldInterfaceRole.CELL}
        assertEquals(35,calendar.size)
        assertEquals(listOf(1,2,3,4),calendar.filter{it.selected}.map{it.level})
        assertEquals(scene.objects.size,scene.objects.distinctBy{it.id}.size)
    }
    @Test fun pooledReportsUseRealTargetsCapacityAndSingleCommand(){
        val pool=ReportPool("plan",PlanMode.MINIMAL,listOf(ReportSession("r",60000,60000)),
            listOf(ReportTarget("p","Build house","t","Roof",1000,1),ReportTarget("h","Read",null,"Read",0,1)))
        val s=state.copy(planId=pool.planId,reportPool=pool)
        var d=click("report/target",s).draft
        repeat(2){d=click("report/plus",s,d).draft}
        val scene=WorldWorkspaceProjection.scene("timer",s,d,now)
        assertEquals(WorldInterfaceSite.REPORT,scene.site)
        assertEquals("1/1",scene.objects.single{it.id=="report/face"}.value)
        click("report/save",s,d)
        val report=writer.commands.single() as ReportDraft
        assertEquals(listOf(HabitAllocation("h",1)),report.habits)
        assertTrue(report.tasks.isEmpty())
    }
    @Test fun privateCreditsCanBePickedButNeverEnterDatedWorkOrSwitchProjects() {
        val settings = WorkspaceSettings("Asia/Shanghai", emptyList(), IntegritySettings(false,1,10),
            BirthdaySettings(false,null,null), "mosaic-coast")
        val original = WorkspaceProjection("2026-12-12", settings, emptyList(), emptyList(), emptyList())
        val credit = com.blockcolc.preview.DurationConstruction.Building(
            "duration-credit:private", "builtin-small-workshop", 0,
        )
        val display = original.withDisplayCredits(listOf(credit,credit)) { "外部专注-不可追溯 · 第 $it 座" }
        val s = state.copy(workspace = display)
        assertTrue(original.memories.buildings.isEmpty())
        assertEquals(1, display.memories.buildings.size)
        assertTrue(display.memories.archives.isEmpty())
        assertSame(original.days, display.days)
        val overview = click("overview/open", s).draft
        val id = "building/tap/" + credit.id
        val scene = WorldWorkspaceProjection.scene("timer",s,overview,now)
        assertTrue(scene.acceptsSpatialHit(id) { key -> display.memories.buildings.any { it.id == key } })
        val tapped = click(id, s, overview)
        assertEquals("statistics", tapped.host?.id)
        assertEquals(credit.id, tapped.draft.galleryBuilding)
        val detail = click("gallery/details",s,tapped.draft,"statistics").draft
        val label = WorldWorkspaceProjection.scene("statistics",s,detail,now).objects.single { it.id == "gallery/subject" }
        assertEquals("外部专注-不可追溯 · 第 1 座", label.text)
        assertEquals("外部专注 · 无日期记录", label.value)
        assertEquals("overview", click("gallery/exit",s,detail,"statistics").draft.section)
        assertNull(click("gallery/period/" + credit.id,s,draft,"statistics").draft.galleryBuilding)
        val expired = state.copy(workspace = original)
        assertNull(click(id, expired, overview).host)
        assertTrue(writer.commands.isEmpty())
    }

    @Test fun immersivePlanningAndFriendSettingsRespectTheCurrentSession() {
        fun exposed(key: String, s: WorkspaceUiState = state, enabled: Boolean = false) =
            WorldWorkspaceProjection.scene(key,s,draft,now,friendsEnabled=enabled).objects.mapNotNull { it.action }
        assertTrue("village/plan" in exposed("tasks"))
        assertFalse("village/plan" in exposed("tasks", state.copy(planId = "running")))
        assertFalse("village/plan" in exposed("tasks", state.copy(busy = true)))
        assertFalse("friends/manage" in exposed("friends"))
        assertTrue("friends/manage" in exposed("friends",enabled=true))
    }

    @Test fun galleryUsesSavedBuildingsAndReturnsToTheSelectedDateRange(){
        fun building(id:String,progress:Int,minutes:Int)=BuildingMemoryFact(
            id=id,projectId=id,title=id,cycleNumber=null,status=if(progress==10000)"monument"else"active",
            active=progress<10000,blueprint="builtin-small-workshop",progress=progress,condition=10000,
            durationMs=minutes*60000L,completed=2,interrupted=0,interruptedMs=0,unknownRounds=0,unknownMs=0,
            lastFocusDate="2026-11-01",nextTask=null,nextHabitRound=null,habitTarget=null,awaitingBuilding=false)
        val settings=WorkspaceSettings("Asia/Shanghai",emptyList(),IntegritySettings(false,1,10),BirthdaySettings(false,null,null),"mosaic-coast")
        val town=WorldMemories(listOf(building("unstarted",0,0),building("workshop",5940,113),building("chapel",10000,60)),emptyList(),emptyList())
        val s=state.copy(workspace=WorkspaceProjection("2026-11-14",settings,emptyList(),emptyList(),emptyList(),memories=town))
        val range=draft.copy(startDay="2026-10-22",endDay="2026-10-25",calendarWeek=2)
        val first=click("gallery/open",s,range,"statistics").draft
        val scene=WorldWorkspaceProjection.scene("statistics",s,first,now)
        assertEquals(com.blockcolc.world.WorldInterfaceShot.GALLERY,scene.shot)
        assertEquals("chapel",scene.buildingId)
        assertEquals(setOf("gallery/subject", "gallery/track", "gallery/exit"), scene.objects.map { it.id }.toSet())
        val firstIndex = scene.objects.single { it.id=="gallery/track" }
        assertEquals("1 / 2",firstIndex.text)
        assertTrue(firstIndex.rangeStart && !firstIndex.rangeEnd)
        val detailed = click("gallery/details",s,first,"statistics").draft
        val caption = WorldWorkspaceProjection.scene("statistics",s,detailed,now)
        assertEquals("chapel", caption.buildingId)
        assertTrue(caption.objects.first().value.contains("1 h"))
        assertEquals(WorldPageDepth.WORLD, WorldPageDepth.from(caption, detailed.section, false, false))
        assertEquals(WorldPageDepth.EDITOR, WorldPageDepth.from(caption, detailed.section, true, false))
        assertEquals(WorldPageDepth.DETAIL, WorldPageDepth.from(caption, detailed.section, false, true))
        val chosen = click("building/tap/workshop",s,range,"statistics").draft
        assertEquals("workshop",WorldWorkspaceProjection.scene("statistics",s,chosen,now).buildingId)
        val next=click("gallery/next",s,first,"statistics").draft
        val last = WorldWorkspaceProjection.scene("statistics",s,next,now)
        assertEquals("workshop",last.buildingId)
        val lastIndex = last.objects.single { it.id=="gallery/track" }
        assertTrue(!lastIndex.rangeStart && lastIndex.rangeEnd)
        val exited=click("gallery/exit",s,next,"statistics").draft
        assertEquals(range,exited)
        assertTrue(writer.commands.isEmpty())
    }
    @Test fun routedWorldHitsRespectTheExactIdentityAndReturnToThePlaceThatWasTapped() {
        fun house(id: String, cycle: Long?, active: Boolean) = BuildingMemoryFact(
            id,if (cycle == null) id else "p",id,cycle,if (active) "active" else "monument",active,
            "builtin-timber-house",if (active) 5000 else 10000,10000,90*60_000L,2,0,0,0,0,
            "2026-12-09",null,null,null,false)
        val previous = "habit-building:p:1"
        val town = WorldMemories(listOf(house("p",null,true),house(previous,1L,false),house("q",null,false)),
            emptyList(),emptyList())
        val settings = WorkspaceSettings("Asia/Shanghai",emptyList(),IntegritySettings(false,1,10),
            BirthdaySettings(false,null,null),"mosaic-coast")
        fun time(id: String?,ms: Long) = TimeTarget(id ?: "unknown",id?.let { if (it == previous) "p" else it },
            null,id.orEmpty(),null,ms,id == null,id)
        val days = listOf(
            DayStatistics("2026-12-05",99*60_000L,1,0,1,listOf(time("q",99*60_000L))),
            DayStatistics("2026-12-06",61*60_000L,1,0,1,listOf(time(previous,60*60_000L),time(null,60_000L))),
            DayStatistics("2026-12-09",20*3600_000L,1,0,1,listOf(time("p",20*3600_000L))))
        val s = state.copy(workspace=WorkspaceProjection("2026-12-12",settings,emptyList(),emptyList(),days,memories=town))
        val overview = click("overview/open",s).draft
        val view = WorldWorkspaceProjection.scene("timer",s,overview,now)
        val owned: (String) -> Boolean = { id -> town.buildings.any { it.id == id } }
        fun hit(id: String) = "building/tap/$id"
        assertTrue(view.acceptsSpatialHit(hit(previous),owned))
        assertFalse(view.acceptsSpatialHit(hit(previous)) { false })
        assertFalse(view.acceptsSpatialHit(hit("foreign"),owned))
        assertFalse(view.acceptsSpatialHit("gallery/next",owned))
        assertFalse(WorldWorkspaceProjection.scene("timer",s,draft,now).acceptsSpatialHit(hit("p"),owned))
        val active = click(hit("p"),s,overview)
        assertEquals("statistics", active.host?.id)
        assertEquals("p", active.draft.galleryBuilding)
        assertEquals("overview", active.draft.galleryOrigin)
        val picked = click(hit(previous),s,overview)
        assertEquals("statistics",picked.host?.id)
        assertEquals(previous,picked.draft.galleryBuilding)
        val gallery = WorldWorkspaceProjection.scene("statistics",s,picked.draft,now)
        assertEquals(previous,gallery.buildingId)
        assertTrue(gallery.acceptsSpatialHit(hit(previous),owned))
        assertTrue(gallery.acceptsSpatialHit(hit("p"),owned))
        assertTrue(gallery.acceptsSpatialHit("gallery/seek/2", owned))
        for (bad in listOf("-1","3","1/2","arbitrary")) assertFalse(gallery.acceptsSpatialHit("gallery/seek/$bad", owned))
        assertTrue(gallery.acceptsSpatialHit("gallery/next",owned))
        assertTrue(gallery.acceptsSpatialHit("gallery/previous",owned))
        assertFalse(gallery.acceptsSpatialHit("gallery/next/arbitrary",owned))
        val second = click("gallery/next",s,picked.draft,"statistics").draft
        assertEquals("q",second.galleryBuilding)
        val third = click("gallery/next",s,second,"statistics").draft
        assertEquals("p",third.galleryBuilding)
        assertEquals(second,click("gallery/previous",s,third,"statistics").draft)
        assertEquals(third,click("gallery/next",s,third,"statistics").draft)
        assertEquals(second,click(hit("q"),s,third,"statistics").draft)
        assertEquals(third, click("gallery/seek/2", s, picked.draft, "statistics").draft)
        assertEquals("gallery-detail", click(hit("p"),s,third,"statistics").draft.section)
        val exit = click("gallery/exit",s,third,"statistics")
        assertEquals("timer",exit.host?.id)
        assertEquals(overview,exit.draft)

        val week = click("nav/statistics",s,overview).draft
        assertEquals("2026-12-06",week.startDay)
        assertEquals("2026-12-12",week.endDay)
        val first = click("gallery/period",s,week,"statistics").draft
        assertEquals(previous,first.galleryBuilding)
        val firstScene = WorldWorkspaceProjection.scene("statistics",s,first,now)
        assertTrue(firstScene.objects.first().value.contains("1 h"))
        assertEquals("1 / 2",firstScene.objects.single { it.id == "gallery/track" }.text)
        val last = click("gallery/period/p",s,week,"statistics").draft
        val lastScene = WorldWorkspaceProjection.scene("statistics",s,last,now)
        assertEquals("p",lastScene.buildingId)
        assertTrue(lastScene.objects.first().value.contains("20 h"))
        assertEquals("2 / 2",lastScene.objects.single { it.id == "gallery/track" }.text)
        assertEquals(week,click("gallery/period/q",s,week,"statistics").draft)
        assertEquals(week,click("gallery/exit",s,last,"statistics").draft)
        val only = click("day-range/2026-12-09/2026-12-08",s,week,"statistics").draft
        val single = click("gallery/period",s,only,"statistics").draft
        val noTrack = WorldWorkspaceProjection.scene("statistics",s,single,now)
        assertEquals("p",noTrack.buildingId)
        assertFalse(noTrack.acceptsSpatialHit("gallery/next",owned))
        val empty = week.copy(startDay=week.endDay)
        assertEquals(empty,click("gallery/period",s,empty,"statistics").draft)
        assertEquals(previous,click("gallery/open",s,empty,"statistics").draft.galleryBuilding)
        assertTrue(writer.commands.isEmpty())
    }

    @Test fun signedOutFriendsAndClassicReturnRemainAccessible(){
        val quick=WorldWorkspaceProjection.scene("timer",state,draft,now)
        val info=quick.objects.single{it.id=="clock/info"}
        assertTrue(quick.objects.none{it.id.startsWith("nav/")})
        val overview=click(info.action!!).draft
        val scene=WorldWorkspaceProjection.scene("timer",state,overview,now)
        val destinations = listOf("tasks", "statistics", "study", "friends", "settings")
        assertEquals(listOf("overview/summary") + destinations.map { "nav/$it" } + "overview/back",
            scene.objects.map { it.id })
        for (name in destinations) {
            val destination = scene.objects.single { it.id == "nav/$name" }
            val linked = click(destination.action!!, d=overview)
            assertEquals(name, linked.host?.id)
            assertTrue(linked.draft.fromOverview)
            val back = click("overview/open", d=linked.draft, p=name)
            assertEquals("overview", back.draft.section)
            assertEquals("timer", back.host?.id)
        }
        val friends=WorldWorkspaceProjection.scene("friends",state,draft,now)
        assertEquals("尚未登录",friends.objects.single{it.role==WorldInterfaceRole.DISPLAY}.value)
        assertEquals("account",click("account/open",p="friends").host!!.kind)
        click("style/classic",p="settings")
        assertEquals("classic",writer.prefs.interfaceStyle)
        assertEquals("paper",writer.prefs.lightingQuality)
    }
    @Test fun scrubOnlyAffectsTheNewPlanAfterExplicitStart(){
        fun face(d:WorldWorkspaceDraft)=WorldWorkspaceProjection.scene("timer",state,d,now)
        val preview=click("time/preview/32").draft
        assertEquals("32:00",face(preview).objects.single{it.id=="clock/idle"}.value)
        val cancelled=click("time/cancel",d=preview).draft
        assertEquals("45:00",face(cancelled).objects.single{it.id=="clock/idle"}.value)
        val armed=click("time/commit/32",d=cancelled).draft
        assertTrue(writer.commands.isEmpty())
        assertEquals(setOf("clock/idle", "timer/start", "clock/info"), face(armed).objects.map { it.id }.toSet())
        assertEquals(setOf("timer/start", "open/plan", "overview/open"), face(armed).objects.map { it.action }.toSet())
        assertEquals(32, face(armed).timeScale?.minutes)
        val adjusted = click("time/preview/52", d = armed).draft
        assertEquals("52:00", face(adjusted).objects.single { it.id == "clock/idle" }.value)
        assertEquals(armed, click("time/cancel", d = adjusted).draft)
        val revised = click("time/commit/51", d = armed).draft
        assertEquals(51, face(revised).timeScale?.minutes)
        assertTrue(writer.commands.isEmpty())
        val submitted=click("timer/start",d=revised).draft
        assertNull(face(submitted).timeScale)
        assertEquals(submitted, click("time/commit/51", d = submitted).draft)
        for (phase in listOf(TimerSurface.PREPARED, TimerSurface.WAITING, TimerSurface.FOCUS)) {
            val saved = state.copy(timer = timer.copy(surface = phase, planId = "saved"), planId = "saved")
            assertNull(WorldWorkspaceProjection.scene("timer", saved, armed, now).timeScale)
        }
        click("timer/start",d=submitted)
        val plan=writer.commands.single() as FocusDraft
        assertEquals(51,plan.focusMinutes)
        assertEquals("p",plan.projectId)
        assertEquals(45,writer.prefs.focusMinutes)
    }
    @Test fun viewOnlyReceiptUsesActionableCopyAndRetainsTheChosenDuration() {
        val armed = click("time/commit/32").draft
        val pending = click("timer/start", d=armed).draft
        val refused = state.copy(receipts = listOf(UiReceipt(pending.pending!!,false,"CLOUD_VIEW_ONLY")))
        val recovered = WorldWorkspaceProjection.reconcile(refused, pending).draft
        val scene = WorldWorkspaceProjection.scene("timer", refused, recovered, now)
        assertTrue(recovered.armed)
        assertEquals("32:00", scene.objects.single { it.id == "clock/idle" }.value)
        assertEquals("请在账户与云同步中将本机设为执行设备。", scene.objects.single { it.id == "message" }.text)
        assertFalse(scene.objects.any { it.text.contains("CLOUD_") })
        assertEquals(1, writer.commands.size)
    }

    @Test fun aSwipeOnTheSavedFaceReopensTheSameTaskAndEditsItsRoundLengthNotTheTotal() {
        val savedTask = TaskChoice("after", "Windows", 2500)
        val selected = project.copy(tasks = project.tasks + savedTask)
        val saved = state.copy(choices = listOf(selected), planId = "stored", plannedFocusMs = 64 * 60_000L,
            timer = timer.copy(surface = TimerSurface.PREPARED, planId = "stored", mode = PlanMode.ROUNDS,
                subtaskId = savedTask.id, totalRounds = 2, remainingMs = 133 * 60_000L))
        val scene = WorldWorkspaceProjection.scene("timer", saved, draft, now)
        val layout = com.blockcolc.world.WorldScreenLayout.arrange(scene,
            com.blockcolc.world.WorldSafeArea(1080, 2340, 2.75f, 0, 84, 0, 72), com.blockcolc.world.WorldHorizon())
        val face = layout.targets.single { it.id == "clock/prepared" }
        val hit = layout.hit(face.x, face.y)
        val contact = requireNotNull(layout.clockContact(hit, face.x, face.y, 22f))
        contact.move(face.x + 3f, face.y - 190f)
        val open = requireNotNull(contact.release())
        assertTrue(scene.objects.any { it.action == open })
        val edit = click(open, saved).draft
        assertEquals("plan", edit.section)
        assertEquals(64, quickDuration(saved, edit))
        assertEquals(2, edit.rounds)
        assertEquals(savedTask.id, edit.task)
        click("plan/save", saved, edit.copy(rounds = 3))
        val command = writer.commands.single() as FocusDraft
        assertEquals("stored", command.replacingUnstartedPlanId)
        assertEquals(64, command.focusMinutes)
        assertEquals(DraftSchedule.Rounds(3), command.schedule)
        assertEquals(savedTask.id, command.subtaskId)
    }

    @Test fun choosingTheCurrentMinuteExplainsWhyAndNeverSubstitutesAnotherDeadline() {
        val plan = click("open/plan").draft.copy(mode = PlanMode.MARATHON)
        for (expired in listOf(null, now, now - 60_000)) {
            val selection = plan.copy(endAt = expired)
            val reason = WorldWorkspaceActions.planIssue(state, selection, now)
            assertTrue(reason.orEmpty().contains("晚于现在"))
            val response = click("plan/save", d = selection)
            assertEquals(reason, response.draft.message)
            assertTrue(writer.commands.isEmpty())
        }
        val later = plan.copy(endAt = now + 300_000)
        assertNull(WorldWorkspaceActions.planIssue(state, later, now))
        click("plan/save", d = later)
        assertEquals(DraftSchedule.EndAt(now + 300_000), (writer.commands.single() as FocusDraft).schedule)
    }

    @Test fun editedRoundsRetainScrubbedMinutesAndTheSelectedTask() {
        val armed = click("time/commit/32").draft
        val fold = click("open/plan",d=armed).draft
        assertEquals("plan", fold.section)
        val plan = fold.copy(rounds=4, task="t")
        click("plan/save", d=plan)
        val saved = writer.commands.single() as FocusDraft
        assertEquals(DraftSchedule.Rounds(4), saved.schedule)
        assertEquals(32, saved.focusMinutes)
        assertEquals("t", saved.subtaskId)
        assertEquals(45, writer.prefs.focusMinutes)
    }

    @Test fun namingANewProjectKeepsTheFieldAndExplainsBothBounds() {
        val input = requireNotNull(click("text/project-add").host)
        val blank = WorldWorkspaceProjection.commitText(input,"  ",state,draft,writer)
        assertEquals("请输入项目名称。", blank.draft.message)
        assertEquals("  ", blank.host?.initial)
        val long = "字".repeat(121)
        val over = WorldWorkspaceProjection.commitText(input,long,state,draft,writer)
        assertEquals(long, over.host?.initial)
        assertTrue(over.draft.message.contains("120"))
        assertTrue(writer.commands.isEmpty())
        val next = WorldWorkspaceProjection.commitText(input,"小桥",state,blank.draft,writer)
        assertEquals("", next.draft.message)
        assertTrue(writer.commands.single() is WorkspaceMutation.CreateProject)
    }

    @Test fun failedWritingReopensActualTextAndSuccessfulReceiptClearsIt(){
        val input=click("text/note-add").host!!
        val saving=WorldWorkspaceProjection.commitText(input," unfinished ",state,draft,writer).draft
        val note=writer.commands.single() as WorkspaceMutation.AddNote
        assertEquals("unfinished",note.text)
        val failed=WorldWorkspaceProjection.reconcile(state.copy(receipts=listOf(UiReceipt(saving.pending!!,false,"disk full"))),saving)
        assertEquals(" unfinished ",failed.host!!.initial)
        assertEquals("保存失败，请重试。",failed.draft.message)
        val saved=WorldWorkspaceProjection.reconcile(state.copy(receipts=listOf(UiReceipt(saving.pending,true))),saving)
        assertNull(saved.host)
        assertNull(saved.draft.pending)
    }
}
