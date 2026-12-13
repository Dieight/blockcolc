package com.blockcolc.preview.world

import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.storage.PlanMode
import com.blockcolc.world.WorldInterfaceObject
import com.blockcolc.world.WorldInterfaceRole
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceTimeScale
import com.blockcolc.world.WorldInterfaceSite
import java.time.LocalDate
import java.util.Locale

/** A question about this round cannot be answered on behalf of a later one. */
internal data class WorldFocusBoundary(
    val plan: String?, val phase: TimerSurface, val due: String?, val completed: Int, val extension: String?
) {
    constructor(timer: TimerPresentation): this(
        timer.planId, timer.surface, timer.deadline, timer.completedRounds, timer.extensionStartedAt
    )
    fun matches(timer: TimerPresentation?) = timer != null && plan == timer.planId &&
        phase == timer.surface && due == timer.deadline && completed == timer.completedRounds &&
        extension == timer.extensionStartedAt
}

/** Ephemeral choices. The SQLite actor remains the sole owner of plans, notes and progress. */
internal data class WorldWorkspaceDraft(
    val section:String="", val offset:Int=0, val project:String?=null, val task:String?=null,
    val mode:PlanMode=PlanMode.ROUNDS, val rounds:Int=1, val endAt:Long?=null,
    val note:String?=null, val report:ReportDraft?=null, val target:Int=0,
    val startDay:String?=null, val endDay:String?=null, val calendarWeek:Int=0, val selectingRange:Boolean=false,
    val setting:String="", val confirm:String="", val pending:String?=null, val message:String="",
    val returnSection:String="", val reason:String?=null, val retryInput:WorldHostAction?=null,
    val quickMinutes:Int?=null, val previewMinutes:Int?=null, val armed:Boolean=false, val fromOverview:Boolean=false,
    val galleryBuilding:String?=null, val galleryPeriod:Boolean=false, val galleryOrigin:String?=null,
    val countdownName:String?=null, val startingQuick:Boolean=false,
    val confirmOrigin:String="", val focusBoundary:WorldFocusBoundary?=null,
    val editBlueprint:String="builtin-small-workshop", val createHabit:Boolean=false, val roomItem:String?=null,
)

internal data class WorldFriendRow(val id:String,val name:String,val status:String,val sharedTime:String="")
internal data class WorldHostAction(val kind:String,val id:String="",val label:String="",val initial:String="")
internal data class WorldWorkspaceOutcome(val draft:WorldWorkspaceDraft,val host:WorldHostAction?=null)

private const val PAGE_SIZE=4

// A compact pane scrolls as one list. Splitting it before choosing a surface
// would make the six exit reasons look like a long, paged collection.
internal const val WORLD_CHOICE_LIMIT = 7
internal fun isWorldChoiceSection(section: String) = when (section) {
    "owner", "subtasks", "subtask", "end", "reasons", "setting", "settings-group",
    "furniture", "blueprints" -> true
    else -> false
}
internal fun worldTextPages(text:String):List<String>{
    if(text.isEmpty())return listOf("")
    val breaks=java.text.BreakIterator.getCharacterInstance(Locale.ROOT)
    breaks.setText(text)
    val pages=ArrayList<String>()
    var start=0
    var count=0
    var last=breaks.next()
    while(last!=java.text.BreakIterator.DONE){
        count++
        if(count==36){pages+=text.substring(start,last);start=last;count=0}
        last=breaks.next()
    }
    if(start<text.length)pages+=text.substring(start)
    return pages
}
/** An exact finish keeps counting down before the first round and between rounds.
 * This is a display clock only: it must not put a saved plan in the running state. */
internal fun TimerPresentation.worldClockOrigin(): Long? = when (surface) {
    TimerSurface.FOCUS -> extensionStartedAt ?: deadline
    TimerSurface.REST, TimerSurface.PREPARED, TimerSurface.WAITING -> deadline
    else -> null
}?.let(DomainTime::millis)

internal fun worldClock(ms:Long):String{
    val seconds=(ms.coerceAtLeast(0)+999)/1000
    return "%02d:%02d".format(Locale.ROOT,seconds/60,seconds%60)
}
internal fun selectedProject(s:WorkspaceUiState,d:WorldWorkspaceDraft)=
    s.choices.find{it.id==d.project}?:s.choices.find{it.id==s.activeProject}?:s.choices.firstOrNull()
