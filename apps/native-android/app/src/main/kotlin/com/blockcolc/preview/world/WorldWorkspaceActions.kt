package com.blockcolc.preview.world

import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.storage.PlanMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.Instant
import java.util.UUID

internal object WorldWorkspaceActions {
    private fun requestId()=UUID.randomUUID().toString()
    private fun pending(s:WorkspaceUiState,d:WorldWorkspaceDraft)=s.busy||
        d.pending?.let{id->s.receipts.none{it.id==id}}==true
    private fun localized(s:WorkspaceUiState,zh:String,en:String)=if(s.preferences.language=="en")en else zh
    private fun step(d:WorldWorkspaceDraft,section:String)=d.copy(
        section=section,offset=0,message="",confirm="",confirmOrigin="",
        focusBoundary=if(section=="end" || section=="reasons") d.focusBoundary else null
    )
    fun expireFocusQuestion(d:WorldWorkspaceDraft,timer:TimerPresentation?):WorldWorkspaceDraft {
        if (d.focusBoundary?.matches(timer) != false) return d
        return step(d,"").copy(returnSection="",reason=null)
    }
    private fun back(d:WorldWorkspaceDraft):WorldWorkspaceDraft{
        val previous=when(d.section){
            "note"->"notes"
            "project"->"projects"
            "subtask"->"subtasks"
            "blueprints"->"new-project"
            "countdown"->d.returnSection
            "owner"->d.returnSection
            "subtasks"->d.returnSection
            "setting"->"settings-group"
            "achievement"->"achievements"
            "reasons"->"end"
            "confirm"->d.confirmOrigin
            "plan","goal"->if(d.returnSection == "overview") d.returnSection else ""
            else->""
        }
        val next=step(d,previous).copy(setting=if(d.section=="setting")WorldSettingsObjects.groupOf(d.setting)else d.setting)
        // Confirmation is a separate navigation layer. It must neither consume
        // the project -> subtask parent nor forget which focus action is being
        // confirmed when Android Back returns to the list of reasons.
        return when {
            d.section=="confirm" && previous=="reasons" -> next.copy(confirm=d.confirm,reason=null)
            d.section=="plan" -> next.copy(mode=PlanMode.ROUNDS,rounds=1,endAt=null)
            else -> next
        }
    }
    /** The editor and the write boundary use the same reason, including when the
     * selected minute expires between the last frame and a press on Confirm. */
    fun planIssue(s: WorkspaceUiState, d: WorldWorkspaceDraft, now: Long): String? {
        if (d.mode != PlanMode.ROUNDS) {
            val end = d.endAt?.takeIf { it > now } ?: return localized(s,
                "结束时间须晚于现在。向上滑动时间即可延后。", "Swipe up on the time to choose a later finish.")
            val schedule = EndTimeSchedule.forDuration(end - now, s.preferences.focusMinutes, s.preferences.breakMinutes, 25)
            if (schedule == null || schedule.rounds > 24) return localized(s,
                "计划最多 24 轮，请将结束时间调早。", "Set an earlier finish to stay within 24 rounds.")
        }
        val project = selectedProject(s, d)?.takeIf { it.canStart }
            ?: return localized(s, "请先选一项可开始的任务。", "Choose an available task first.")
        if (d.mode == PlanMode.ROUNDS && !project.habit && selectedTask(project, d) == null)
            return localized(s, "请先选择本轮任务。", "Choose the task for this round.")
        return null
    }

