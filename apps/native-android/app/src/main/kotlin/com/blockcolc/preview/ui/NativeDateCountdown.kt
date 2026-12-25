package com.blockcolc.preview.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.CountdownItem
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.presentation.WorkspaceMutation
import com.blockcolc.presentation.WorkspaceProjection
import com.blockcolc.preview.WorkspaceUiState
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

internal data class DateCountdown(
    val title:String,
    val date:LocalDate,
    val id:String="cd-$date",
    val createdDate:LocalDate=LocalDate.now(),
){
    fun toItem()=CountdownItem(id,title.trim().take(48),date.toString(),createdDate.toString())
    companion object {
        fun fromItem(item:CountdownItem)=DateCountdown(
            title=item.title,
            date=LocalDate.parse(item.targetDate),
            id=item.id,
            createdDate=LocalDate.parse(item.createdDate),
        )
    }
}
internal val LocalDateCountdownPreference=staticCompositionLocalOf<CountdownPreference?>{null}
internal val LocalDiscoveryAction=staticCompositionLocalOf<(String)->Unit>{{}}
internal val LocalCountdownSettleAction=staticCompositionLocalOf<()->Unit>{{}}

internal class CountdownPreference(context:Context) {
    private val appContext=context.applicationContext
    private val storage=appContext.getSharedPreferences("date-countdown",Context.MODE_PRIVATE)
    var value by mutableStateOf(read())
        private set

    private fun read():DateCountdown? {
        val date=storage.getString("date",null)?.let{runCatching{LocalDate.parse(it)}.getOrNull()}?:return null
        val created=storage.getString("createdDate",null)?.let{runCatching{LocalDate.parse(it)}.getOrNull()}?:date
        val id=storage.getString("id",null)?.takeIf{it.isNotBlank()}?:"cd-$date"
        return DateCountdown(storage.getString("title","").orEmpty(),date,id,created)
    }

    fun save(countdown:DateCountdown?, committed:Boolean=false){
        val previous=value
        val edit=storage.edit()
        if(committed)edit.putBoolean("migratedToDomain",true)
        if(countdown==null){
            edit.remove("date").remove("title").remove("id").remove("createdDate")
                .remove("snoozedOfferKey").remove("snoozedOfferDay")
        }else{
            edit.putString("date",countdown.date.toString()).putString("title",countdown.title)
                .putString("id",countdown.id).putString("createdDate",countdown.createdDate.toString())
            if(previous==null||previous.id!=countdown.id||previous.date!=countdown.date){
                edit.remove("snoozedOfferKey").remove("snoozedOfferDay")
            }
        }
        edit.apply()
        value=countdown
        com.blockcolc.preview.widget.BlockcolcWidgets.notifyCountdownChanged(appContext)
    }

    fun isAutoOfferSnoozed(offerKey:String, localDay:String):Boolean =
        storage.getString("snoozedOfferKey",null)==offerKey &&
            storage.getString("snoozedOfferDay",null)==localDay

    fun snoozeAutoOffer(offerKey:String, localDay:String){
        storage.edit()
            .putString("snoozedOfferKey",offerKey)
            .putString("snoozedOfferDay",localDay)
            .apply()
    }

    fun clearAutoOfferSnooze(){
        storage.edit()
            .remove("snoozedOfferKey")
            .remove("snoozedOfferDay")
            .apply()
    }

    /** A null v16 countdown is also the initial state of an upgraded workspace.
     * Never erase a v15 local countdown while its database write is pending.
     * A matching trophy is evidence that the event was already settled. */
    fun reconcile(workspace:WorkspaceProjection):CountdownItem? {
        val item=workspace.countdown
        val legacy=pendingMigration(workspace)
        if(legacy!=null && workspace.countdownTrophies.none{it.id==legacy.id})return legacy
        val next=item?.let(DateCountdown::fromItem)
        if(next!=value || (next!=null && !storage.getBoolean("migratedToDomain",false))){
            save(next, committed=true)
        }
        return null
    }

    /** One-time upgrade path for pre-beta.10 local-only countdowns. */
    fun pendingMigration(workspace:WorkspaceProjection?):CountdownItem? {
        if(workspace==null||workspace.countdown!=null)return null
        val legacy=read()?:return null
        // The old local-only format had no id. Beta 10 could set the flag
        // before committing its command, leaving this original pair intact.
        if(storage.getBoolean("migratedToDomain",false)&&storage.contains("id"))return null
        val earliest=workspace.days.asSequence().filter{it.durationMs>0L||it.completed>0}.minOfOrNull{it.date}?:workspace.today
        val start=minOf(earliest,legacy.date.toString())
        return CountdownItem("cd-legacy-${legacy.date}",legacy.title.trim().take(48),legacy.date.toString(),start)
    }

}

