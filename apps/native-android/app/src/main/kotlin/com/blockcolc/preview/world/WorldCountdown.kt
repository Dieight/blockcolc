package com.blockcolc.preview.world

import com.blockcolc.preview.ui.CountdownPreference
import com.blockcolc.preview.ui.DateCountdown
import com.blockcolc.world.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The classic and world views read and write the same date countdown. */
internal class WorldCountdown(private val preference:CountdownPreference?,private val english:Boolean){
    private fun label(zh:String,en:String)=if(english)en else zh
    private fun button(id:String,zh:String,en:String,value:String="")=
        WorldInterfaceObject(id,WorldInterfaceRole.ACTION,label(zh,en),value,action=id)
    fun scene(base:WorldInterfaceScene,draft:WorldWorkspaceDraft,today:LocalDate):WorldInterfaceScene{
        if(preference==null)return base
        val saved=preference.value
        val remaining=saved?.let{ChronoUnit.DAYS.between(today,it.date)}
        val display=remaining?.let{n->when{
            n==0L->label("今天","Today")
            n<0->label("已过 ${-n} 天","${-n} days ago")
            else->label("还有 ${n} 天","${n} days left")
        }}.orEmpty()
        return when{
            draft.section=="countdown"->base.copy(objects=buildList{
                add(WorldInterfaceObject("countdown/face",WorldInterfaceRole.DISPLAY,saved?.title?.ifBlank{null}?:label("日期倒计时","Date countdown"),display))
                add(button("countdown/title","事件名称","Event name",draft.countdownName?:saved?.title.orEmpty()))
                add(button("countdown/date","目标日期","Target date",saved?.date?.toString().orEmpty()))
                if(saved!=null)add(button("countdown/remove","移除倒计时","Remove countdown"))
                if(draft.message.isNotBlank())add(WorldInterfaceObject("countdown/error",WorldInterfaceRole.DISPLAY,draft.message))
                add(button("back","返回","Back"))
            })
            draft.section=="settings-group"&&draft.setting=="extras"->base.copy(objects=base.objects+button("open/countdown","日期倒计时","Date countdown",display))
            base.shot==WorldInterfaceShot.OVERVIEW&&saved!=null->base.copy(objects=base.objects+WorldInterfaceObject("countdown/glance",
                WorldInterfaceRole.ENTRY,saved.title.ifBlank{label("日期倒计时","Date countdown")},display,action="open/countdown"))
            else->base
        }
    }
    fun input(id:String,draft:WorldWorkspaceDraft,today:LocalDate)=when(id){
        "countdown/title"->WorldHostAction("text",id,label("事件名称","Event name"),draft.countdownName?:preference?.value?.title.orEmpty())
        "countdown/date"->WorldHostAction("text",id,label("目标日期（年-月-日）","Target date (YYYY-MM-DD)"),(preference?.value?.date?:today).toString())
        else->null
    }
    fun submit(id:String,text:String,draft:WorldWorkspaceDraft):WorldWorkspaceDraft{
        val saved=preference?.value
        if(id=="countdown/title"){
            val title=text.trim()
            if(title.length>48)return draft.copy(message=label("名称最多 48 个字符","Use 48 characters or fewer"))
            if(saved!=null)preference?.save(saved.copy(title=title))
            return draft.copy(countdownName=title,message="")
        }
        if(id=="countdown/remove"){preference?.save(null);return draft.copy(countdownName=null,message="")}
        val date=runCatching{LocalDate.parse(text.trim())}.getOrNull()
            ?:return draft.copy(message=label("日期格式应为年-月-日","Use YYYY-MM-DD"))
        preference?.save(DateCountdown(draft.countdownName?:saved?.title.orEmpty(),date))
        return draft.copy(countdownName=null,message="")
    }
}
