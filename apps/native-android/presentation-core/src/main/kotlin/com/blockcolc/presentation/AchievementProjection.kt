package com.blockcolc.presentation

import com.blockcolc.domain.HolidayDates
import com.blockcolc.domain.countsAsFocusRound
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class AchievementDefinition(
    val id:String,
    val title:String,
    val description:String,
    val metric:String,
    val target:Int,
    val unit:String,
    val hidden:Boolean=false,
    val hint:String="",
)
data class AchievementProgress(val definition:AchievementDefinition,val progress:Int,val unlocked:Boolean,val unlockedAt:String?)

/** Derived only from retained facts. Dates are the frozen completion dates;
 * no new product counters, clock-dependent awards or inferred timestamps. */
object AchievementProjection {
    val definitions=listOf(
        // Original 20 furniture-linked achievements (kept in order for oracle parity)
        AchievementDefinition("focus-first","第一块基石","完成第一轮专注","completed-rounds",1,"轮"),
        AchievementDefinition("focus-ten","渐入佳境","累计完成 10 轮专注","completed-rounds",10,"轮"),
        AchievementDefinition("focus-fifty","日积月累","累计完成 50 轮专注","completed-rounds",50,"轮"),
        AchievementDefinition("focus-hundred","百轮成形","累计完成 100 轮专注","completed-rounds",100,"轮"),
        AchievementDefinition("time-hour","投入一小时","累计记录 60 分钟实际专注","focus-minutes",60,"分钟"),
        AchievementDefinition("time-ten-hours","十小时的形状","累计记录 600 分钟实际专注","focus-minutes",600,"分钟"),
        AchievementDefinition("time-twenty-five-hours","长路有光","累计记录 1500 分钟实际专注","focus-minutes",1500,"分钟"),
        AchievementDefinition("building-first","初见落成","完成第一栋普通或习惯建筑","buildings",1,"栋"),
        AchievementDefinition("building-five","聚落初成","累计完成 5 栋普通或习惯建筑","buildings",5,"栋"),
        AchievementDefinition("building-ten","十景相连","累计完成 10 栋普通或习惯建筑","buildings",10,"栋"),
        AchievementDefinition("days-seven","七日足迹","在 7 个不同日期完成专注，无需连续","focus-days",7,"天"),
        AchievementDefinition("days-thirty","三十日留痕","在 30 个不同日期完成专注，无需连续","focus-days",30,"天"),
        AchievementDefinition("focus-two-fifty","聚沙成塔","累计完成 250 轮专注","completed-rounds",250,"轮"),
        AchievementDefinition("focus-five-hundred","五百次出发","累计完成 500 轮专注","completed-rounds",500,"轮"),
        AchievementDefinition("time-fifty-hours","五十小时的积累","累计记录 3000 分钟实际专注","focus-minutes",3000,"分钟"),
        AchievementDefinition("time-hundred-hours","百小时工坊","累计记录 6000 分钟实际专注","focus-minutes",6000,"分钟"),
        AchievementDefinition("building-twenty-five","小镇落成","累计完成 25 栋普通或习惯建筑","buildings",25,"栋"),
        AchievementDefinition("days-hundred","百日足迹","在 100 个不同日期完成专注，无需连续","focus-days",100,"天"),
        AchievementDefinition("habit-buildings-three","习惯成景","累计完成 3 栋习惯建筑","habit-buildings",3,"栋"),
        AchievementDefinition("goals-seven","七次如约","在 7 个不同日期达成已开启的每日目标，无需连续","goal-days",7,"天"),
        // New regular milestone badges
        AchievementDefinition("habit-buildings-ten","习惯长青","累计完成 10 栋习惯建筑","habit-buildings",10,"栋"),
        AchievementDefinition("goals-thirty","月满如约","在 30 个不同日期达成已开启的每日目标，无需连续","goal-days",30,"天"),
        AchievementDefinition("blueprints-five","百匠蓝图","累计拥有 5 种不同蓝图的已完成建筑","distinct-blueprints",5,"种"),
        AchievementDefinition("day-rounds-eight","一日八砖","单日累计完成 8 轮专注","max-day-rounds",8,"轮"),
        AchievementDefinition("marathon-four","长跑行者","单次马拉松计划完成 4 轮及以上专注","max-marathon-rounds",4,"轮"),
        AchievementDefinition("countdown-first","阶段回响","完成第一次倒计时阶段结算并领取奖杯","countdown-trophies",1,"座奖杯"),
        // Hidden mystery badges (easter eggs, festivals, rhythms, weather)
        AchievementDefinition("egg-brand-sprout","指尖嫩芽","三连击徽标，唤醒藏在方块里的小树苗","discovery:egg-brand-sprout",1,"次",hidden=true,hint="试试连续轻敲应用徽标"),
        AchievementDefinition("egg-monument-chest","叩响藏宝箱","长按统计页纪念建筑箱盖，听一声清脆回响","discovery:egg-monument-chest",1,"次",hidden=true,hint="统计页有只箱子，长按或许有动静"),
        AchievementDefinition("egg-stats-clock","拨动发条","轻戳统计页左上角时钟 3 次，把时间上满发条","discovery:egg-stats-clock",1,"次",hidden=true,hint="统计页左上角的小时钟好像能转动"),
        AchievementDefinition("egg-countdown-icon","沙漏低语","轻点倒计时图标 3 次，给等待添一点节拍","discovery:egg-countdown-icon",1,"次",hidden=true,hint="等待某一天时，图标也在轻轻呼吸"),
        AchievementDefinition("holiday-first","佳节仍相伴","在任意内置节日当天完成一轮专注","holiday-focus-days",1,"个",hidden=true,hint="某个值得庆祝的日子里，灯火依然亮着"),
        AchievementDefinition("holiday-three","四季礼赞","在 3 个不同的内置节日完成专注","holiday-focus-days",3,"个",hidden=true,hint="走过几个不同的佳节，留下同样的脚步"),
        AchievementDefinition("birthday-focus","生辰筑梦","在自己设置的生日当天完成一轮专注","birthday-focus",1,"次",hidden=true,hint="属于你自己的那一天，也值得砌一块砖"),
        AchievementDefinition("night-owl","守夜灯火","在深夜 00:00–04:59 完成一轮专注","night-owl",1,"轮",hidden=true,hint="万物静下来以后，还有一盏灯没有熄"),
        AchievementDefinition("early-bird","破晓微光","在清晨 05:00–07:29 完成一轮专注","early-bird",1,"轮",hidden=true,hint="天边刚泛白时，先落下今天的第一块砖"),
        AchievementDefinition("deep-flow-hour","心流深潜","完成一轮实际投入 60 分钟及以上的专注","max-session-minutes",60,"分钟",hidden=true,hint="试着把一整段时光留给同一件事"),
        AchievementDefinition("weather-rain-focus","听雨而筑","在真实雨天完成一轮专注","discovery:weather-rain-focus",1,"次",hidden=true,hint="窗外落雨时，屋檐下正适合专心"),
        AchievementDefinition("weather-snow-focus","踏雪而筑","在真实雪天完成一轮专注","discovery:weather-snow-focus",1,"次",hidden=true,hint="雪落满山谷那天，也留下一行足迹"),
        AchievementDefinition("year-end-flame","岁末长明","在 12 月 24 日至 31 日的岁末冬夜完成一轮专注","year-end-flame",1,"次",hidden=true,hint="一年将尽的最后一周，给冬天留一盏暖灯"),
        AchievementDefinition("midnight-crossing","跨夜守望","完成一轮跨越 00:00 的专注","midnight-crossing",1,"轮",hidden=true,hint="从今天跨进明天，灯火一直陪着你"),
        AchievementDefinition("streak-seven","七日连灯","连续 7 天每日至少完成一轮专注","max-streak-days",7,"天",hidden=true,hint="把一整个星期的灯火连成一条光带"),
        AchievementDefinition("weekend-builder","周末工坊","在同一个周末的周六与周日都完成专注","weekend-builder",1,"次",hidden=true,hint="难得的周末两天，也没放下手边的建造"),
    )
    private data class Point(val at:String?,val amount:Long)
    fun from(s:JSONObject):List<AchievementProgress>{
        fun rows(key:String)=if(s.has(key))s.getJSONArray(key).let{a->List(a.length()){a.getJSONObject(it)}} else emptyList()
        val milestones=definitions.map{it.metric}.distinct().associateWith{arrayListOf<Point>()}
        val dates=hashSetOf<String>()
        val dayRounds=HashMap<String,Int>()
        val marathonPlanRounds=HashMap<String,Int>()
        val holidayIds=HashSet<String>()
        val blueprints=HashSet<String>()
        var maxDayRounds=0
        var maxMarathonRounds=0
        var maxSessionMs=0L
        var nightOwlAt:String?=null
        var earlyBirdAt:String?=null
        var birthdayFocusAt:String?=null
        var yearEndFlameAt:String?=null
        var midnightCrossingAt:String?=null
        val weekendDays=HashMap<LocalDate,String>()
        var weekendBuilderAt:String?=null
        val sortedDayList=ArrayList<Pair<LocalDate,String>>()
        val birthday=s.optJSONObject("birthday")
        val birthdayEnabled=birthday?.optBoolean("enabled")==true
        val birthdayMonth=birthday?.optInt("month")?:0
        val birthdayDay=birthday?.optInt("day")?:0
        val fallbackZone=s.optJSONObject("calendar")?.optString("timeZone")?.takeIf{it.isNotBlank()}?:"UTC"

        for(reward in rows("holidayRewards")){
            val hid=reward.optString("holidayId")
            if(hid.isNotEmpty()&&holidayIds.add(hid))milestones.getValue("holiday-focus-days").add(Point(reward.optString("awardedAt").ifBlank{null},1))
        }

        val sessions=rows("focusHistory").sortedWith(compareBy<JSONObject>{it.getString(if(it.getString("status")=="interrupted")"interruptedAt" else "completedAt")}.thenBy{it.getString("id")})
        for(session in sessions){
            val interrupted=session.getString("status")=="interrupted"
            val at=session.getString(if(interrupted)"interruptedAt" else "completedAt")
            val durationMs=session.getLong("actualDurationMs")
            milestones.getValue("focus-minutes").add(Point(at,durationMs))
            if(countsAsFocusRound(session)){
                val localDateStr=session.getString("completedLocalDate")
                milestones.getValue("completed-rounds").add(Point(at,1))
                if(dates.add(localDateStr))milestones.getValue("focus-days").add(Point(at,1))
                val dc=(dayRounds[localDateStr]?:0)+1
                dayRounds[localDateStr]=dc
                if(dc>maxDayRounds){maxDayRounds=dc;milestones.getValue("max-day-rounds").add(Point(at,1))}
                if(session.opt("marathon")==true){
                    val sid=session.getString("id")
                    val planKey=if(sid.startsWith("session:"))sid.split(':').getOrNull(1)?:sid else sid
                    val mc=(marathonPlanRounds[planKey]?:0)+1
                    marathonPlanRounds[planKey]=mc
                    if(mc>maxMarathonRounds){maxMarathonRounds=mc;milestones.getValue("max-marathon-rounds").add(Point(at,1))}
                }
                if(durationMs>maxSessionMs)maxSessionMs=durationMs
                val parsedDate=runCatching{LocalDate.parse(localDateStr)}.getOrNull()
                if(parsedDate!=null){
                    if(parsedDate.year>1000){
                        for((hid,_) in HolidayDates.onDate(localDateStr)){
                            if(holidayIds.add(hid))milestones.getValue("holiday-focus-days").add(Point(at,1))
                        }
                    }
                    if(birthdayEnabled&&birthdayFocusAt==null&&parsedDate.monthValue==birthdayMonth&&parsedDate.dayOfMonth==minOf(birthdayDay,parsedDate.lengthOfMonth())){
                        birthdayFocusAt=at
                    }
                    if(yearEndFlameAt==null&&parsedDate.monthValue==12&&parsedDate.dayOfMonth in 24..31){
                        yearEndFlameAt=at
                    }
                    if(!weekendDays.containsKey(parsedDate)){
                        sortedDayList.add(parsedDate to at)
                        weekendDays[parsedDate]=at
                        if(weekendBuilderAt==null){
                            if(parsedDate.dayOfWeek==java.time.DayOfWeek.SUNDAY&&weekendDays.containsKey(parsedDate.minusDays(1)))weekendBuilderAt=at
                            else if(parsedDate.dayOfWeek==java.time.DayOfWeek.SATURDAY&&weekendDays.containsKey(parsedDate.plusDays(1)))weekendBuilderAt=at
                        }
                    }
                }
                val zone=runCatching{ZoneId.of(session.optString("timeZoneAtStart").ifBlank{fallbackZone})}.getOrElse{runCatching{ZoneId.of(fallbackZone)}.getOrDefault(ZoneId.of("UTC"))}
                val localTime=runCatching{Instant.parse(at).atZone(zone).toLocalTime()}.getOrNull()
                if(localTime!=null){
                    if(nightOwlAt==null&&localTime.hour in 0..4)nightOwlAt=at
                    if(earlyBirdAt==null&&(localTime.hour==5||localTime.hour==6||(localTime.hour==7&&localTime.minute<30)))earlyBirdAt=at
                }
                if(midnightCrossingAt==null&&parsedDate!=null){
                    val startDate=runCatching{Instant.parse(session.getString("startedAt")).atZone(zone).toLocalDate()}.getOrNull()
                    if(startDate!=null&&startDate.isBefore(parsedDate))midnightCrossingAt=at
                }
            }
        }
        val finalReports=rows("progressReports").filter{it.getInt("progressBasisPoints")==10000}.groupBy{it.getString("projectId")}.mapValues{(_,items)->items.maxOf{it.getString("reportedAt")}}
        val blueprintPoints=arrayListOf<Point>()
        for(project in rows("projects")){
            val tasks=project.getJSONArray("subtasks")
            if(project.getString("kind")=="finite"&&tasks.length()>0&&(0 until tasks.length()).all{tasks.getJSONObject(it).getInt("progressBasisPoints")==10000}){
                val at=finalReports[project.getString("id")]
                milestones.getValue("buildings").add(Point(at,1))
                val bpId=project.optString("blueprintId")
                if(bpId.isNotEmpty()&&blueprints.add(bpId))blueprintPoints.add(Point(at,1))
            }
        }
        for(building in rows("habitBuildings")){
            val at=building.getString("completedAt")
            val point=Point(at,1)
            milestones.getValue("buildings").add(point)
            milestones.getValue("habit-buildings").add(point)
            val bpId=building.optString("blueprintId")
            if(bpId.isNotEmpty()&&blueprints.add(bpId))blueprintPoints.add(Point(at,1))
        }
        blueprintPoints.sortWith(compareBy<Point>{it.at==null}.thenBy{it.at})
        milestones.getValue("distinct-blueprints").addAll(blueprintPoints)

        val reached=hashSetOf<String>()
        for(goal in rows("dailyGoals").filter{it.getBoolean("enabled")&&it.getLong("targetPomodoros")>0&&!it.isNull("reachedAt")}.sortedBy{it.getString("reachedAt")}){
            if(reached.add(goal.getString("date")))milestones.getValue("goal-days").add(Point(goal.getString("reachedAt"),1))
        }
        val trophies=rows("countdownTrophies").sortedBy{it.optString("settledAt")}
        for(t in trophies){
            milestones.getValue("countdown-trophies").add(Point(t.optString("settledAt").ifBlank{null},1))
        }
        val discoveries=if(s.has("discoveryFlags"))s.getJSONArray("discoveryFlags").let{a->(0 until a.length()).map{a.getString(it)}.toSet()}else emptySet()
        for(metric in listOf("buildings","habit-buildings","holiday-focus-days"))milestones.getValue(metric).sortWith(compareBy<Point>{it.at==null}.thenBy{it.at})

        sortedDayList.sortBy{it.first}
        var curStreak=0;var bestStreak=0;var prevDay:LocalDate?=null;var streakSevenAt:String?=null
        for((day,at) in sortedDayList){
            curStreak=if(prevDay!=null&&prevDay.plusDays(1)==day)curStreak+1 else 1
            prevDay=day
            if(curStreak>bestStreak){
                bestStreak=curStreak
                if(bestStreak==7&&streakSevenAt==null)streakSevenAt=at
            }
        }

        return definitions.map{definition->
            when{
                definition.metric.startsWith("discovery:")->{
                    val flag=definition.metric.removePrefix("discovery:")
                    val found=flag in discoveries
                    AchievementProgress(definition,if(found)1 else 0,found,null)
                }
                definition.metric=="night-owl"->AchievementProgress(definition,if(nightOwlAt!=null)1 else 0,nightOwlAt!=null,nightOwlAt)
                definition.metric=="early-bird"->AchievementProgress(definition,if(earlyBirdAt!=null)1 else 0,earlyBirdAt!=null,earlyBirdAt)
                definition.metric=="birthday-focus"->AchievementProgress(definition,if(birthdayFocusAt!=null)1 else 0,birthdayFocusAt!=null,birthdayFocusAt)
                definition.metric=="year-end-flame"->AchievementProgress(definition,if(yearEndFlameAt!=null)1 else 0,yearEndFlameAt!=null,yearEndFlameAt)
                definition.metric=="midnight-crossing"->AchievementProgress(definition,if(midnightCrossingAt!=null)1 else 0,midnightCrossingAt!=null,midnightCrossingAt)
                definition.metric=="weekend-builder"->AchievementProgress(definition,if(weekendBuilderAt!=null)1 else 0,weekendBuilderAt!=null,weekendBuilderAt)
                definition.metric=="max-streak-days"->AchievementProgress(definition,minOf(definition.target,bestStreak),bestStreak>=definition.target,if(definition.target==7)streakSevenAt else null)
                definition.metric=="max-session-minutes"->{
                    val mins=(maxSessionMs/60000L).toInt()
                    val hit=sessions.firstOrNull{countsAsFocusRound(it)&&it.getLong("actualDurationMs")>=definition.target*60000L}?.getString("completedAt")
                    AchievementProgress(definition,minOf(definition.target,mins),hit!=null,hit)
                }
                else->{
                    val scale=if(definition.metric=="focus-minutes")60000L else 1L;val threshold=definition.target*scale
                    var total=0L;var unlockedAt:String?=null
                    for(point in milestones.getValue(definition.metric)){val previous=total;total+=point.amount;if(previous<threshold&&total>=threshold)unlockedAt=point.at}
                    if(definition.metric=="buildings"&&milestones.getValue("buildings").any{it.at==null})unlockedAt=null
                    AchievementProgress(definition,minOf(definition.target.toLong(),total/scale).toInt(),total>=threshold,unlockedAt)
                }
            }
        }
    }
}
