package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.DurationConstruction
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintPreview

internal fun NativeUi.durationBuildingLabel(ordinal:Int) =
    text("{0} · 第 {1} 座",text(DurationConstruction.TITLE),ordinal)

/** A separate, undated collection. Unlike the ordinary archive, selecting an
 * entry can never open a fabricated completion date or historical replay. */
@Composable internal fun NativeDurationMonuments(
    data:DurationConstruction, state:WorkspaceUiState, jump:((String)->Unit)?
) {
    val ui=LocalNativeUi.current
    val english=ui.language=="en"
    val colors=MaterialTheme.colorScheme
    fun tr(zh:String,en:String)=if(english)en else zh
    fun time(ms:Long):String {
        val sec=ms/1000
        val h=sec/3600
        val m=sec/60%60
        return listOfNotNull(if(h>0)tr("$h 小时","${h}h")else null,
            if(m>0)tr("$m 分","${m}m")else null,
            if(sec%60!=0L||sec==0L)tr("${sec%60} 秒","${sec%60}s")else null).joinToString(" ")
    }
    val size=data.buildings.size
    var expanded by rememberSaveable(data.digest) { mutableStateOf(false) }
    var index by rememberSaveable(data.digest) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().testTag("duration-monuments")
        .background(colors.primary.copy(alpha=.055f)).border(1.dp,colors.primary.copy(alpha=.28f))
        .padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            NativeText(ui.text(DurationConstruction.TITLE),NativeTextRole.SECTION,Modifier.weight(1f))
            NativeText(tr("$size 座","$size built"),NativeTextRole.TITLE,accent=true,color=colors.primary)
        }
        NativeText(tr("累计 ${time(data.totalMs)}","Total: ${time(data.totalMs)}"),NativeTextRole.BODY,
            Modifier.testTag("duration-total"))
        for (b in data.balances) {
            val min=b.roundMs/60000
            val left=time(b.remainderMs)
            NativeText(tr("$min 分钟/轮 · ${b.targetRounds} 轮/座 · 余 ${b.remainingRounds} 轮 $left",
                "$min min/round · ${b.targetRounds} rounds/building · ${b.remainingRounds} rounds $left left"),
                NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        }
        NativeText(tr("仅用于建造。缺少可靠起止时间，未计入时间轴、连胜或其他奖励。",
            "Construction only. No reliable time intervals, timeline entries, streaks or other rewards."),
            NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        if(data.untrustedRows>0) NativeText(
            tr("${data.rows} 条中有 ${data.untrustedRows} 条未经来源验证，合计 ${time(data.untrustedMs)}。",
               "${data.untrustedRows} of ${data.rows} records unverified by the source (${time(data.untrustedMs)})."),
            NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        if(size>0) {
            Row(Modifier.fillMaxWidth().heightIn(min=44.dp).testTag("duration-toggle")
                .clickable(role=Role.Button){expanded=!expanded},verticalAlignment=Alignment.CenterVertically) {
                NativeText(if(expanded)tr("收起建筑","Hide buildings")else tr("查看建筑","View buildings"),
                    NativeTextRole.BODY,Modifier.weight(1f),accent=true,color=colors.primary)
                NativeText(if(expanded)"−" else "+",NativeTextRole.TITLE,color=colors.primary)
            }
        }
        if(expanded && size>0) {
            val current=index.coerceIn(0,size-1)
            val b=data.buildings[current]
            val item=state.blueprints.resolveForBuilding(b.id,b.blueprintId)
            val name=item?.let { if(it.localized)ui.text(it.displayName)else it.displayName } ?: b.blueprintId
            NativeText("${current+1} / $size · $name",NativeTextRole.BODY,Modifier.testTag("duration-blueprint"),accent=true)
            if(item!=null) key(b.id) {
                NativeBlueprintPreview(item,Modifier.fillMaxWidth().height(168.dp).testTag("duration-preview"))
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                fun step(delta:Int) { index=(current+delta+size)%size }
                if(size>1) FormalTextAction(tr("上一座","Previous"),"chevron",{step(-1)},Modifier.testTag("duration-back"))
                if(size>1) FormalTextAction(tr("下一座","Next"),"chevron",{step(1)},Modifier.testTag("duration-next"))
            }
            if(jump!=null) FormalTextAction(ui.text("前往聚落查看"),"map",{jump(b.id)},Modifier.testTag("duration-jump"))
        }
    }
    Spacer(Modifier.height(14.dp))
}