internal fun quickDuration(s:WorkspaceUiState,d:WorldWorkspaceDraft):Int =
    d.previewMinutes?:d.quickMinutes?:if(selectedProject(s,d)?.habit==true)s.preferences.habitFocusMinutes else s.preferences.focusMinutes
internal fun selectedTask(p:ProjectChoice?,d:WorldWorkspaceDraft)=p?.tasks?.find{it.id==d.task}?:p?.tasks?.firstOrNull()
internal fun worldReport(s:WorkspaceUiState,d:WorldWorkspaceDraft):ReportDraft?{
    val pool=s.reportPool?:return null
    d.report?.takeIf{it.planId==pool.planId}?.let{return it}
    val target=pool.targets.firstOrNull()
    return if(pool.mode==PlanMode.ROUNDS&&target?.taskId!=null)
        ReportDraft(pool.planId,listOf(TaskAllocation(target.projectId,target.taskId!!,target.progress,pool.totalRounds)))
    else ReportDraft(pool.planId)
}
private class Objects(val s:WorkspaceUiState,val d:WorldWorkspaceDraft){
    val list=mutableListOf<WorldInterfaceObject>()
    fun tr(zh:String,en:String)=if(s.preferences.language=="en")en else zh
    fun name(key:String)=s.uiResources?.text(s.preferences.language,key)?:key
    fun item(id:String,text:String,value:String="",role:WorldInterfaceRole=WorldInterfaceRole.ENTRY,
             active:Boolean=true,level:Int=0,selected:Boolean=false,action:String=id,rangeStart:Boolean=false,rangeEnd:Boolean=false){
        list+=WorldInterfaceObject(id,role,text,value,if(active)action else null,level.coerceIn(0,4),selected,rangeStart,rangeEnd)
    }
    fun display(text:String,value:String="")=item("display",text,value,WorldInterfaceRole.DISPLAY,false)
    fun action(id:String,zh:String,en:String,value:String="",enabled:Boolean=true)=
        item(id,tr(zh,en),value,WorldInterfaceRole.ACTION,enabled)
    fun back()=action("back","返回","Back")
    fun <T> entries(items:List<T>,draw:(T,Int)->Unit){
        if (items.size <= WORLD_CHOICE_LIMIT && isWorldChoiceSection(d.section)) {
            items.forEachIndexed { index, item -> draw(item, index) }
            return
        }
        val offset=d.offset.coerceIn(0,((items.size-1).coerceAtLeast(0)/PAGE_SIZE)*PAGE_SIZE)
        items.drop(offset).take(PAGE_SIZE).forEachIndexed{i,it->draw(it,offset+i)}
        if(offset>0)action("prev","上一处","Previous")
        if(offset+PAGE_SIZE<items.size)action("next","下一处","Next")
    }
}

