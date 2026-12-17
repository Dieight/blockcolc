package com.blockcolc.preview.world

import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.world.WorldInterfaceObject
import com.blockcolc.world.WorldInterfaceRole
import java.util.UUID

/** Each setting is one independently adjustable world object. Its displayed value is the adopted preference. */
internal object WorldSettingsObjects {
    private data class Option(val key:String,val group:String,val title:String,val english:String,
        val read:(ClientPreferences)->String,val advance:(ClientPreferences,Int)->ClientPreferences)
    private fun choice(key:String,group:String,title:String,en:String,values:List<String>,get:(ClientPreferences)->String,
                       save:(ClientPreferences,String)->ClientPreferences)=Option(key,group,title,en,get){prefs,delta->
        save(prefs,values[Math.floorMod(values.indexOf(get(prefs)).coerceAtLeast(0)+delta,values.size)])}
    private fun flag(key:String,group:String,title:String,en:String,get:(ClientPreferences)->Boolean,
                     save:(ClientPreferences,Boolean)->ClientPreferences)=Option(key,group,title,en,{if(get(it))"on"else"off"}){prefs,_->save(prefs,!get(prefs))}
    private fun number(key:String,group:String,title:String,en:String,lo:Int,hi:Int,step:Int,
                       get:(ClientPreferences)->Int,save:(ClientPreferences,Int)->ClientPreferences)=Option(key,group,title,en,{get(it).toString()}){prefs,d->
        save(prefs,(get(prefs)+d*step).coerceIn(lo,hi))}
    private val options=listOf(
        choice("theme","appearance","主题","Theme",listOf("system","light","dark"),{it.themeMode}){p,v->p.copy(themeMode=v)},
        choice("font","appearance","字体","Font",listOf("pixel","system","mixed"),{it.fontStyle}){p,v->p.copy(fontStyle=v)},
        choice("language","appearance","界面语言","Language",listOf("zh-CN","en"),{it.language}){p,v->p.copy(language=v)},
        flag("motion","appearance","减少动态效果","Reduce motion",{it.reduceMotion}){p,v->p.copy(reduceMotion=v)},
        flag("contrast","appearance","减少透明度","Reduce transparency",{it.reduceTransparency}){p,v->p.copy(reduceTransparency=v)},
        flag("minimal","appearance","极简模式","Minimal mode",{it.minimalMode}){p,v->p.copy(minimalMode=v)},
        number("focus","timing","普通专注时长","Focus minutes",1,180,1,{it.focusMinutes}){p,v->p.copy(focusMinutes=v)},
        number("habit","timing","习惯专注时长","Habit minutes",1,180,1,{it.habitFocusMinutes}){p,v->p.copy(habitFocusMinutes=v)},
        number("habit-target","timing","习惯建筑轮数","Habit rounds",10,30,1,{it.habitTargetRounds}){p,v->p.copy(habitTargetRounds=v)},
        number("break","timing","休息时长","Break minutes",0,60,1,{it.breakMinutes}){p,v->p.copy(breakMinutes=v)},
        flag("continue","timing","自动连续专注","Automatic continuation",{it.autoContinueFocus}){p,v->p.copy(autoContinueFocus=v)},
        flag("extend","timing","自动续专注时间","Overtime",{it.autoExtendFocus}){p,v->p.copy(autoExtendFocus=v)},
        flag("reminders","timing","返回专注提醒","Return reminders",{it.returnToFocusReminders}){p,v->p.copy(returnToFocusReminders=v)},
        choice("quality","world","光影质量","Quality",listOf("auto","paper","performance","balanced","cinematic"),{it.lightingQuality}){p,v->p.copy(lightingQuality=v)},
        choice("outline","world","施工轮廓","Construction outlines",listOf("off","current","all"),{it.constructionOutlineVisibility}){p,v->p.copy(constructionOutlineVisibility=v)},
        choice("narrative","world","世界叙事模式","World display",listOf("settlement","single"),{it.worldDisplayMode}){p,v->p.copy(worldDisplayMode=v)},
        choice("backdrop","world","单体画面背景","Building backdrop",listOf("maquette","sky"),{it.singleBuildingBackdrop}){p,v->p.copy(singleBuildingBackdrop=v)},
        number("saturation","world","饱和度","Saturation",50,150,5,{it.worldColorAdjustment.saturation}){p,v->p.copy(worldColorAdjustment=p.worldColorAdjustment.copy(saturation=v))},
        number("brightness","world","亮度","Brightness",80,120,5,{it.worldColorAdjustment.brightness}){p,v->p.copy(worldColorAdjustment=p.worldColorAdjustment.copy(brightness=v))},
        number("world-contrast","world","世界对比度","World contrast",80,120,5,{it.worldColorAdjustment.contrast}){p,v->p.copy(worldColorAdjustment=p.worldColorAdjustment.copy(contrast=v))},
        flag("coordinates","world","世界坐标","Coordinates",{it.showWorldCoordinates}){p,v->p.copy(showWorldCoordinates=v)},
        flag("notes","extras","简易便签","Quick notes",{it.quickNotesEnabled}){p,v->p.copy(quickNotesEnabled=v)},
        flag("ambient","extras","白噪音","Ambient sound",{it.ambience.enabled}){p,v->p.copy(ambience=p.ambience.copy(enabled=v))},
        flag("rain-sound","extras","雨声","Rain sound",{it.ambience.rainEnabled}){p,v->p.copy(ambience=p.ambience.copy(rainEnabled=v))},
        choice("soundscape","extras","环境声音","Soundscape",listOf("forest-birds","shore-waves"),{it.ambience.primary}){p,v->p.copy(ambience=p.ambience.copy(primary=v))},
        number("volume","extras","音量","Volume",0,100,5,{it.ambience.volume}){p,v->p.copy(ambience=p.ambience.copy(volume=v))},
        flag("auto-updates","extras","自动检查更新","Auto updates",{it.autoCheckUpdates}){p,v->p.copy(autoCheckUpdates=v)},
    )
    private val words=mapOf("on" to ("开" to "On"),"off" to ("关" to "Off"),"system" to ("系统" to "System"),
        "dark" to ("深色" to "Dark"),"light" to ("浅色" to "Light"),"pixel" to ("像素" to "Pixel"),"mixed" to ("混合" to "Mixed"),
        "zh-CN" to ("简体中文" to "简体中文"),"en" to ("English" to "English"),"auto" to ("自动" to "Auto"),
        "paper" to ("纸雕" to "Paper"),"performance" to ("流畅" to "Smooth"),"balanced" to ("均衡" to "Balanced"),
        "cinematic" to ("精致" to "Fine"),"current" to ("当前建筑" to "Current"),"all" to ("全部" to "All"),
        "settlement" to ("聚落" to "Settlement"),"single" to ("单体" to "Single"),"maquette" to ("展台" to "Maquette"),"sky" to ("天光" to "Sky"),
        "classic-island" to ("空岛" to "Sky island"),"natural-valley" to ("山谷" to "Valley"),"ocean-island" to ("海岛" to "Ocean island"),
        "mosaic-coast" to ("海岸" to "Coast"),"appearance" to ("外观与阅读" to "Appearance"),"timing" to ("计时与计划" to "Focus & plans"),
        "world" to ("聚落与画面" to "Settlement"),"extras" to ("附加功能" to "Extras"),
        "forest-birds" to ("林间鸟鸣" to "Forest birds"),"shore-waves" to ("岸边海浪" to "Shore waves"),
        "environment" to ("聚落环境" to "Settlement environment"),"integrity" to ("专注完整性" to "Focus integrity"),
        "excursions" to ("有效离开次数" to "Allowed excursions"),"threshold" to ("离开阈值（秒）" to "Excursion seconds"),
        "weekdays" to ("计划专注日" to "Focus weekdays"),"birthday" to ("生日祝福" to "Birthday greeting"))
    private val environments=listOf("classic-island","natural-valley","ocean-island","mosaic-coast")
    private fun domainValue(key:String,s:WorkspaceUiState):String?{
        val settings=s.workspace?.settings?:return null
        return when(key){
            "environment"->settings.environment
            "integrity"->if(settings.integrity.enabled)"on"else"off"
            "excursions"->settings.integrity.excursions.toString()
            "threshold"->settings.integrity.thresholdSeconds.toString()
            "weekdays"->(7-settings.restWeekdays.size).toString()+"/7"
            "birthday"->if(settings.birthday.enabled)"%02d-%02d".format(settings.birthday.month,settings.birthday.day)else "off"
            else->null
        }
    }
    fun project(s:WorkspaceUiState,d:WorldWorkspaceDraft,out:MutableList<WorldInterfaceObject>){
        val en=s.preferences.language=="en"
        fun tr(zh:String,eng:String)=if(en)eng else zh
        fun display(key:String)=words[key]?.let{tr(it.first,it.second)}?:key
        fun objectAt(id:String,title:String,value:String="",role:WorldInterfaceRole=WorldInterfaceRole.ENTRY,available:Boolean=true){
            out+=WorldInterfaceObject(id,role,title,value,if(available)id else null)}
        if(d.section=="setting"){
            val o=options.find{it.key==d.setting}
            val domain=domainValue(d.setting,s)
            val value=domain?:o?.read?.invoke(s.preferences)?:""
            objectAt("display",o?.let{tr(it.title,it.english)}?:display(d.setting),display(value),WorldInterfaceRole.DISPLAY,false)
            if(d.setting=="weekdays"){
                for(i in 0..6){
                    val selected=i !in s.workspace?.settings?.restWeekdays.orEmpty()
                    val title=tr(listOf("周日","周一","周二","周三","周四","周五","周六")[i],listOf("Sun","Mon","Tue","Wed","Thu","Fri","Sat")[i])
                    objectAt("weekday/"+i,title,if(selected)"✓"else "",available=!s.busy)
                }
            } else if(d.setting=="birthday"){
                objectAt("text/birthday",tr("设置生日","Set birthday"),role=WorldInterfaceRole.ACTION,available=!s.busy)
                if(s.workspace?.settings?.birthday?.enabled==true)objectAt("birthday/off",tr("关闭生日祝福","Disable greeting"),role=WorldInterfaceRole.ACTION,available=!s.busy)
            } else if(domain!=null||o!=null){
                objectAt("setting/down",tr("前一档","Previous"),role=WorldInterfaceRole.ACTION,available=!s.preferencesReadFailed)
                objectAt("setting/up",tr("后一档","Next"),role=WorldInterfaceRole.ACTION,available=!s.preferencesReadFailed)
            }
        }else{
            objectAt("display",display(d.setting),role=WorldInterfaceRole.DISPLAY,available=false)
            val rows=options.filter{it.group==d.setting}.map{Triple(it.key,tr(it.title,it.english),display(it.read(s.preferences)))}.toMutableList()
            val domainKeys=when(d.setting){"world"->listOf("environment");"timing"->listOf("integrity","excursions","threshold","weekdays");"extras"->listOf("birthday");else->emptyList()}
            for(key in domainKeys.reversed())domainValue(key,s)?.let{rows.add(0,Triple(key,display(key),display(it)))}
            val offset=d.offset.coerceIn(0,((rows.size-1).coerceAtLeast(0)/4)*4)
            rows.drop(offset).take(4).forEach{(id,title,value)->objectAt("setting/"+id,title,value)}
            if(offset>0)objectAt("prev",tr("上一处","Previous"),role=WorldInterfaceRole.ACTION)
            if(offset+4<rows.size)objectAt("next",tr("下一处","Next"),role=WorldInterfaceRole.ACTION)
        }
        objectAt("back",tr("返回","Back"),role=WorldInterfaceRole.ACTION)
    }
    fun change(key:String,delta:Int,s:WorkspaceUiState,actions:WorkspaceActions):String?{
        if(s.preferencesReadFailed||s.busy)return null
        options.find{it.key==key}?.let{opt->actions.updatePreferences{prefs->opt.advance(prefs,delta)};return null}
        val settings=s.workspace?.settings?:return null
        val policy=settings.integrity
        val command=when(key){
            "environment"->WorkspaceMutation.Environment(environments[Math.floorMod(environments.indexOf(settings.environment)+delta,environments.size)])
            "integrity"->WorkspaceMutation.Integrity(!policy.enabled,policy.excursions,policy.thresholdSeconds)
            "excursions"->WorkspaceMutation.Integrity(policy.enabled,(policy.excursions+delta).coerceIn(1,5),policy.thresholdSeconds)
            "threshold"->WorkspaceMutation.Integrity(policy.enabled,policy.excursions,(policy.thresholdSeconds+delta).coerceIn(1,60))
            else->return null
        }
        val request=UUID.randomUUID().toString()
        actions.dispatch(command,request)
        return request
    }
    fun groupOf(key:String)=when(key){
        "environment"->"world"
        "integrity","excursions","threshold","weekdays"->"timing"
        "birthday"->"extras"
        else->options.find{it.key==key}?.group?:"appearance"
    }
}
