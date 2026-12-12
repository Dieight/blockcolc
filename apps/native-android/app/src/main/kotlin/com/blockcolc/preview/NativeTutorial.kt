package com.blockcolc.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeAction
import com.blockcolc.preview.ui.NativeFocusExitControl
import com.blockcolc.preview.ui.NativeIconAction
import com.blockcolc.preview.ui.NativeSheet
import com.blockcolc.preview.ui.NativeText
import com.blockcolc.preview.ui.NativeTextRole

private data class TutorialStep(val page: String, val title: String, val description: String)

@Composable internal fun NativeTutorial(
    open: Boolean,
    replay: Boolean,
    onPage: (String) -> Unit,
    onHidden: () -> Unit,
    onClose: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val lesson = remember(replay) {
        val intro = if (replay) listOf(TutorialStep("settings", "首次使用", "首次使用可以创建任务。有旧记录时，选本地备份或登录原有账户。")) else emptyList()
        intro + listOf(
            TutorialStep("timer", "滑动调整计时时长", "上下滑动时间直接累加轮次，达今日剩余目标时磁吸提醒；轻点上方双线切换固定轮次与结束时间。"),
            TutorialStep("timer", "单体建筑与双背景", "轻点顶部项目标题切换大任务，轻点下方当前推进栏切换小任务；在设置中开启单体建筑后，还可任选建筑展台或真实天光。"),
            TutorialStep("tasks", "把任务建成世界", "大任务对应建筑，小任务的推进决定施工；习惯任务按轮次积累。"),
            TutorialStep("timer", "专注、休息与汇报", "专注时双击面板下方空白显示结束按钮，再双击可收起。休息后双击时间继续。提前完成或中止后，由你确认再开始。"),
            TutorialStep("timer", "极简与便签", "开启极简后左右滑动面板，查看便签、统计和好友；在时钟上上下滑动设定结束时间，再双击时间开始专注。"),
            TutorialStep("timer", "世界的两种复位", "复位视角仍围绕所选建筑；地图按钮返回整个聚落的总览。"),
            TutorialStep("timer", "窗前的小书房", "切换室内视角，从窗前看同一个聚落。成就解锁的摆设会自动放进书房。"),
            TutorialStep("statistics", "回看每一天", "点选或拖选热力图查看投入，展开纪念建筑和成就。"),
            TutorialStep("settings", "让记录留在本机", "设置可搜索并定位，恢复和导出备份，调整世界、字体、天气与声音。"),
            TutorialStep("settings", "账户、同步与好友", "账户可选，离线照常专注。登录后同步记录与设备偏好；导入的材质和音频留在本机。好友能看见什么，由你单独决定；其他设备可查看或接管计划。"),
        )
    }
    val navigate by rememberUpdatedState(onPage)
    val scroll = rememberScrollState()
    NativeSheet(true.takeIf { open }, { ui.text("新手教程") }, onClose, onHidden = onHidden, blurBackground = false, contentScroll = scroll) {
        var index by rememberSaveable { mutableIntStateOf(0) }
        val step = lesson[index.coerceIn(0, lesson.lastIndex)]
        LaunchedEffect(open, step) {
            if (open) {
                scroll.scrollTo(0)
                navigate(step.page)
            }
        }
        val pageLabel = when (step.page) {
            "tasks" -> "任务"
            "statistics" -> "统计"
            "settings" -> "设置"
            else -> "计时"
        }
        val colors = MaterialTheme.colorScheme
        NativeText("${ui.text(pageLabel)} · ${index + 1} / ${lesson.size}", NativeTextRole.CAPTION, color = colors.primary, accent = true)
        Text(ui.text(step.title), style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
        Text(ui.text(step.description), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        if (step.title == "专注、休息与汇报") {
            var practiced by rememberSaveable { mutableStateOf(false) }
            NativeText(ui.text("在下方试一试。这里只是演示，不会开始或结束真实专注。"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 96.dp).border(1.dp, colors.outlineVariant).background(colors.background).padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (practiced) NativeText(ui.text("已学会唤出结束入口"), NativeTextRole.BODY, color = colors.primary)
                else NativeFocusExitControl(true) { practiced = true }
            }
        }
        if (step.title == "世界的两种复位") {
            var result by rememberSaveable { mutableStateOf<String?>(null) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NativeIconAction(ui.text("重置视角"), "reset", { result = "视角已复位，仍围绕所选建筑" })
                NativeIconAction(ui.text("重置地图"), "map", { result = "已返回整个聚落的总览" })
            }
            result?.let { NativeText(ui.text(it), NativeTextRole.CAPTION, color = colors.primary) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (index > 0) NativeAction(ui.text("上一页"), { index-- }, Modifier.weight(1f), primary = false, icon = "back")
            NativeAction(ui.text(if (index >= lesson.lastIndex) "开始使用" else "下一页"), { if (index >= lesson.lastIndex) onClose() else index++ }, Modifier.weight(1.4f))
        }
    }
}