internal object WorldWorkspaceProjection {
    fun scene(page:String,s:WorkspaceUiState,draft:WorldWorkspaceDraft,now:Long,
              friends:List<WorldFriendRow> = emptyList(),friendsEnabled:Boolean=false):WorldInterfaceScene {
        val b=Objects(s,draft)
        val report=page=="timer"&&s.reportPool!=null&&draft.section !in setOf("end","reasons","confirm")
        val site=when{
            report&&draft.section != "overview"->WorldInterfaceSite.REPORT
            page=="tasks"->WorldInterfaceSite.TASKS
            page=="statistics"->WorldInterfaceSite.STATISTICS
            page=="friends"->WorldInterfaceSite.FRIENDS
            page=="settings"->WorldInterfaceSite.SETTINGS
            page=="study"->WorldInterfaceSite.STUDY
            else->WorldInterfaceSite.CLOCK
        }
        val section=draft.section
        val gallery=if(page=="statistics" && section in setOf("gallery", "gallery-detail")) WorldBuildingGallery(s,draft.galleryBuilding,if (draft.galleryPeriod) draft.statisticsRange(s) else null, includeFoundations = draft.galleryOrigin == "overview") else null
        when{
            section=="confirm"->{b.display(b.tr("确认操作","Confirm action"),draft.message);b.action("confirm/yes","确认","Confirm");b.action("confirm/no","取消","Cancel")}
            section=="reasons"->{b.display(b.tr("离开原因","Reason for ending"));b.entries(FocusEndReason.entries){reason,_->b.action("reason/"+reason.key,reasonZh(reason),reasonEn(reason))};b.back()}
            section=="end"->{b.display(b.tr("专注操作","Focus controls"));val timer=s.timer
                if(timer?.surface==TimerSurface.REST)b.action("end/rest","结束休息","End break")
                else {
                    b.action("end/complete",if(timer?.extensionStartedAt!=null)"完成加时"else"提前完成本轮",if(timer?.extensionStartedAt!=null)"Finish overtime"else"Finish round early")
                    if(timer?.extensionStartedAt==null)b.action("end/interrupt","中断本轮","Interrupt round")
                }
                if(timer?.mayCancelRunning==true && timer.extensionStartedAt==null)b.action("end/cancel","取消整个计划","Cancel plan")
                b.action("style/classic","经典界面","Classic");b.back()}
            section=="plan"->timer(b,now)
            section=="owner"->{b.display(b.tr("选择施工项目","Choose a project"));b.entries(s.choices){p,_->b.item("owner/"+p.id,p.title,if(p.habit)b.tr("习惯","Habit")else"",selected=p.id==selectedProject(s,draft)?.id)};b.back()}
            section=="subtasks"->{val p=selectedProject(s,draft);b.display(p?.title?:b.tr("小任务","Subtasks"))
                if(draft.returnSection=="project"&&p!=null){
                    b.entries(s.projects.find{it.id==p.id}?.tasks.orEmpty()){t,_->b.item("inspect-task/"+t.id,t.title,"${t.progress/100}%")}
                    if(s.workspace?.projects?.find{it.id==p.id}?.structureLocked==false)b.action("text/subtask-add","新增小任务","Add subtask")
                }else b.entries(p?.tasks.orEmpty()){t,_->b.item("task/"+t.id,t.title,"${t.progress/100}%",selected=t.id==selectedTask(p,draft)?.id)}
                b.back()}
            section=="subtask"->{val p=selectedProject(s,draft);val t=s.projects.find{it.id==p?.id}?.tasks?.find{it.id==draft.task}
                b.display(t?.title?:b.tr("小任务","Subtask"),t?.let{"${it.progress/100}%"}?:"")
                if(t!=null){b.action("text/subtask-edit","重命名小任务","Rename subtask")
                    if(s.workspace?.projects?.find{it.id==p?.id}?.structureLocked==false)b.action("subtask/delete","删除小任务","Delete subtask")}
                b.back()}
            section=="new-project"->{val blueprint=s.blueprints.items.find{it.id==draft.editBlueprint}
                b.display(if(draft.createHabit)b.tr("创建习惯任务","New habit")else b.tr("创建大型任务","New project"))
                b.action("open/blueprints","选择建筑图纸","Choose blueprint",blueprint?.let{if(it.localized)b.name(it.displayName)else it.displayName}?:"")
                if(draft.createHabit)b.action("text/habit-add","输入习惯名称","Enter habit name")else b.action("text/project-add","输入项目名称","Enter project name");b.back()}
            section=="blueprints"->{b.display(b.tr("建筑图纸","Building blueprints"))
                b.entries(s.blueprints.items.filter{it.selectable}){item,_->b.item("blueprint/"+item.id,if(item.localized)b.name(item.displayName)else item.displayName,
                    "${item.width}×${item.depth}×${item.height}",selected=item.id==draft.editBlueprint)};b.back()}
            section=="furniture"->{val owned=s.workspace?.achievements?.let{RoomPresentationProjection.from(it)}
                val item=owned?.owned?.find{it.item.id==draft.roomItem};val placed=owned?.placed?.find{it.owned.item.id==draft.roomItem}
                b.display(item?.item?.let{b.tr(it.title,it.englishTitle)}?:b.tr("书房陈设","Furniture"),placed?.slot?.mount?.let{
                    when(it){RoomMount.DESK->b.tr("桌面","Desk");RoomMount.SHELF->b.tr("书架","Shelf");RoomMount.FLOOR->b.tr("地面","Floor");RoomMount.WALL->b.tr("墙面","Wall")}}
                    ?:b.tr("等待书架","Awaiting bookcase"))
                if(placed!=null)b.action("room/inspect","查看摆放位置","View placement")
                if(item!=null)b.item("achievement/"+item.item.achievementId,b.tr("获得成就","Achievement"),item.unlockedAt?.take(10)?:"");b.back()}
            section=="notes"->{b.display(b.tr("便签","Notes"),s.notes.size.toString());b.entries(s.notes){n,_->b.item("select-note/"+n.id,n.text,if(n.completed)"✓"else"",selected=n.completed)};b.action("text/note-add","写一条便签","Write a note");b.back()}
            section=="note"->{val n=s.notes.find{it.id==draft.note}
                val pages=worldTextPages(n?.text.orEmpty());val index=draft.offset.coerceIn(0,pages.lastIndex)
                b.display(if(pages.size==1)b.tr("便签","Note")else "${index+1} / ${pages.size}",pages[index])
                if(index>0)b.action("note/previous","前一段","Previous passage")
                if(index<pages.lastIndex)b.action("note/next","后一段","Next passage")
                if(n!=null){b.action("note/toggle",if(n.completed)"恢复便签"else"完成便签",if(n.completed)"Reopen note"else"Complete note");b.action("text/note-edit","编辑便签","Edit note");b.action("note/delete","删除便签","Delete note")};b.back()}
            section=="projects"->{b.display(b.tr("任务总览","Projects"));b.entries(s.choices){p,_->b.item("select-project/"+p.id,p.title,if(p.habit)b.tr("习惯","Habit")else"",selected=p.id==s.activeProject)};b.back()}
            section=="project"->{val p=selectedProject(s,draft);b.display(p?.title?:b.tr("施工清单","Construction"))
                b.action("view/building","查看建筑","View building");b.action("open/subtasks","施工清单","Subtasks");b.action("text/project-edit","重命名","Rename")
                if(s.planId==null&&p?.id!=s.activeProject)b.action("project/switch","切换项目","Select project");b.back()}
            section=="goal"->{val goal=s.workspace?.todayGoal;b.display(b.tr("今日目标","Daily goal"),"${goal?.completed?:0}/${goal?.target?:0}")
                b.action("goal/down","减少一轮","One fewer");b.action("goal/up","增加一轮","One more");b.back()}
            section=="achievements"->{b.display(b.tr("成就","Achievements"));b.entries(s.workspace?.achievements.orEmpty()){a,_->b.item("achievement/"+a.definition.id,b.name(a.definition.title),"${a.progress}/${a.definition.target}",level=if(a.unlocked)4 else 1)};b.back()}
            section=="achievement"->{val a=s.workspace?.achievements?.find{it.definition.id==draft.setting}
                b.display(a?.let{b.name(it.definition.title)}?:b.tr("成就","Achievement"),a?.let{b.name(it.definition.description)}?:"")
                if(a!=null)b.item("earned",a.unlockedAt?:b.tr("进度","Progress"),"${a.progress}/${a.definition.target}",WorldInterfaceRole.METER,false,if(a.unlocked)4 else 1)
                b.action("nav/study","室内视角","Study");b.back()}
            section=="backups"->{b.display(b.tr("本地备份","Backups"));b.action("file/import","导入备份","Import backup");b.action("file/export","导出 JSON","Export JSON")
                b.entries(s.roots){root,_->b.item("restore/"+root.id,root.date?:root.id,root.reason)};b.back()}
            section=="totals"->{val w=s.workspace;val end=draft.endDay?:w?.today
                val range=if(w!=null&&end!=null)w.range(draft.startDay?:end,end)else null
                b.display(b.tr("投入记录","Contributions"),"${range?.completed?:0} / ${range?.goal?:0}")
                b.entries(range?.targets.orEmpty()){a,i->b.item("total/"+i,a.title?:a.projectTitle,"${a.durationMs/60000} min",WorldInterfaceRole.METER,false)};b.back()}
            section=="settings-group"||section=="setting"->WorldSettingsObjects.project(b.s,b.d,b.list)
            gallery!=null->b.list.addAll(gallery.objects(section == "gallery-detail"))
            section=="overview"->overview(b)
            report->{report(b);b.action("overview/open","聚落","Settlement")}
            site==WorldInterfaceSite.CLOCK->timer(b,now)
            site==WorldInterfaceSite.TASKS->{val p=selectedProject(s,draft);b.display(b.tr("任务","Tasks"),p?.title?:"")
                b.action("open/projects","施工清单","Construction list");b.action("open/goal","今日目标","Daily goal",s.workspace?.todayGoal?.let{"${it.completed}/${it.target}"}?:"")
                if(s.preferences.quickNotesEnabled)b.action("open/notes","便签","Notes",s.notes.size.toString())
                b.action("village/plan","聚落规划","Plan settlement",enabled = !s.busy && s.planId == null)
                b.action("new/project","创建大型任务","New project");b.action("new/habit","创建习惯任务","New habit")}
            site==WorldInterfaceSite.STATISTICS->calendar(b)
            site==WorldInterfaceSite.STUDY->{val owned=RoomPresentationProjection.from(s.workspace?.achievements.orEmpty()).owned;b.display(b.tr("书房","Study"),owned.size.toString())
                b.entries(owned){f,_->b.item("furniture/"+f.item.id,b.tr(f.item.title,f.item.englishTitle),f.unlockedAt?.take(10)?:"")}
                b.action("open/achievements","成就","Achievements");b.action("gesture/back","返回","Back")}
            site==WorldInterfaceSite.FRIENDS->{b.display(b.tr("好友","Friends"),if(!friendsEnabled)b.tr("尚未登录","Signed out")
                    else if(friends.isEmpty())b.tr("暂无好友","No friends yet")else friends.size.toString());b.entries(friends){f,_->b.item("friend/"+f.id,f.name,f.status+" "+f.sharedTime)}
                if (friendsEnabled) b.action("friends/manage", "好友设置与来访", "Visits & friend settings")
                b.action("account/open",if(friendsEnabled)"账户与好友"else"登录账户",if(friendsEnabled)"Account & friends"else"Sign in")}
            else->{b.display(b.tr("设置","Settings"));b.action("style/classic","经典界面","Classic");b.action("settings/appearance","外观与阅读","Appearance")
                b.action("settings/timing","计时与计划","Focus & plans");b.action("settings/world","聚落与画面","Settlement");b.action("settings/extras","附加功能","Extras");b.action("open/backups","本地备份","Backups")}
        }
        if(draft.message.isNotBlank()&&section!="confirm")b.item("message",draft.message,role=WorldInterfaceRole.METER,active=false)
        if(page=="timer"&&section.isEmpty())s.timer?.integrityNotice?.let{notice->
            b.item("clock/integrity",if(notice.stopped)b.tr("本轮已中断","Focus interrupted")else b.tr("专注离开次数","Focus interruptions"),
                "${notice.count} / ${notice.limit}",WorldInterfaceRole.METER,active=false)
        }
        if(s.error!=null||s.refreshRequired)b.action("retry","重试显示","Retry")
        val shot=when{
            gallery!=null->WorldInterfaceShot.GALLERY
            section=="overview"->WorldInterfaceShot.OVERVIEW
            section.isNotEmpty() && section!="plan"->WorldInterfaceShot.STANDARD
            report->WorldInterfaceShot.REPORT
            page!="timer"->WorldInterfaceShot.STANDARD
            s.timer?.surface==TimerSurface.FOCUS->WorldInterfaceShot.FOCUS
            s.timer?.surface==TimerSurface.REST->WorldInterfaceShot.REST
            draft.armed||s.timer?.surface in setOf(TimerSurface.PREPARED,TimerSurface.WAITING)->WorldInterfaceShot.ARMED
            else->WorldInterfaceShot.QUICK
        }
        val project=s.timer?.projectId?:selectedProject(s,draft)?.id
        val buildings=s.workspace?.memories?.buildings.orEmpty()
        val subject=buildings.firstOrNull{it.projectId==project&&it.active}?:buildings.lastOrNull{it.projectId==project}
        val scale = if ((shot == WorldInterfaceShot.QUICK || shot == WorldInterfaceShot.ARMED) &&
            s.timer?.surface == TimerSurface.IDLE && !draft.startingQuick) {
            WorldInterfaceTimeScale(quickDuration(s, draft), 1, 180, 1)
        } else null
        val title=when(site){
            WorldInterfaceSite.CLOCK->if(shot==WorldInterfaceShot.OVERVIEW)b.tr("聚落总览","Settlement")else subject?.title?:b.tr("计时","Timer")
            WorldInterfaceSite.TASKS->b.tr("任务","Tasks")
            WorldInterfaceSite.STATISTICS->b.tr("专注记录","Focus history")
            WorldInterfaceSite.FRIENDS->b.tr("好友","Friends")
            WorldInterfaceSite.SETTINGS->b.tr("设置","Settings")
            WorldInterfaceSite.STUDY->b.tr("书房","Study")
            WorldInterfaceSite.REPORT->b.tr("专注汇报","Focus report")
        }
        return WorldInterfaceScene(site,title,b.list,shot,scale,gallery?.current?.id?:subject?.id?:project)
    }
    private fun overview(b:Objects){
        val workspace = b.s.workspace
        val durations = workspace?.let {
            val today = LocalDate.parse(it.today)
            val days = it.days.associateBy { day -> day.date }
            (6 downTo 0).map { offset -> days[today.minusDays(offset.toLong()).toString()]?.durationMs ?: 0L }
        }.orEmpty()
        val largest = durations.maxOrNull()?.coerceAtLeast(1) ?: 1L
        val activity = durations.map { if (it == 0L) 0 else ((it * 4 + largest - 1) / largest).toInt() }
        val minutes = durations.sum() / 60_000
        val value = when {
            durations.isEmpty() -> "—"
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
        b.list += WorldInterfaceObject("overview/summary", WorldInterfaceRole.DISPLAY, b.tr("近七日专注", "Focus this week"),
            value, action = "nav/statistics", samples = activity)
        for (destination in worldDestinations) {
            b.action(destination.action, destination.chinese, destination.english)
        }
        b.action("overview/back", "计时", "Timer")
    }

    private fun timer(b:Objects,now:Long){
        val s=b.s;val t=s.timer;val p=selectedProject(s,b.d);val task=selectedTask(p,b.d)
        val running=t?.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST)
        val origin = t?.worldClockOrigin()
        val time=when{
            origin != null && t?.extensionStartedAt != null -> (now - origin).coerceAtLeast(0)
            origin != null -> (origin - now).coerceAtLeast(0)
            t?.surface==TimerSurface.IDLE->quickDuration(s,b.d)*60000L
            else->t?.remainingMs?:s.preferences.focusMinutes*60000L
        }
        val phase=when(t?.surface){
            TimerSurface.FOCUS->if(t.extensionStartedAt!=null)b.tr("加时专注","Overtime")else b.tr("专注中","Focusing")
            TimerSurface.REST->b.tr("休息中","Break")
            TimerSurface.WAITING->b.tr("剩余专注总时间","Remaining focus")
            else->task?.title?:p?.title?:b.tr("计时","Timer")
        }
        val phaseId=if(t?.extensionStartedAt!=null)"extension"else (t?.surface?:TimerSurface.IDLE).name.lowercase(Locale.ROOT)
        val adopted=t?.taskTitle?:s.choices.find{it.id==t?.projectId}?.title
        val idle=t?.surface==TimerSurface.IDLE
        val clockAction = when {
            running -> "open/end"
            idle || t?.surface == TimerSurface.PREPARED -> "open/plan"
            else -> "clock"
        }
        b.item("clock/"+phaseId,if(t?.planId==null)phase else adopted?:phase,worldClock(time),WorldInterfaceRole.DISPLAY,
            active=t!=null && !b.d.startingQuick,action=clockAction)
        if (running) return
        if (idle) {
            if (b.d.armed) {
                b.action("timer/start", "进入专注", "Enter focus", enabled = p?.canStart == true && !b.d.startingQuick)
            } else {
                b.item("clock/scale", b.tr("滑动调时", "Slide to set"), quickDuration(s,b.d).toString(), WorldInterfaceRole.ENTRY, action="time/arm")
            }
            val completed = s.workspace?.takeIf { it.details == WorkspaceDetails.READY }
                ?.memories?.buildings?.count { it.status == "monument" || it.progress >= 10_000 }
            val summary = completed?.let { b.tr("已落成 $it 座", if (it == 1) "1 completed building" else "$it completed buildings") }.orEmpty()
            b.item("clock/info", b.tr("聚落", "Settlement"), summary, WorldInterfaceRole.ENTRY, action="overview/open")
        } else {
            val planOwner=s.choices.find{it.id==t?.projectId}
            b.action("timer/start",if(t?.surface==TimerSurface.WAITING)"开始下一轮"else"进入专注",if(t?.surface==TimerSurface.WAITING)"Next round"else"Enter focus",
                enabled=t?.surface in setOf(TimerSurface.PREPARED,TimerSurface.WAITING)&&planOwner?.canStart==true)
            b.action("overview/open","聚落","Settlement")
            if(t?.mayCancelUnstarted==true)b.action("cancel/prepared","取消计划","Cancel plan")
        }
    }
    private fun report(b:Objects){
        val pool=b.s.reportPool?:return;val d=worldReport(b.s,b.d)?:return
        val index=b.d.target.coerceIn(0,(pool.targets.size-1).coerceAtLeast(0));val t=pool.targets.getOrNull(index)
        b.item("report/face",b.tr("专注汇报","Focus report"),"${d.allocated}/${pool.totalRounds}",WorldInterfaceRole.DISPLAY,false)
        if(t!=null){
            val a=d.tasks.find{it.taskId==t.taskId};val h=d.habits.find{it.projectId==t.projectId}
            b.item("report/target",t.title,if(t.taskId==null)"${h?.rounds?:0}"else"${(a?.progress?:t.progress)/100}%",WorldInterfaceRole.ENTRY,pool.targets.size>1)
            if(pool.mode!=PlanMode.ROUNDS){b.action("report/minus","减少轮数","One fewer");b.action("report/plus","增加轮数","One more")}
            if(t.taskId!=null){b.action("report/down","减少进度","Less progress");b.action("report/up","增加进度","More progress")}
        }
        b.action("report/save",if(pool.mode==PlanMode.ROUNDS)"提交推进"else"一次提交本次推进","Submit report",enabled=runCatching{d.validate(pool)}.isSuccess)
    }
    private fun calendar(b:Objects){
        val w=b.s.workspace?:return;val today=LocalDate.parse(w.today)
        val end=today.minusWeeks(b.d.calendarWeek.coerceAtLeast(0).toLong());val start=end.minusDays(34)
        val selected=b.d.endDay?:w.today;val first=b.d.startDay?:selected
        val low=minOf(first,selected);val high=maxOf(first,selected)
        val range=w.range(low,high)
        val dates=if(low==high)low.substring(5) else "${low.substring(5)} → ${high.substring(5)}"
        b.display(b.tr("专注热力图","Focus calendar"),"$dates · ${range.durationMs/60000} min")
        val days=w.days.associateBy{it.date}
        repeat(35){i->val day=start.plusDays(i.toLong());val key=day.toString();val ms=days[key]?.durationMs?:0
            val level=when{ms==0L->0;ms<10800000L->1;ms<21600000L->2;ms<32400000L->3;else->4}
            b.item("day/"+key,day.dayOfMonth.toString(),key,WorldInterfaceRole.CELL,level=level,selected=key in low..high,
                rangeStart=key==low,rangeEnd=key==high)}
        b.action("gallery/open", "全部建筑", "All buildings")
        b.action("open/totals", "投入记录", "Contributions")
        b.action("open/achievements", "成就", "Achievements")
        b.action("week/prev", "前五周", "Previous five weeks")
        if (b.d.calendarWeek > 0) b.action("week/next", "后五周", "Next five weeks")
        b.action("day/range", "日期范围", "Date range")
    }
    fun activate(action:String,page:String,s:WorkspaceUiState,draft:WorldWorkspaceDraft,actions:WorkspaceActions,now:Long)=
        WorldWorkspaceActions.activate(action,page,s,draft,actions,now)
    fun commitText(request:WorldHostAction,text:String,s:WorkspaceUiState,draft:WorldWorkspaceDraft,actions:WorkspaceActions)=
        WorldWorkspaceActions.commitText(request,text,s,draft,actions)
    fun reconcile(s:WorkspaceUiState,draft:WorldWorkspaceDraft)=WorldWorkspaceActions.reconcile(s,draft)
    private fun reasonZh(r:FocusEndReason)=listOf("外部打扰","任务受阻","疲劳","优先级变化","设备或应用问题","其他")[r.ordinal]
    private fun reasonEn(r:FocusEndReason)=listOf("Interruption","Blocked task","Fatigue","Changed priority","Device issue","Other")[r.ordinal]
}