    private fun plan(s:WorkspaceUiState,d:WorldWorkspaceDraft,now:Long):FocusDraft?{
        if (planIssue(s, d, now) != null) return null
        val p=selectedProject(s,d) ?: return null
        val task=selectedTask(p,d)?.id
        val schedule=if(d.mode==PlanMode.ROUNDS)DraftSchedule.Rounds(d.rounds.coerceIn(1,24))
            else DraftSchedule.EndAt(d.endAt ?: return null)
        return FocusDraft(p.id,if(d.mode==PlanMode.MINIMAL||p.habit)null else task,d.mode,schedule,
            s.planId?.takeIf{s.timer?.surface==TimerSurface.PREPARED})
    }
    private fun reportChange(s:WorkspaceUiState,d:WorldWorkspaceDraft,action:String):WorldWorkspaceDraft{
        val pool=s.reportPool?:return d;val report=worldReport(s,d)?:return d
        val index=d.target.coerceIn(0,(pool.targets.size-1).coerceAtLeast(0))
        val t=pool.targets.getOrNull(index)?:return d
        if(action=="report/target")return d.copy(target=(index+1)%pool.targets.size,report=report)
        val task=report.tasks.find{it.taskId==t.taskId}
        val habit=report.habits.find{it.projectId==t.projectId}
        val rounds=if(t.taskId==null)habit?.rounds?:0 else task?.rounds?:0
        val delta=when(action){"report/plus"->1;"report/minus"->-1;else->0}
        if(delta!=0&&pool.mode==PlanMode.ROUNDS)return d
        val next=(rounds+delta).coerceIn(0,minOf(t.maxRounds,rounds+(pool.totalRounds-report.allocated.toInt()).coerceAtLeast(0)))
        val changed=if(t.taskId==null){
            report.copy(habits=report.habits.filterNot{it.projectId==t.projectId}+
                if(next>0)listOf(HabitAllocation(t.projectId,next))else emptyList())
        }else{
            val inc=when(action){"report/up"->500;"report/down"->-500;else->0}
            val progress=if(next==0)t.progress else ((task?.progress?:t.progress)+inc).coerceIn(t.progress,10000)
            val entry=TaskAllocation(t.projectId,t.taskId!!,progress,next)
            report.copy(tasks=report.tasks.filterNot{it.taskId==t.taskId}+entry)
        }
        return d.copy(report=changed,target=index)
    }
    fun reconcile(s:WorkspaceUiState,d:WorldWorkspaceDraft):WorldWorkspaceOutcome{
        val receipt=s.receipts.find{it.id==d.pending}?:return WorldWorkspaceOutcome(d)
        val next=d.copy(pending=null,retryInput=null,armed=if(receipt.saved&&d.startingQuick)false else d.armed,
            startingQuick=false,message=if(receipt.saved)"" else {
                val key = com.blockcolc.preview.ui.nativeRequestErrorKey(receipt.reason.orEmpty())
                if(s.preferences.language!="en") key
                else s.uiResources?.text("en",key) ?: if(receipt.reason=="CLOUD_VIEW_ONLY")
                    "Choose this device in Account & sync to start focus." else "Couldn’t save. Try again."
            })
        return WorldWorkspaceOutcome(next,if(receipt.saved)null else d.retryInput)
    }
    fun activate(action:String,page:String,s:WorkspaceUiState,draft:WorldWorkspaceDraft,a:WorkspaceActions,now:Long):WorldWorkspaceOutcome{
        val current=expireFocusQuestion(draft,s.timer)
        if(current !== draft)return WorldWorkspaceOutcome(current)
        val reconciled=reconcile(s,draft)
        if(reconciled.host!=null)return reconciled
        val d=reconciled.draft
        fun result(next:WorldWorkspaceDraft=d,host:WorldHostAction?=null)=WorldWorkspaceOutcome(next,host)
        fun write(next:WorldWorkspaceDraft=d,run:(String)->Unit):WorldWorkspaceOutcome{
            if(pending(s,d))return result()
            val id=requestId();run(id);return result(next.copy(pending=id))
        }
        fun ask(command:String,zh:String,en:String)=result(d.copy(section="confirm",confirmOrigin=d.section,confirm=command,message=localized(s,zh,en)))
        fun edit(id:String,zh:String,en:String,initial:String="")=result(host=WorldHostAction("text",id,localized(s,zh,en),initial))
        fun nav(key: String): WorldWorkspaceOutcome {
            val overview = d.section == "overview"
            var next = step(d, "").copy(returnSection = "", galleryBuilding = null,
                galleryPeriod = false, galleryOrigin = null, fromOverview = key != "timer" && (overview || d.fromOverview))
            // The seven-day figure is a real link to the days that produced it.
            if (key == "statistics" && d.section == "overview") {
                s.workspace?.today?.let { today ->
                    next = next.copy(startDay = LocalDate.parse(today).minusDays(6).toString(),
                        endDay = today, calendarWeek = 0, selectingRange = false)
                }
            }
            return result(next, WorldHostAction("page", key))
        }
        fun leaveGallery(): WorldWorkspaceOutcome {
            val origin = d.galleryOrigin
            val next = step(d, origin.orEmpty()).copy(galleryBuilding = null,
                galleryPeriod = false, galleryOrigin = null)
            return if (origin == null) result(next)
                else result(next.copy(fromOverview = false), WorldHostAction("page", "timer"))
        }
        val value=action.substringAfter('/')
        val project=selectedProject(s,d)
        if(action=="overview/open")return result(step(d,"overview").copy(fromOverview=false),WorldHostAction("page","timer"))
        if(action=="overview/back")return result(step(d,"").copy(fromOverview=false))
        if (action.startsWith("building/tap/")) {
            val id = action.removePrefix("building/tap/")
            if (s.workspace?.memories?.buildings?.none { it.id == id } != false) return result()
            val overview = d.section == "overview"
            if (d.section in setOf("gallery", "gallery-detail")) {
                // Following a different roof is a navigation gesture, never an exit. A
                // date-scoped tour keeps its period unless we explicitly pick outside it.
                if (id == d.galleryBuilding) return result(step(d, if (d.section == "gallery") "gallery-detail" else "gallery"))
                val period = d.galleryPeriod && WorldBuildingGallery(s, id, d.statisticsRange(s)).current?.id == id
                val origin = d.galleryOrigin
                if (WorldBuildingGallery(s, id, includeFoundations = origin == "overview").current?.id != id) return result()
                return result(step(d, "gallery").copy(galleryBuilding = id, galleryPeriod = period))
            }
            if (overview || page == "statistics" && d.section.isEmpty()) {
                if (WorldBuildingGallery(s, id, includeFoundations = overview).current?.id != id) return result()
                return result(step(d, "gallery").copy(galleryBuilding = id, galleryPeriod = false,
                    galleryOrigin = d.section.takeIf { overview }), WorldHostAction("page", "statistics"))
            }
        }
        if(action.startsWith("time/") && page=="timer" && d.section.isEmpty() && s.timer?.surface==TimerSurface.IDLE){
            if (d.startingQuick) return result()
            if(action=="time/cancel")return result(d.copy(previewMinutes=null))
            if(action=="time/arm")return result(d.copy(armed=true,quickMinutes=quickDuration(s,d),previewMinutes=null))
            val minutes=action.substringAfterLast('/').toIntOrNull()?.takeIf{it in 1..180}?:return result()
            return when{
                action.startsWith("time/preview/")->result(d.copy(previewMinutes=minutes))
                action.startsWith("time/commit/")->result(d.copy(previewMinutes=null,quickMinutes=minutes,armed=true))
                else->result()
            }
        }
        if(page=="statistics"&&action.startsWith("gallery/")){
            if (action == "gallery/period" || action.startsWith("gallery/period/")) {
                if (d.section.isNotEmpty()) return result()
                val id = action.removePrefix("gallery/period").removePrefix("/").ifEmpty { null }
                val range = d.statisticsRange(s) ?: return result()
                val first = WorldBuildingGallery(s, id, range).current ?: return result()
                if (id != null && first.id != id) return result()
                return result(step(d,"gallery").copy(galleryBuilding=first.id, galleryPeriod=true, galleryOrigin=null))
            }
            val gallery=WorldBuildingGallery(s,d.galleryBuilding,if (d.galleryPeriod) d.statisticsRange(s) else null,
                includeFoundations = d.galleryOrigin == "overview")
            if (action.startsWith("gallery/seek/") && d.section in setOf("gallery", "gallery-detail")) {
                val slot = action.removePrefix("gallery/seek/").toIntOrNull() ?: return result()
                val selected = gallery.buildings.getOrNull(slot) ?: return result()
                return result(step(d, "gallery").copy(galleryBuilding = selected.id))
            }
            return when(action){
                "gallery/open"->result(step(d,"gallery").copy(galleryBuilding=gallery.buildings.firstOrNull()?.id,
                    galleryOrigin=null, galleryPeriod=false))
                "gallery/exit"->leaveGallery()
                "gallery/details" -> result(step(d, if(d.section=="gallery-detail") "gallery" else "gallery-detail"))
                "gallery/previous"->result(d.copy(galleryBuilding=gallery.adjacent(-1)?.id?:gallery.current?.id))
                "gallery/next"->result(d.copy(galleryBuilding=gallery.adjacent(1)?.id?:gallery.current?.id))
                "gallery/track"->result(d.copy(galleryBuilding=gallery.adjacent(1)?.id?:gallery.buildings.firstOrNull()?.id))
                else->result()
            }
        }
        if(action.startsWith("nav/"))return nav(value)
        if(action.startsWith("day-range/")&&page=="statistics"&&d.section.isEmpty()){
            val dates=action.split('/')
            if(dates.size!=3||dates.drop(1).any{runCatching{LocalDate.parse(it)}.isFailure})return result()
            return result(d.copy(startDay=dates[1],endDay=dates[2],selectingRange=false))
        }
        if(action.startsWith("new/"))return result(step(d,"new-project").copy(createHabit=value=="habit",editBlueprint="builtin-small-workshop"))
        if(action.startsWith("blueprint/")&&s.blueprints.items.any{it.id==value&&it.selectable})
            return result(step(d,"new-project").copy(editBlueprint=value))
        if(action.startsWith("furniture/"))return result(step(d,"furniture").copy(roomItem=value))
        if(action=="room/inspect"&&d.roomItem!=null)return result(host=WorldHostAction("room-item",d.roomItem))
        if(action.startsWith("inspect-task/"))return result(step(d,"subtask").copy(task=value))
        if(action=="open/end"){
            val timer=s.timer?:return result()
            if(timer.surface!=TimerSurface.FOCUS && timer.surface!=TimerSurface.REST)return result()
            return result(step(d,"end").copy(returnSection=d.section,focusBoundary=WorldFocusBoundary(timer)))
        }
        if(action.startsWith("open/")){
            if(value=="backups"&&!s.backupListingReady&&!s.busy)a.refreshBackups(requestId())
            if(value=="plan"){
                val saved = s.timer?.takeIf { it.surface == TimerSurface.PREPARED && it.planId != null && it.planId == s.planId }
                // The face shows total time, including breaks. Restore the saved round
                // duration and task, not that total or a stale preference after relaunch.
                val minutes = if (saved?.mode == PlanMode.ROUNDS)
                    s.plannedFocusMs?.div(60_000L)?.takeIf { it in 1L..180L }?.toInt() else null
                return result(step(d,"plan").copy(returnSection=d.section,
                    rounds=saved?.totalRounds ?: d.rounds, mode=saved?.mode ?: PlanMode.ROUNDS,
                    project=saved?.projectId ?: d.project, task=saved?.subtaskId ?: d.task,
                    endAt=saved?.deadline?.let(DomainTime::millis), quickMinutes=minutes ?: d.quickMinutes))
            }
            return result(step(d,value).copy(returnSection=d.section))
        }
        if(action.startsWith("settings/"))return result(step(d,"settings-group").copy(setting=value))
        if(action.startsWith("setting/")){
            if(value in setOf("up","down")){
                if(pending(s,d))return result()
                return result(d.copy(pending=WorldSettingsObjects.change(d.setting,if(value=="up")1 else -1,s,a)))
            }
            return result(step(d,"setting").copy(setting=value))
        }
        if(action.startsWith("weekday/")){
            val day=value.toIntOrNull()?.takeIf{it in 0..6}?:return result()
            val settings=s.workspace?.settings?:return result()
            val rest=settings.restWeekdays.toMutableSet()
            if(!rest.add(day))rest.remove(day)
            return if(rest.size<7)write{a.dispatch(WorkspaceMutation.Calendar(settings.timeZone,rest.sorted()),it)}else result()
        }
        if(action.startsWith("select-note/")&&s.notes.any{it.id==value})return result(step(d,"note").copy(note=value))
        if(action.startsWith("select-project/")&&s.choices.any{it.id==value})
            return result(step(d,"project").copy(project=value,task=null))
        if(action.startsWith("owner/")){
            val selected=s.choices.find{it.id==value}?:return result()
            val next=step(d,if(selected.habit)d.returnSection else "subtasks").copy(project=value,task=null)
            if(d.returnSection=="plan")return result(next)
            if(s.planId!=null)return result()
            return if(selected.habit&&selected.id!=s.activeProject)write(next){a.dispatch(WorkspaceMutation.SwitchProject(selected.id),it)}else result(next)
        }
        if(action.startsWith("task/")){
            if(project?.tasks?.none{it.id==value}!=false)return result()
            if(d.returnSection=="plan")return result(step(d,"plan").copy(task=value))
            if(s.planId!=null)return result()
            val next=step(d,"").copy(task=value)
            val saved=if(s.activeProject!=project.id)write(next){a.dispatch(WorkspaceMutation.SwitchProject(project.id),it)}else result(next)
            return saved.copy(host=WorldHostAction("page","timer"))
        }
        if(action.startsWith("achievement/"))return result(step(d,"achievement").copy(setting=value))
        if(action.startsWith("restore/")&&s.roots.any{it.id==value})return ask(action,"恢复此备份并保留回滚点？","Restore this backup and keep a rollback point?")
        if(action.startsWith("friend/"))return result(host=WorldHostAction("friend",value))
        if(action.startsWith("reason/")){
            val reason=FocusEndReason.entries.find{it.key==value}?:return result()
            val question=when {
                d.confirm=="end/cancel" -> localized(s,"取消整个计划？保留已完成轮次，停止后续轮次。","Cancel this plan? Completed rounds are kept and future rounds stop.")
                s.timer?.mayCancelRunning==true -> localized(s,"中断本轮？计划保留，可以重新开始这轮。","Interrupt this round? The plan is kept and this round can be restarted.")
                else -> localized(s,"中断本轮专注？","Interrupt this focus session?")
            }
            return result(d.copy(section="confirm",confirmOrigin="reasons",reason=reason.key,message=question))
        }
        return when(action){
            "back"->result(back(d))
            "note/previous"->result(d.copy(offset=(d.offset-1).coerceAtLeast(0)))
            "note/next"->{val text=s.notes.find{it.id==d.note}?.text.orEmpty()
                result(d.copy(offset=(d.offset+1).coerceAtMost(worldTextPages(text).lastIndex)))}
            "prev"->result(d.copy(offset=(d.offset-4).coerceAtLeast(0)))
            "next"->result(d.copy(offset=d.offset+4))
            "clock"->when(s.timer?.surface){
                TimerSurface.IDLE,TimerSurface.PREPARED->activate("open/plan",page,s,d,a,now)
                TimerSurface.WAITING->write{a.startPlan(it)}
                TimerSurface.FOCUS,TimerSurface.REST->activate("open/end",page,s,d,a,now)
                else->result()
            }
            "timer/start","start"->if(s.planId!=null&&s.timer?.surface in setOf(TimerSurface.WAITING,TimerSurface.PREPARED))write{a.startPlan(it)}
                else if(s.timer?.surface==TimerSurface.IDLE){plan(s,d.copy(mode=PlanMode.ROUNDS,rounds=1,endAt=null),now)?.let{p->
                    write(d.copy(startingQuick=true)){a.beginFocus(p.copy(focusMinutes=d.quickMinutes),it)}
                }?:result()}else result()
            "minimal"->result(step(d,"plan").copy(mode=PlanMode.MINIMAL))
            "plan/mode"->{val modes=if(s.preferences.minimalMode)listOf(PlanMode.ROUNDS,PlanMode.MARATHON,PlanMode.MINIMAL)else listOf(PlanMode.ROUNDS,PlanMode.MARATHON)
                result(d.copy(mode=modes[(modes.indexOf(d.mode)+1)%modes.size]))}
            "plan/down","plan/up"->{val v=if(action.endsWith("up"))1 else -1
                result(if(d.mode==PlanMode.ROUNDS)d.copy(rounds=(d.rounds+v).coerceIn(1,24))else d.copy(endAt=ClockSelection.shift(d.endAt,v,now)))}
            "plan/save"->plan(s,d,now)?.let { draftPlan ->
                val p = draftPlan.copy(focusMinutes = d.quickMinutes.takeIf { d.mode == PlanMode.ROUNDS })
                when{
                    s.timer?.surface==TimerSurface.PREPARED&&s.planId!=null->write(step(d,"")){a.amendPlan(s.planId!!,p,it)}
                    s.planId==null->write(step(d,"")){a.confirmPlan(p,it)}
                    else->result()
                }
            }?:result(d.copy(message=planIssue(s,d,now) ?: localized(s,"请选择有效计划","Choose a valid plan")))
            "project/switch"->if(project!=null&&s.planId==null)write{a.dispatch(WorkspaceMutation.SwitchProject(project.id),it)}else result()
            "view/building"->if(project==null)result()else result(step(d,"").copy(fromOverview=false),WorldHostAction("building",project.id))
            "text/note-add"->edit(action,"写一条便签","Write a note")
            "text/note-edit"->s.notes.find{it.id==d.note}?.let{edit("text/note-edit/"+it.id,"修改便签","Edit note",it.text)}?:result()
            "text/project-edit"->project?.let{edit("text/project-edit/"+it.id,"任务名称","Project name",it.title)}?:result()
            "text/end-at"->{val zone=ZoneId.systemDefault()
                val time=Instant.ofEpochMilli(d.endAt?:ClockSelection.shift(null,1,now)?:now).atZone(zone).toLocalTime()
                edit(action,"结束时间（时:分）","End time (HH:mm)","%02d:%02d".format(time.hour,time.minute))}
            "text/birthday"->{val birthday=s.workspace?.settings?.birthday?:return result()
                edit(action,"生日（月-日）","Birthday (MM-DD)",if(birthday.month!=null&&birthday.day!=null)"%02d-%02d".format(birthday.month,birthday.day)else "")}
            "birthday/off"->{val birthday=s.workspace?.settings?.birthday?:return result()
                write{a.dispatch(WorkspaceMutation.Birthday(false,birthday.month?:1,birthday.day?:1),it)}}
            "text/subtask-add"->project?.let{edit("text/subtask-add/"+it.id,"新增小任务","New subtask")}?:result()
            "text/subtask-edit"->s.projects.find{it.id==project?.id}?.tasks?.find{it.id==d.task}?.let{
                edit("text/subtask-edit/"+it.id,"小任务名称","Subtask name",it.title)}?:result()
            "subtask/delete"->ask(action,"删除此小任务？","Delete this subtask?")
            "text/project-add"->edit(action,"新项目名称","New project name")
            "text/habit-add"->edit(action,"习惯名称","Habit name")
            "note/toggle"->s.notes.find{it.id==d.note}?.let{n->write{a.dispatch(WorkspaceMutation.CompleteNote(n.id,!n.completed),it)}}?:result()
            "note/delete"->ask("note/delete","删除此便签？","Delete this note?")
            "goal/up","goal/down"->{val w=s.workspace?:return result();val value=(w.todayGoal.target+if(action.endsWith("up"))1 else -1).coerceIn(0,20)
                write{a.dispatch(WorkspaceMutation.DailyGoal(w.today,value),it)}}
            "end/complete"->when {
                s.timer?.extensionStartedAt != null -> ask(action,"结束加时？本加时轮满一半记为完成，不满一半记为中断。","Finish overtime? Half a round or more counts as complete; less counts as interrupted.")
                s.timer?.mode == PlanMode.ROUNDS && s.timer?.subtaskId != null ->
                    ask(action,"将当前小任务标为完成，并结束本轮计划？","Mark this subtask complete and end its plan?")
                else -> ask(action,"提前完成当前专注？","Finish this focus now?")
            }
            "end/rest"->ask(action,"结束当前休息？","End this break?")
            "end/interrupt","end/cancel"->if(s.timer?.extensionStartedAt!=null) result()
                else result(d.copy(section="reasons",offset=0,confirm=action,reason=null))
            "cancel/prepared"->ask(action,"取消尚未开始的计划？","Cancel the unstarted plan?")
            "confirm/no"->result(back(d))
            "confirm/yes"->{val command=d.confirm;val reason=FocusEndReason.entries.find{it.key==d.reason}
                val next=step(d,if(command=="note/delete")"notes"else"").copy(reason=null)
                when{
                    command.startsWith("restore/")->write(next){a.restore(command.substringAfter('/'),it)}
                    command=="note/delete"&&s.roomContext!=null&&s.notes.any{it.id==d.note}->write(next){a.dispatch(WorkspaceMutation.DeleteNote(d.note!!,s.roomContext!!),it)}
                    command=="subtask/delete"&&project!=null&&d.task!=null&&s.workspace?.projects?.find{it.id==project.id}?.structureLocked==false->
                        write(step(d,"subtasks").copy(returnSection="project")){a.dispatch(WorkspaceMutation.RemoveSubtask(project.id,d.task),it)}
                    command=="end/rest"&&s.timer?.surface==TimerSurface.REST->write(next){a.decideFocus(FocusDecision.EndRest,it)}
                    command=="end/complete"&&s.timer?.surface==TimerSurface.FOCUS->write(next){a.decideFocus(if(s.timer.extensionStartedAt!=null)FocusDecision.FinishExtension else FocusDecision.CompleteEarly,it)}
                    command=="end/interrupt"&&s.timer?.surface==TimerSurface.FOCUS->write(next){a.decideFocus(FocusDecision.Interrupt(reason),it)}
                    command=="end/cancel"&&s.timer?.mayCancelRunning==true&&reason!=null->write(next){a.decideFocus(FocusDecision.Cancel(reason),it)}
                    command=="cancel/prepared"&&s.timer?.mayCancelUnstarted==true->write(next){a.decideFocus(FocusDecision.Cancel(),it)}
                    else->result(next)
                }}
            "report/target","report/minus","report/plus","report/down","report/up"->result(reportChange(s,d,action))
            "report/save"->{val pool=s.reportPool?:return result();val report=worldReport(s,d)?:return result()
                if(runCatching{report.validate(pool)}.isSuccess)write{a.submitReport(report,it)}else result()}
            "day/range"->result(d.copy(selectingRange=!d.selectingRange,startDay=d.endDay?:s.workspace?.today))
            "week/prev"->result(d.copy(calendarWeek=(d.calendarWeek+5).coerceAtMost(2600)))
            "week/next"->result(d.copy(calendarWeek=(d.calendarWeek-5).coerceAtLeast(0)))
            "style/classic"->{
                if(s.preferencesReadFailed)return result()
                a.updatePreferences{it.copy(interfaceStyle="classic")}
                result(if(d.section=="end")back(d) else d)
            }
            "file/import","file/export","account/open"->result(host=WorldHostAction(
                when(action){"file/import"->"file-import";"file/export"->"file-export";else->"account"}))
            "retry"->write{a.refreshWorkspace(it)}
            else->if(action.startsWith("day/")&&runCatching{LocalDate.parse(value)}.isSuccess)
                result(d.copy(startDay=if(d.selectingRange)d.startDay?:d.endDay?:value else value,endDay=value))else result()
        }
    }