@Composable internal fun rememberCountdownPreference():CountdownPreference {
    val context=LocalContext.current.applicationContext
    return remember(context){CountdownPreference(context)}
}

@Composable internal fun NativeCountdownSettings(
    preference:CountdownPreference,
    s:WorkspaceUiState?=null,
    runtime:WorkspaceActions?=null,
){
    val ui=LocalNativeUi.current
    val settleAction=LocalCountdownSettleAction.current
    val domainCurrent=s?.workspace?.countdown?.let(DateCountdown::fromItem)
    val current=domainCurrent?:preference.value
    var title by rememberSaveable(current, stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue(current?.title.orEmpty()))}
    var editing by rememberSaveable(current){mutableStateOf(current==null)}
    var sheet by remember{mutableStateOf<NativeDateDraft?>(null)}
    var cabinetOpen by rememberSaveable{mutableStateOf(false)}
    var openSettleAfterMigration by remember{mutableStateOf(false)}
    val today = remember(s?.workspace?.today) {
        s?.workspace?.today?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
    }
    val saveRequest = s?.let { rememberNativeRequest(it) {
        // A user may explicitly remove an old countdown after its migration
        // failed. A committed empty workspace is authoritative in that case.
        if(s.workspace?.countdown==null && !s.refreshRequired)preference.save(null, committed=true)
        sheet=null
        editing=false
        if(openSettleAfterMigration){
            openSettleAfterMigration=false
            settleAction()
        }
    } }
    fun applyCountdown(next:DateCountdown?){
        if(saveRequest!=null&&runtime!=null){
            // Only the committed workspace updates the widget mirror.
            saveRequest.submit{req->runtime.dispatch(WorkspaceMutation.ConfigureCountdown(next?.toItem()),req)}
        }else{
            preference.save(next)
            sheet=null;editing=false
        }
    }
    fun draftOf(date:LocalDate)=NativeDateDraft(date.year,date.monthValue,date.dayOfMonth)
    fun shown(date:LocalDate)="%d / %02d / %02d".format(date.year,date.monthValue,date.dayOfMonth)
    val busy = saveRequest?.busy == true || s?.busy == true
    NativeSettingGroup("日期倒计时",current?.let{countdownDays(it.date,today)}){
        if(current!=null&&!editing){
            NativeCountdownLine(current,today,Modifier.fillMaxWidth().padding(vertical=8.dp))
            NativeText(ui.text("创建于 {0}",shown(current.createdDate)),NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(bottom=6.dp))
            if(!today.isBefore(current.date)&&s?.workspace!=null&&runtime!=null){
                NativeSeparator()
                NativeInlineAction(ui.text("结算倒计时"),{
                    val stored=s.workspace.countdown
                    if(stored!=null){
                        settleAction()
                    }else{
                        preference.pendingMigration(s.workspace)?.let{
                            openSettleAfterMigration=true
                            applyCountdown(DateCountdown.fromItem(it))
                        }
                    }
                },"trophy",enabled=!busy,pending=openSettleAfterMigration&&busy)
            }
            NativeSeparator()
            NativeInlineAction(ui.text("目标日期"),{editing=true},"edit",shown(current.date),enabled=!busy)
            NativeSeparator()
            NativeInlineAction(ui.text("移除倒计时"),{applyCountdown(null)},"trash",enabled=!busy)
        }else{
            // The date sheet saves name and date together; explicit Save/Cancel
            // also allow renaming without being trapped in edit mode.
            NativeCountdownTitle(ui.text("事件名称"),title,{if(it.text.length<=48)title=it}){
                if(current!=null&&!busy){applyCountdown(current.copy(title=title.text.trim()))}
            }
            NativeSettingLink(ui.text("目标日期"),{if(!busy)sheet=draftOf(current?.date?:today)},value=current?.date?.let(::shown)?:ui.text("未设置"))
            if(current!=null){
                val renamed=title.text.trim()!=current.title
                Row(
                    Modifier.fillMaxWidth().padding(top=6.dp),
                    horizontalArrangement=Arrangement.spacedBy(10.dp),
                    verticalAlignment=Alignment.CenterVertically,
                ){
                    FormalTextAction(ui.text("取消"),"",{title=TextFieldValue(current.title);editing=false},Modifier.weight(1f).heightIn(min=48.dp),enabled=!busy)
                    NativeAction(ui.text("保存"),{applyCountdown(current.copy(title=title.text.trim()))},Modifier.weight(1f),pending=busy,enabled=!busy&&renamed,icon="check")
                }
            }
        }
        val trophyCount=s?.workspace?.countdownTrophies?.size?:0
        if(s!=null&&runtime!=null&&(trophyCount>0||current!=null)){
            NativeSeparator()
            NativeSettingLink(ui.text("倒计时奖杯柜"),{cabinetOpen=true},value=ui.text("{0} 座奖杯",trophyCount))
        }
    }
    if(saveRequest!=null)NativeRequestError(saveRequest)
    NativeDateSheet(sheet,ui.text("目标日期"),{sheet=null},pending=saveRequest?.busy==true,caption={draft->draft.date?.let{countdownDays(it,today)}}){draft->
        val targetDate=checkNotNull(draft.date)
        // Preserve original createdDate when adjusting an existing countdown so accumulated stage progress is never wiped.
        val created=if(current!=null)minOf(current.createdDate,targetDate) else minOf(today,targetDate)
        val id=if(current!=null)current.id else "cd-${UUID.randomUUID().toString().take(12)}"
        applyCountdown(DateCountdown(title.text.trim(),targetDate,id,created))
    }
    if(cabinetOpen&&s!=null&&runtime!=null){
        NativeCountdownTrophyCabinet(cabinetOpen,s,runtime){cabinetOpen=false}
    }
}

