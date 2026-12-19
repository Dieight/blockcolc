package com.blockcolc.presentation

import com.blockcolc.domain.countsAsFocusRound

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainTime
import com.blockcolc.focus.FocusProjection
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject

data class DailyTarget(val date:String,val target:Int,val enabled:Boolean,val completed:Int,val reached:Boolean){
    val isComplete get()=enabled&&target>0&&completed>=target
}
data class IntegritySettings(val enabled:Boolean,val excursions:Int,val thresholdSeconds:Int)
data class BirthdaySettings(val enabled:Boolean,val month:Int?,val day:Int?)
data class CountdownItem(val id:String,val title:String,val targetDate:String,val createdDate:String){
    fun json():JSONObject = JSONObject().put("id",id).put("title",title).put("targetDate",targetDate).put("createdDate",createdDate)
}
data class CountdownTrophyItem(
    val id:String,val title:String,val startDate:String,val endDate:String,val settledAt:String,val tier:String,
    val durationMs:Long,val completedRounds:Int,val activeDays:Int,val goalDays:Int,
    val buildingsCount:Int,val habitBuildingsCount:Int,val longestDayDate:String?,val longestDayMs:Long,
    val highlights:List<String>,
){
    fun json():JSONObject = JSONObject()
        .put("id",id).put("title",title).put("startDate",startDate).put("endDate",endDate)
        .put("settledAt",settledAt).put("tier",tier).put("durationMs",durationMs)
        .put("completedRounds",completedRounds).put("activeDays",activeDays).put("goalDays",goalDays)
        .put("buildingsCount",buildingsCount).put("habitBuildingsCount",habitBuildingsCount)
        .put("longestDayDate",longestDayDate?:JSONObject.NULL).put("longestDayMs",longestDayMs)
        .put("highlights",org.json.JSONArray(highlights))
}
object CountdownStageSummary {
    fun tierFor(durationMs:Long,completedRounds:Int,totalBuildings:Int):String = when {
        durationMs>=20L*60L*60L*1000L||completedRounds>=40||totalBuildings>=3 -> "gold"
        durationMs>=8L*60L*60L*1000L||completedRounds>=16||totalBuildings>=2 -> "silver"
        durationMs>=2L*60L*60L*1000L||completedRounds>=4||totalBuildings>=1 -> "bronze"
        else -> "stone"
    }
    fun compute(workspace:WorkspaceProjection,countdown:CountdownItem,settledAt:String):CountdownTrophyItem {
        val start=minOf(countdown.createdDate,countdown.targetDate)
        val end=maxOf(countdown.createdDate,countdown.targetDate)
        val rangeDays=workspace.days.filter{it.date in start..end}
        val durationMs=rangeDays.sumOf{it.durationMs}.coerceAtLeast(0L)
        val completedRounds=rangeDays.sumOf{it.completed}.coerceAtLeast(0)
        val activeDays=rangeDays.count{it.durationMs>0L||it.completed>0}
        val explicitGoals=workspace.dailyTargets.associateBy{it.date}
        val goalDays=rangeDays.count{day->
            val target=explicitGoals[day.date]
            if(target!=null)target.isComplete else day.goal>0&&day.completed>=day.goal
        }
        val longestDay=rangeDays.filter{it.durationMs>0L}.maxByOrNull{it.durationMs}
        val zone=runCatching{ZoneId.of(workspace.settings.timeZone)}.getOrDefault(ZoneId.systemDefault())
        val inRangeArchives=workspace.memories.archives.filter{archive->
            val completedAt=archive.completedAt
            val localDate=if(completedAt.isNullOrBlank())null else runCatching{DomainTime.localDate(completedAt,zone.id)}.getOrNull()
            localDate!=null&&localDate in start..end
        }
        val habitBuildings=inRangeArchives.count{it.cycleNumber!=null}
        val finiteBuildings=inRangeArchives.size-habitBuildings
        val highlights=inRangeArchives
            .sortedByDescending{it.completedAt.orEmpty()}
            .map{it.title.trim().take(80)}
            .filter{it.isNotEmpty()}
            .distinct()
            .take(4)
        return CountdownTrophyItem(
            id=countdown.id,
            title=countdown.title.trim().take(48),
            startDate=start,
            endDate=end,
            settledAt=settledAt,
            tier=tierFor(durationMs,completedRounds,inRangeArchives.size),
            durationMs=durationMs,
            completedRounds=completedRounds,
            activeDays=activeDays,
            goalDays=goalDays,
            buildingsCount=finiteBuildings,
            habitBuildingsCount=habitBuildings,
            longestDayDate=longestDay?.date,
            longestDayMs=longestDay?.durationMs?:0L,
            highlights=highlights,
        )
    }
}
data class WorkspaceSettings(val timeZone:String,val restWeekdays:List<Int>,val integrity:IntegritySettings,val birthday:BirthdaySettings,val environment:String)
data class ProjectDetails(val id:String,val structureLocked:Boolean,val habitTarget:Int?,val habitApplied:Int,val habitCycle:Int?,val awaitingBuilding:Boolean)
data class TimeTarget(val key:String,val projectId:String?,val taskId:String?,val projectTitle:String,val title:String?,val durationMs:Long,val unknown:Boolean)
data class DayStatistics(val date:String,val durationMs:Long,val completed:Int,val interrupted:Int,val goal:Int,val targets:List<TimeTarget>)
data class StatisticsRange(val start:String,val end:String,val durationMs:Long,val completed:Int,val interrupted:Int,val goal:Long,val activeDays:Int,val targets:List<TimeTarget>)
enum class WorkspaceDetails { PREPARING, READY, FAILED }
data class WorkspaceProjection(val today:String,val settings:WorkspaceSettings,val projects:List<ProjectDetails>,val dailyTargets:List<DailyTarget>,val days:List<DayStatistics>,val achievements:List<AchievementProgress> = emptyList(),val memories:WorldMemories=WorldMemories(emptyList(),emptyList(),emptyList()),val todayTimeline:TodayFocusTimeline?=null,val details:WorkspaceDetails=WorkspaceDetails.READY,val countdown:CountdownItem?=null,val countdownTrophies:List<CountdownTrophyItem> = emptyList(),val discoveryFlags:Set<String> = emptySet()){
    val todayGoal get()=dailyTargets.find{it.date==today}?:DailyTarget(today,8,true,days.find{it.date==today}?.completed?:0,false)
    fun range(first:String,last:String):StatisticsRange{
        LocalDate.parse(first);LocalDate.parse(last)
        val start=minOf(first,last);val end=maxOf(first,last);val selected=days.filter{it.date in start..end}
        val count=java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(start),LocalDate.parse(end))+1
        val goal=count*8+dailyTargets.filter{it.date in start..end}.sumOf{(if(it.enabled)it.target.toLong()else 0L)-8}
        val targets=selected.flatMap{it.targets}.groupBy{it.key}.values.map{values->values.first().copy(durationMs=values.sumOf{it.durationMs})}.filter{it.durationMs>0}.sortedByDescending{it.durationMs}
        return StatisticsRange(start,end,selected.sumOf{it.durationMs},selected.sumOf{it.completed},selected.sumOf{it.interrupted},goal,selected.count{it.durationMs>0},targets)
    }
    companion object {
        fun from(domain:DomainDocument,now:Long):WorkspaceProjection = from(domain.projectionJson(),now)
        fun from(s:JSONObject,now:Long):WorkspaceProjection = prepare(s,now).complete()

        /** Reads a detached, validated snapshot. The caller owns it and must
         * keep it read-only while the detail computation is in flight. */
        fun prepare(s:JSONObject,now:Long):WorkspacePreparation{
            fun rows(name:String)=s.getJSONArray(name).let{a->List(a.length()){a.getJSONObject(it)}}
            val calendar=s.getJSONObject("calendar");val zone=calendar.getString("timeZone");val today=DomainTime.localDate(DomainTime.format(now),zone)
            val integrity=s.getJSONObject("focusIntegrityPolicy");val birthday=s.getJSONObject("birthday")
            val settings=WorkspaceSettings(zone,calendar.getJSONArray("restWeekdays").let{a->List(a.length()){a.getInt(it)}},
                IntegritySettings(integrity.getBoolean("enabled"),integrity.getInt("maxEffectiveExcursions"),integrity.getInt("excursionThresholdSeconds")),
                BirthdaySettings(birthday.getBoolean("enabled"),if(birthday.isNull("month"))null else birthday.getInt("month"),if(birthday.isNull("day"))null else birthday.getInt("day")),
                s.getJSONObject("worldSettings").getString("environmentStyle"))
            val projects=rows("projects").map{p->val habit=p.optJSONObject("habit");ProjectDetails(p.getString("id"),p.getBoolean("subtaskStructureLocked"),
                habit?.getInt("targetRounds"),habit?.getJSONArray("completedFocusSessionIds")?.length()?:0,habit?.getInt("cycleNumber"),habit?.getBoolean("awaitingNextBuilding")==true)}
            data class Totals(var duration:Long=0,var completed:Int=0,var interrupted:Int=0)
            val totals=HashMap<String,Totals>()
            val sessionDates=HashMap<String,String>()
            val externalTime=HashMap<String,Map<String,Long>>()
            for(session in rows("focusHistory")){
                val interrupted=session.getString("status")=="interrupted"
                val date=if(interrupted)DomainTime.localDate(session.getString("interruptedAt"),session.getString("timeZoneAtStart"))
                    else session.getString("completedLocalDate")
                val id=session.getString("id")
                sessionDates[id]=date
                val day=totals.getOrPut(date){Totals()}
                val duration=session.getLong("actualDurationMs")
                if (session.has("external") && DomainTime.localDate(session.getString("startedAt"),zone)!=date) {
                    val segments = splitTimeByDay(DomainTime.millis(session.getString("startedAt")), duration, ZoneId.of(zone))
                    if (segments.size == 1 && segments.containsKey(date)) day.duration += duration
                    else {
                        externalTime[id] = segments
                        segments.forEach { (dayKey,ms) -> totals.getOrPut(dayKey){Totals()}.duration += ms }
                    }
                } else day.duration += duration
                if(interrupted)day.interrupted++ else if(countsAsFocusRound(session))day.completed++
            }
            val goals=rows("dailyGoals").map{g->DailyTarget(g.getString("date"),g.getInt("targetPomodoros"),g.getBoolean("enabled"),totals[g.getString("date")]?.completed?:0,!g.isNull("reachedAt"))}
            val goalsByDate=goals.associateBy{it.date}
            val dates=(totals.keys+goalsByDate.keys+today).sorted()
            val days=dates.map{date->
                val day=totals[date]
                DayStatistics(date,day?.duration?:0,day?.completed?:0,day?.interrupted?:0,
                    goalsByDate[date]?.let{if(it.enabled)it.target else 0}?:8,emptyList())
            }
            val countdown=s.optJSONObject("countdown")?.let{cd->
                CountdownItem(cd.getString("id"),cd.getString("title"),cd.getString("targetDate"),cd.getString("createdDate"))
            }
            val trophies=if(s.has("countdownTrophies"))rows("countdownTrophies").map{t->
                val hl=t.getJSONArray("highlights")
                CountdownTrophyItem(
                    t.getString("id"),t.getString("title"),t.getString("startDate"),t.getString("endDate"),
                    t.getString("settledAt"),t.getString("tier"),t.getLong("durationMs"),t.getInt("completedRounds"),
                    t.getInt("activeDays"),t.getInt("goalDays"),t.getInt("buildingsCount"),t.getInt("habitBuildingsCount"),
                    if(t.isNull("longestDayDate"))null else t.getString("longestDayDate"),t.getLong("longestDayMs"),
                    List(hl.length()){hl.getString(it)},
                )
            }else emptyList()
            val discoveries=if(s.has("discoveryFlags"))s.getJSONArray("discoveryFlags").let{a->(0 until a.length()).map{a.getString(it)}.toSet()}else emptySet()
            return WorkspacePreparation(WorkspaceProjection(today,settings,projects,goals,days,details=WorkspaceDetails.PREPARING,countdown=countdown,countdownTrophies=trophies,discoveryFlags=discoveries),s,sessionDates,externalTime)
        }
        private fun splitTimeByDay(start: Long, duration: Long, zone: ZoneId): Map<String,Long> {
            var cursor = start
            val end = start + duration
            val slices = linkedMapOf<String,Long>()
            while (cursor < end) {
                val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
                val boundary = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val stop = minOf(end, boundary)
                slices[date.toString()] = stop - cursor
                cursor = stop
            }
            return slices
        }
    }
}