    fun commitText(request:WorldHostAction,text:String,s:WorkspaceUiState,d:WorldWorkspaceDraft,a:WorkspaceActions):WorldWorkspaceOutcome{
        if(request.kind!="text"||pending(s,d))return WorldWorkspaceOutcome(d)
        val value=text.trim()
        fun invalid(zh:String,en:String)=WorldWorkspaceOutcome(d.copy(message=localized(s,zh,en)),request.copy(initial=text))
        if(request.id=="text/end-at"){
            val time=runCatching{LocalTime.parse(value)}.getOrNull()?.takeIf{it.second==0&&it.nano==0}
                ?:return invalid("请以时:分输入结束时间","Enter the time as HH:mm")
            val zone=ZoneId.systemDefault()
            val now=Instant.now().atZone(zone)
            var end=now.toLocalDate().atTime(time).atZone(zone)
            if(!end.isAfter(now))end=end.plusDays(1)
            return WorldWorkspaceOutcome(d.copy(endAt=end.toInstant().toEpochMilli(),message=""))
        }
        val note=request.id.startsWith("text/note-")
        if (value.isBlank()) return when {
            request.id == "text/birthday" -> invalid("请以月-日输入有效日期", "Enter a valid date as MM-DD")
            note -> invalid("请输入便签内容。", "Enter your note.")
            request.id.startsWith("text/project-") -> invalid("请输入项目名称。", "Enter a project name.")
            request.id.startsWith("text/habit-") -> invalid("请输入习惯名称。", "Enter a habit name.")
            else -> invalid("请输入任务名称。", "Enter a task name.")
        }
        val limit = if (note) 200 else 120
        if (value.length > limit) return invalid("最多可输入 ${limit} 个字符。", "Enter up to ${limit} characters.")
        val id=requestId()
        val mutation:WorkspaceMutation=when{
            request.id=="text/note-add"->WorkspaceMutation.AddNote(requestId(),value)
            request.id.startsWith("text/note-edit/")->WorkspaceMutation.RenameNote(request.id.removePrefix("text/note-edit/"),value)
            request.id.startsWith("text/project-edit/")->WorkspaceMutation.RenameProject(request.id.removePrefix("text/project-edit/"),value)
            request.id.startsWith("text/subtask-add/")->WorkspaceMutation.AddSubtask(request.id.removePrefix("text/subtask-add/"),requestId(),value)
            request.id.startsWith("text/subtask-edit/")->WorkspaceMutation.RenameSubtask(selectedProject(s,d)?.id?:return WorldWorkspaceOutcome(d),request.id.removePrefix("text/subtask-edit/"),value)
            request.id=="text/project-add"->WorkspaceMutation.CreateProject(requestId(),value,d.editBlueprint,
                listOf(WorkspaceMutation.NewSubtask(requestId(),localized(s,"第一件小事","First step"))))
            request.id=="text/habit-add"->WorkspaceMutation.CreateHabit(requestId(),value,d.editBlueprint,s.preferences.habitTargetRounds)
            request.id=="text/birthday"->{val date=runCatching{MonthDay.parse("--"+value)}.getOrNull()
                ?:return invalid("请以月-日输入有效日期","Enter a valid date as MM-DD")
                WorkspaceMutation.Birthday(true,date.monthValue,date.dayOfMonth)}
            else->return WorldWorkspaceOutcome(d)
        }
        a.dispatch(mutation,id)
        return WorldWorkspaceOutcome(d.copy(pending=id,message="",retryInput=request.copy(initial=text)))
    }
}