/** The app's square text input (as in notes and task names), not a Material
 * floating-label field. */
@Composable private fun NativeCountdownTitle(label:String,value:TextFieldValue,onChange:(TextFieldValue)->Unit,onDone:()->Unit){
    val colors=MaterialTheme.colorScheme
    BasicTextField(value,onChange,singleLine=true,textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),cursorBrush=SolidColor(colors.primary),
        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={if(value.composition==null)onDone()}),
        modifier=Modifier.fillMaxWidth().padding(vertical=8.dp).heightIn(min=44.dp).border(1.dp,colors.outline).background(colors.surface)
            .padding(horizontal=12.dp,vertical=10.dp).semantics{contentDescription=label},
        decorationBox={field->Box(contentAlignment=Alignment.CenterStart){
            if(value.text.isEmpty())Text(label,style=MaterialTheme.typography.bodyLarge,color=colors.onSurfaceVariant)
            field()
        }})
}

@Composable internal fun NativeDateCountdown(countdown:DateCountdown?,now:Long,modifier:Modifier=Modifier){
    if(countdown==null)return
    val today=Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    NativeCountdownLine(countdown,today,modifier.widthIn(max=320.dp).padding(horizontal=8.dp))
}

@Composable internal fun countdownDays(date:LocalDate,today:LocalDate):String{
    val ui=LocalNativeUi.current
    val remaining=ChronoUnit.DAYS.between(today,date)
    return when{
        remaining>0->ui.text("还有 {0} 天",remaining)
        remaining==0L->ui.text("就是今天")
        else->ui.text("已过 {0} 天",-remaining)
    }
}

@Composable private fun NativeCountdownLine(countdown:DateCountdown,today:LocalDate,modifier:Modifier){
    val ui=LocalNativeUi.current
    val discovery=LocalDiscoveryAction.current
    val settle=LocalCountdownSettleAction.current
    val interaction=remember{MutableInteractionSource()}
    var motion by remember{mutableIntStateOf(0)}
    val due=!today.isBefore(countdown.date)
    val remaining=ChronoUnit.DAYS.between(today,countdown.date)
    val badge=when{
        remaining>0->ui.text("还有 {0} 天",remaining)
        remaining==0L->ui.text("已到达目标日 · 结算")
        else->ui.text("已过 {0} 天 · 结算",-remaining)
    }
    val glassLightInk=LocalNativeGlassLightInk.current
    val dueAccent=if(glassLightInk!=null)NativePalette.goalGlassInk(glassLightInk)
        else NativePalette.goalText(MaterialTheme.colorScheme.background.luminance()<.5f)
    val context=LocalContext.current
    val view=androidx.compose.ui.platform.LocalView.current
    Row(modifier.heightIn(min=44.dp).clickable(role=Role.Button,interactionSource=interaction,indication=null,
        onClickLabel=ui.text(if(due)"结算倒计时" else "播放倒计时图标动画")){
        motion++
        if(motion>=3){
            NativeTactileAudio.easterEgg(context,"hourglass")
            NativeHaptics.confirm(view)
            discovery("egg-countdown-icon")
        }else{
            NativeTactileAudio.tick(context,1160f+motion*80f)
            NativeHaptics.softTap(view)
        }
        if(due)settle()
    }.nativePressMotion(interaction),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        NativeMotionGlyph("countdown",motion,Modifier.size(16.dp),if(due)dueAccent else LocalContentColor.current)
        Text(countdown.title.ifBlank{ui.text("日期倒计时")},Modifier.weight(1f,fill=false),
            style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(badge,style=MaterialTheme.typography.labelLarge,maxLines=1,
            color=if(due)dueAccent else LocalContentColor.current)
    }
}
