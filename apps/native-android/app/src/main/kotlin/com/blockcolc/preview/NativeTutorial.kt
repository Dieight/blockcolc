package com.blockcolc.preview

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.blueprints.NativeProgressiveBlueprintPreview
import com.blockcolc.preview.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin

private data class TutorialStep(
    val page: String,
    val title: String,
    val description: String,
    val interactive: String? = null,
)

private data class DemoBlueprintOption(val id: String, val zhName: String, val enName: String)

private val DEMO_BLUEPRINTS = listOf(
    DemoBlueprintOption("builtin-local-woodland-craft-dye-works", "染布作坊", "Dye Works"),
    DemoBlueprintOption("builtin-local-woodland-craft-canopy-library", "树冠书屋", "Canopy Library"),
    DemoBlueprintOption("builtin-local-tidal-harbor-clocktower", "港湾钟楼", "Harbor Clocktower"),
)

private val DEMO_PROJECT_STEPS = listOf("选题", "提纲", "初稿", "修改")

@Composable internal fun NativeTutorial(
    open: Boolean,
    replay: Boolean,
    onPage: (String) -> Unit,
    onHidden: () -> Unit,
    onClose: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val lesson = remember(replay) {
        val intro = if (replay) {
            listOf(TutorialStep("settings", "首次使用", "首次使用可先创建大型任务或习惯任务；有旧记录时可直接恢复本地备份或登录云端账户。"))
        } else emptyList()
        intro + listOf(
            TutorialStep(
                "timer",
                "亲手建起第一座建筑",
                "只在本页演示，不写入你的任务或存档。拖动 3D 舞台可旋转观察，试着完成一次建造吧。",
                interactive = "quick-build-demo",
            ),
            TutorialStep(
                "timer",
                "滑动调时与两种模式",
                "上下滑动计时数字增减轮次，触达今日剩余目标时会磁吸提醒；轻点上方模式栏可切换固定轮次与结束时间。轻点顶部项目名切大任务，点推进栏切小任务。",
            ),
            TutorialStep(
                "timer",
                "专注、休息与汇报",
                "专注时双击面板下方空白显示结束按钮，再双击收起。休息结束后双击时间续跑；提前完成或中止后会由你确认再进入下一轮。",
                interactive = "focus-exit",
            ),
            TutorialStep(
                "tasks",
                "把任务建成聚落",
                "大任务按小任务进度施工，习惯任务按轮次持续落成新建筑。可在任务页打开 2D 聚落规划或 3D 沙盘自定义建筑位置、朝向与道路。",
            ),
            TutorialStep(
                "timer",
                "世界复位与窗前书房",
                "复位视角仍围绕当前选中的建筑；地图按钮回到整个聚落总览。切入室内视角后，成就解锁的陈设会自动摆进窗前小书房。",
                interactive = "world-reset",
            ),
            TutorialStep(
                "statistics",
                "回看每一天与碑林",
                "点选或拖选热力图查看每日投入，展开纪念建筑查看 3D 档案与时光机，并在成就与倒计时奖杯柜里收藏里程碑。",
            ),
            TutorialStep(
                "settings",
                "备份、偏好与好友",
                "设置支持搜索直达，随时调整主题、天气、音频与世界展示。离线照常专注；登录账户后可跨设备同步，并在世界里与好友亮灯伴学。",
            ),
        )
    }
    val navigate by rememberUpdatedState(onPage)
    val scroll = rememberScrollState()
    NativeSheet(
        true.takeIf { open },
        { ui.text("新手教程") },
        onClose,
        onHidden = onHidden,
        blurBackground = false,
        initiallyExpanded = true,
        contentScroll = scroll,
    ) {
        var index by rememberSaveable { mutableIntStateOf(0) }
        val step = lesson[index.coerceIn(0, lesson.lastIndex)]
        LaunchedEffect(open, step) {
            if (open) {
                scroll.scrollTo(0)
                navigate(step.page)
            }
        }
        val pageLabel = when {
            step.interactive == "quick-build-demo" -> "互动体验"
            step.page == "tasks" -> "任务"
            step.page == "statistics" -> "统计"
            step.page == "settings" -> "设置"
            else -> "计时"
        }
        val colors = MaterialTheme.colorScheme
        NativeText("${ui.text(pageLabel)} · ${index + 1} / ${lesson.size}", NativeTextRole.CAPTION, color = colors.primary, accent = true)
        Text(ui.text(step.title), style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
        Text(ui.text(step.description), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)

        when (step.interactive) {
            "quick-build-demo" -> TutorialQuickBuildDemo()
            "focus-exit" -> {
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
            "world-reset" -> {
                var result by rememberSaveable { mutableStateOf<String?>(null) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NativeIconAction(ui.text("重置视角"), "reset", { result = "视角已复位，仍围绕所选建筑" })
                    NativeIconAction(ui.text("重置地图"), "map", { result = "已返回整个聚落的总览" })
                }
                result?.let { NativeText(ui.text(it), NativeTextRole.CAPTION, color = colors.primary) }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (index > 0) NativeAction(ui.text("上一页"), { index-- }, Modifier.weight(1f), primary = false, icon = "back")
            NativeAction(ui.text(if (index >= lesson.lastIndex) "开始使用" else "下一页"), { if (index >= lesson.lastIndex) onClose() else index++ }, Modifier.weight(1.4f))
        }
    }
}

/** Playable quick-build sandbox adapted from blockcolc.dieight.com/#demo:
 * lets newcomers switch 3 real blueprints and experience both 10-second habit rounds
 * and 4-step regular project reporting with live 3D progressive voxel assembly. */
@Composable private fun TutorialQuickBuildDemo() {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f

    var mode by rememberSaveable { mutableStateOf("habit") } // "habit" | "project"
    var blueprintIndex by rememberSaveable { mutableIntStateOf(0) }
    var habitRounds by rememberSaveable { mutableIntStateOf(0) }
    var habitRunning by rememberSaveable { mutableStateOf(false) }
    var habitPaused by rememberSaveable { mutableStateOf(false) }
    var projectSteps by rememberSaveable { mutableIntStateOf(0) }
    var rotateSerial by remember { mutableIntStateOf(0) }
    var celebrationSerial by remember { mutableIntStateOf(0) }

    val selectedBlueprint = DEMO_BLUEPRINTS[blueprintIndex.coerceIn(0, DEMO_BLUEPRINTS.lastIndex)]
    val blueprintName = if (ui.language == "en") selectedBlueprint.enName else selectedBlueprint.zhName

    val completionBasisPoints = if (mode == "habit") {
        (habitRounds.coerceIn(0, 10) * 1000)
    } else {
        (projectSteps.coerceIn(0, 4) * 2500)
    }
    val pct = completionBasisPoints / 100
    val completed = completionBasisPoints >= 10000

    val lifecycle = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle
    }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && habitRunning) {
                habitRunning = false
                habitPaused = true
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // Accelerated 10-second habit focus timer (1s = 1 round)
    LaunchedEffect(mode, habitRunning) {
        if (mode != "habit" || !habitRunning) return@LaunchedEffect
        while (isActive && habitRunning && habitRounds < 10) {
            delay(1000L)
            if (!habitRunning) break
            habitRounds = (habitRounds + 1).coerceAtMost(10)
            if (habitRounds >= 10) {
                habitRunning = false
                habitPaused = false
                celebrationSerial++
                NativeTactileAudio.chime(context)
            } else {
                NativeTactileAudio.tick(context, 1040f + habitRounds * 24f)
            }
        }
    }

    fun resetDemo() {
        habitRunning = false
        habitPaused = false
        habitRounds = 0
        projectSteps = 0
        celebrationSerial = 0
    }

    val stageLabel = when {
        pct <= 0 -> ui.text("蓝图未开工")
        pct < 38 -> ui.text("铺设地基")
        pct < 68 -> ui.text("搭建结构")
        pct < 100 -> ui.text("完善屋顶与细节")
        else -> ui.text("已落成")
    }

    Column(
        Modifier.fillMaxWidth().testTag("tutorial-quick-build-demo"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Mode switcher: Habit (10s) vs Regular Project (4 steps)
        NativeSegments(
            listOf("habit" to ui.text("习惯任务"), "project" to ui.text("普通任务")),
            mode,
            { next ->
                if (next != mode) {
                    mode = next
                    resetDemo()
                }
            },
            icons = mapOf("habit" to "repeat", "project" to "cube"),
            textStyle = MaterialTheme.typography.labelMedium,
        )

        // 3 real built-in blueprints
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DEMO_BLUEPRINTS.forEachIndexed { i, option ->
                val active = i == blueprintIndex
                val label = if (ui.language == "en") option.enName else option.zhName
                val interaction = remember(option.id) { MutableInteractionSource() }
                Box(
                    Modifier
                        .weight(1f)
                        .height(34.dp)
                        .border(1.dp, if (active) colors.primary else colors.outlineVariant)
                        .background(if (active) colors.surfaceVariant else colors.surface)
                        .clickable(role = Role.RadioButton, interactionSource = interaction, indication = null) {
                            if (i != blueprintIndex) {
                                NativeTactileAudio.tick(context, 1140f)
                                blueprintIndex = i
                                resetDemo()
                            }
                        }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    NativeText(label, NativeTextRole.CAPTION, color = if (active) colors.primary else colors.onSurface, maxLines = 1, accent = active)
                }
            }
        }

        // Live 3D Progressive Stage + Corner Brackets + Confetti Overlay
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.dp, if (completed) NativePalette.goalBorder(dark) else colors.outlineVariant),
        ) {
            NativeProgressiveBlueprintPreview(
                blueprintId = selectedBlueprint.id,
                completionBasisPoints = completionBasisPoints,
                rotateSerial = rotateSerial,
                previewHeight = 204.dp,
            )
            // Architectural corner brackets
            Canvas(Modifier.matchParentSize()) {
                val len = 7.dp.toPx()
                val t = 1.5.dp.toPx()
                val col = (if (completed) NativePalette.goalText(dark) else colors.primary).copy(alpha = 0.72f)
                drawRect(col, Offset.Zero, Size(len, t))
                drawRect(col, Offset.Zero, Size(t, len))
                drawRect(col, Offset(size.width - len, 0f), Size(len, t))
                drawRect(col, Offset(size.width - t, 0f), Size(t, len))
                drawRect(col, Offset(0f, size.height - t), Size(len, t))
                drawRect(col, Offset(0f, size.height - len), Size(t, len))
                drawRect(col, Offset(size.width - len, size.height - t), Size(len, t))
                drawRect(col, Offset(size.width - t, size.height - len), Size(t, len))
            }
            // Top-left construction stage & percentage badge
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(colors.surface.copy(alpha = 0.88f))
                    .border(1.dp, colors.outlineVariant)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NativeText(stageLabel, NativeTextRole.CAPTION, color = if (completed) colors.primary else colors.onSurfaceVariant, maxLines = 1)
                NativeText("$pct%", NativeTextRole.CAPTION, color = colors.primary, accent = true, maxLines = 1)
            }
            // Top-right 45° rotate button
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .background(colors.surface.copy(alpha = 0.88f))
                    .border(1.dp, colors.outlineVariant),
            ) {
                NativeIconAction(ui.text("转动视角"), "rotate", {
                    NativeTactileAudio.tick(context, 1120f)
                    rotateSerial++
                })
            }
            // 100% Pixel confetti celebration burst
            if (celebrationSerial > 0 && !ui.reduceMotion) {
                DemoPixelConfetti(celebrationSerial, Modifier.matchParentSize())
            }
        }

        // Fixed-height 2-line prompt so switching modes / pausing never jumps layout
        val hintText = when {
            completed -> ui.text("{0}落成了。", blueprintName)
            mode == "habit" && habitPaused -> ui.text("已暂停，已完成的轮次会保留。")
            mode == "habit" -> ui.text("以每天阅读为例。体验里每秒算 1 轮，10 轮就建好这栋房子。")
            else -> ui.text("以写文章为例：选题、提纲、初稿、修改。每汇报一项，建筑完成四分之一。")
        }
        Text(
            hintText,
            style = MaterialTheme.typography.bodySmall,
            color = if (completed) colors.primary else colors.onSurfaceVariant,
            minLines = 2,
            maxLines = 2,
        )

        // Progress bar + numeric counter row
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (mode == "habit") {
                val remain = (10 - habitRounds).coerceIn(0, 10)
                NativeText("00:${remain.toString().padStart(2, '0')}", NativeTextRole.TITLE, color = colors.primary, accent = true)
                Box(Modifier.weight(1f)) {
                    FormalProgress(habitRounds, max = 10, segments = 10, height = 4.dp)
                }
                NativeText("$habitRounds / 10 " + ui.text("轮"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
            } else {
                val currentStepLabel = if (projectSteps < DEMO_PROJECT_STEPS.size) ui.text(DEMO_PROJECT_STEPS[projectSteps]) else ui.text("全部完成")
                NativeText(currentStepLabel, NativeTextRole.CAPTION, color = colors.primary, accent = true)
                Box(Modifier.weight(1f)) {
                    FormalProgress(projectSteps, max = 4, segments = 4, height = 4.dp)
                }
                val unitGap = if (ui.language == "en") "" else " "
                NativeText("$projectSteps / 4$unitGap" + ui.text("项"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
            }
        }

        // Action row: primary demo action + reset
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mode == "habit") {
                val primaryLabel = when {
                    completed -> ui.text("再建一次")
                    habitRunning -> ui.text("暂停")
                    habitPaused -> ui.text("继续专注")
                    else -> ui.text("开始专注")
                }
                val primaryIcon = when {
                    completed -> "reset"
                    habitRunning -> "pause"
                    else -> "play"
                }
                NativeAction(
                    label = primaryLabel,
                    onClick = {
                        NativeTactileAudio.tick(context, 1220f)
                        when {
                            completed -> { habitRounds = 0; habitPaused = false; habitRunning = true }
                            habitRunning -> { habitRunning = false; habitPaused = true }
                            else -> { habitPaused = false; habitRunning = true }
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("tutorial-demo-action"),
                    icon = primaryIcon,
                )
            } else {
                val primaryLabel = if (completed) ui.text("再建一次") else ui.text("汇报完成一项")
                NativeAction(
                    label = primaryLabel,
                    onClick = {
                        if (completed) {
                            NativeTactileAudio.tick(context, 1140f)
                            projectSteps = 0
                        } else {
                            projectSteps = (projectSteps + 1).coerceAtMost(4)
                            if (projectSteps >= 4) {
                                celebrationSerial++
                                NativeTactileAudio.chime(context)
                            } else {
                                NativeTactileAudio.tick(context, 1180f + projectSteps * 40f)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("tutorial-demo-action"),
                    icon = if (completed) "reset" else "check",
                )
            }
            FormalTextAction(ui.text("重置"), "reset", {
                NativeTactileAudio.tick(context, 1040f)
                resetDemo()
            }, enabled = habitRounds > 0 || projectSteps > 0 || habitRunning)
        }
    }
}

@Composable private fun DemoPixelConfetti(serial: Int, modifier: Modifier) {
    val palette = remember {
        listOf(Color(0xFF256244), Color(0xFF6FCE96), Color(0xFFD9A441), Color(0xFFD4523F), Color(0xFF4C8BB5), Color(0xFFF3E6C8))
    }
    var progress by remember(serial) { mutableFloatStateOf(0f) }
    LaunchedEffect(serial) {
        val startNs = withInfiniteAnimationFrameNanos { it }
        while (true) {
            val now = withInfiniteAnimationFrameNanos { it }
            val p = ((now - startNs) / 1_410_000_000f).coerceIn(0f, 1f)
            progress = p
            if (p >= 1f) break
        }
    }
    if (progress >= 1f) return
    Canvas(modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.48f
        val t = progress
        val alpha = (1f - (t * t)).coerceIn(0f, 1f)
        for (i in 0 until 42) {
            val angle = (i * 2.39996f) + (serial * 0.7f)
            val speed = 0.28f + (i % 7) * 0.11f
            val dist = size.minDimension * speed * (1f - (1f - t) * (1f - t))
            val x = kotlin.math.floor(cx + cos(angle) * dist)
            val y = kotlin.math.floor(cy + sin(angle) * dist * 0.78f + t * t * size.height * 0.34f)
            val px = kotlin.math.floor(if (i % 3 == 0) 6.dp.toPx() else 4.dp.toPx()).coerceAtLeast(2f)
            drawRect(palette[i % palette.size].copy(alpha = alpha), Offset(x, y), Size(px, px))
        }
    }
}
