package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.DurationConstruction
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.blueprints.NativeBlueprintPreview

internal fun NativeUi.durationBuildingLabel(ordinal:Int) =
    text("{0} · 第 {1} 座",text(DurationConstruction.TITLE),ordinal)

// Statistics round to the nearest minute. Do not round a credit balance up to
// a whole round: e.g. 44:59 still carries one second less than a 45 min round.
private fun NativeUi.creditTime(ms:Long):String {
    val seconds=ms/1000
    return listOfNotNull(
        if(seconds>=3600) text("{0} 小时",seconds/3600) else null,
        if(seconds/60%60!=0L) text("{0} 分",seconds/60%60) else null,
        if(seconds%60!=0L || seconds==0L) text("{0} 秒",seconds%60) else null,
    ).joinToString(" ")
}

/** A separate, undated collection. Unlike the ordinary archive, selecting an
 * entry can never open a fabricated completion date or historical replay. */
@Composable internal fun NativeDurationMonuments(
    data:DurationConstruction, state:WorkspaceUiState, jump:((String)->Unit)?
) {
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val size=data.buildings.size
    var expanded by rememberSaveable(data.digest) { mutableStateOf(false) }
    var index by rememberSaveable(data.digest) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().testTag("duration-monuments")
        .background(colors.surface).border(1.dp,colors.outlineVariant)
        .padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            NativeText(ui.text(DurationConstruction.TITLE),NativeTextRole.SECTION,Modifier.weight(1f))
            NativeText(ui.text("{0} 座",size),NativeTextRole.SECTION,accent=true,color=colors.primary)
        }
        NativeText(ui.text("累计 {0}",ui.creditTime(data.totalMs)),NativeTextRole.BODY,
            Modifier.testTag("duration-total"))
        for (b in data.balances) {
            NativeText(ui.text("{0} 分钟/轮 · {1} 轮/座 · 余 {2} 轮 {3}",
                b.roundMs/60000,b.targetRounds,b.remainingRounds,ui.creditTime(b.remainderMs)),
                NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
            FormalProgress(b.remainingRounds.toInt(),max=b.targetRounds,segments=b.targetRounds,
                height=8.dp,spacing=3.dp)
        }
        NativeText(ui.text("仅用于建造。缺少可靠起止时间，未计入时间轴、连胜或其他奖励。"),
            NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        if(data.untrustedRows>0) NativeText(
            ui.text("{0} 条中有 {1} 条未经来源验证，合计 {2}。",data.rows,data.untrustedRows,ui.creditTime(data.untrustedMs)),
            NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        if(size>0) {
            NativeSeparator()
            NativeDisclosure(ui.text(if(expanded)"收起建筑" else "浏览建筑"),expanded=expanded,
                onExpandedChange={expanded=it},rowModifier=Modifier.testTag("duration-toggle"),
                rowHeight=44.dp,rowPadding=8.dp,contentSpacing=12.dp,indicatorSize=16.dp) {
                val current=index.coerceIn(0,size-1)
                val b=data.buildings[current]
                val item=state.blueprints.resolveForBuilding(b.id,b.blueprintId)
                val name=item?.let { if(it.localized) ui.text(it.displayName) else it.displayName } ?: b.blueprintId
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(size>1) NativeIconAction(ui.text("上一座"),"chevron",{index=(current-1).mod(size)},
                        Modifier.testTag("duration-back"),iconRotation=90f)
                    NativeText("${current+1} / $size · $name",NativeTextRole.BODY,
                        Modifier.weight(1f).testTag("duration-blueprint"),accent=true)
                    if(size>1) NativeIconAction(ui.text("下一座"),"chevron",{index=(current+1)%size},
                        Modifier.testTag("duration-next"),iconRotation=-90f)
                }
                if(item!=null) key(b.id) {
                    NativeBlueprintPreview(item,Modifier.fillMaxWidth().border(1.dp,colors.outlineVariant)
                        .testTag("duration-preview"),previewHeight=168.dp)
                }
                if(jump!=null) FormalTextAction(ui.text("前往聚落查看"),"map",{jump(b.id)},Modifier.testTag("duration-jump"))
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}