/** Date and goal totals come from verified history. Attribution and world
 * memories can then be computed independently from the same snapshot. */
class WorkspacePreparation internal constructor(val summary:WorkspaceProjection,private val state:JSONObject,private val sessionDates:Map<String,String>,
    private val externalTime:Map<String,Map<String,Long>>){
    fun complete():WorkspaceProjection{
        val attribution=FocusProjection.reportedAttribution(state).getJSONArray("sessions").let{a->List(a.length()){a.getJSONObject(it)}}
        val byDate=HashMap<String,MutableList<Pair<JSONObject,Long>>>()
        for (entry in attribution) {
            val id = entry.getString("sessionId")
            val segments = externalTime[id]
            if (segments == null) byDate.getOrPut(sessionDates.getValue(id)){arrayListOf()}.add(entry to FocusProjection.reportedDuration(entry))
            else segments.forEach { (day,ms) -> byDate.getOrPut(day){arrayListOf()}.add(entry to ms) }
        }
        val days=summary.days.map{day->
            val targets=byDate[day.date].orEmpty().groupBy{(a,_)->if(a.getString("kind")=="unallocated")"unknown" else a.getString("kind")+":"+a.getString("targetId")}.map{(key,items)->
                val first=items.first().first;val unknown=first.getString("kind")=="unallocated"
                TimeTarget(key,if(first.isNull("projectId"))null else first.getString("projectId"),if(first.isNull("subtaskId"))null else first.getString("subtaskId"),
                    first.getString("projectTitle"),if(first.isNull("targetTitle"))null else first.getString("targetTitle"),items.sumOf{it.second},unknown)
            }.sortedByDescending{it.durationMs}
            day.copy(targets=targets)
        }
        return summary.copy(days=days,achievements=AchievementProjection.from(state),memories=WorldMemoryProjection.from(state,attribution),
            todayTimeline=TodayFocusProjection.from(state,summary.today,attribution),details=WorkspaceDetails.READY)
    }
}
