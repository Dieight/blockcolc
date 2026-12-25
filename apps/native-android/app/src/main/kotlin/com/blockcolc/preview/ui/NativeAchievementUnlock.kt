package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.AchievementProgress
import com.blockcolc.presentation.AchievementReceiptActions
import com.blockcolc.presentation.CelebrationBurst
import com.blockcolc.presentation.CelebrationKind
import com.blockcolc.presentation.CelebrationTimeline
import com.blockcolc.presentation.RoomPresentationProjection
import java.util.concurrent.atomic.AtomicBoolean

/** Non-modal top celebration banner for achievement unlocks, matching the Daily
 * Goal & Building Completion plaque with a distinct porcelain-indigo starburst
 * fireworks celebration. Local durable receipts still gate acknowledgement: a
 * failed write keeps the banner visible and retryable with no silent drop. */
@Composable fun NativeAchievementUnlock(
    entries: List<AchievementProgress>,
    runtime: AchievementReceiptActions,
    canPresent: Boolean = true,
    includeHistorical: Boolean = true,
    eligible: Set<String> = emptySet(),
    minimal: Boolean = false,
    glassTransparency: Int = 100,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    var seen by remember(runtime) { mutableStateOf<Set<String>?>(null) }
    var loading by remember(runtime) { mutableStateOf(false) }
    var saving by remember(runtime) { mutableStateOf(false) }
    var error by remember(runtime) { mutableStateOf(false) }
    var deferredIds by remember(runtime) { mutableStateOf<Set<String>>(emptySet()) }
    var heldBatch by remember(runtime) { mutableStateOf<List<AchievementProgress>>(emptyList()) }
    var foldingOut by remember(runtime) { mutableStateOf(false) }
    val unfold = remember(runtime) { Animatable(if (ui.reduceMotion) 1f else 0f) }
    val dragOffset = remember(runtime) { Animatable(0f) }
    val alive = remember(runtime) { AtomicBoolean(true) }
    DisposableEffect(runtime) { onDispose { alive.set(false) } }
    fun read() {
        if (loading) return
        loading = true
        error = false
        runtime.readAchievementReceipts { value, failed ->
            if (alive.get()) {
                loading = false
                seen = value
                error = failed || value == null
            }
        }
    }
    LaunchedEffect(runtime) { read() }
    val pending = seen?.let { known ->
        entries.filter { it.unlocked && it.definition.id !in known && (includeHistorical || it.definition.id in eligible) }
    }.orEmpty()
    val deferred = pending.isNotEmpty() && pending.all { it.definition.id in deferredIds }
    val liveBatch = if (canPresent && pending.isNotEmpty() && !deferred) pending else emptyList()

    LaunchedEffect(error) {
        if (error && dragOffset.value != 0f) {
            dragOffset.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 520f))
        }
    }

    LaunchedEffect(canPresent, liveBatch, ui.reduceMotion) {
        if (!canPresent) {
            foldingOut = false
            heldBatch = emptyList()
            unfold.snapTo(0f)
            dragOffset.snapTo(0f)
        } else if (liveBatch.isNotEmpty()) {
            foldingOut = false
            heldBatch = liveBatch
            dragOffset.snapTo(0f)
            if (ui.reduceMotion) unfold.snapTo(1f)
            else unfold.animateTo(1f, tween(360, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
        } else if (heldBatch.isNotEmpty()) {
            foldingOut = true
            if (!ui.reduceMotion) unfold.animateTo(0f, tween(280, easing = FastOutSlowInEasing))
            heldBatch = emptyList()
            foldingOut = false
            dragOffset.snapTo(0f)
        }
    }

    val safeTopInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)

    var errorBannerDismissed by remember(includeHistorical) { mutableStateOf(false) }
    if (includeHistorical && canPresent && error && !errorBannerDismissed && (seen == null || deferred) && heldBatch.isEmpty()) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(safeTopInsets)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
            ) {
                CelebrationTopPlate(
                    minimal = minimal,
                    style = CelebrationPlateStyle.ACHIEVEMENT,
                    eyebrow = ui.text("新的成就"),
                    title = ui.text("新的成就"),
                    subtitle = ui.text(if (seen == null) "成就展示回执读取失败，请重试。" else "展示回执未保存，请重试。"),
                    glassTransparency = glassTransparency,
                    active = false,
                    actionLabel = ui.text("重试"),
                    actionPending = loading,
                    onAction = {
                        errorBannerDismissed = false
                        if (seen == null) read() else deferredIds = emptySet()
                    },
                    secondaryActionLabel = ui.text("稍后再试"),
                    onSecondaryAction = { errorBannerDismissed = true },
                )
            }
        }
        return
    }

    val batch = heldBatch.takeIf { it.isNotEmpty() } ?: return
    val batchKey = batch.joinToString("|") { it.definition.id }
    val hasFreshUnlock = batch.any { it.definition.id in eligible }
    val autoAckAllowed = batch.all { it.definition.id in eligible }
    val deferBatch = { deferredIds = deferredIds + batch.map { it.definition.id } }

    fun acknowledge() {
        if (saving || foldingOut || batch.isEmpty()) return
        saving = true
        error = false
        val ids = batch.map { it.definition.id }
        runtime.acknowledgeAchievements(ids) { value, failed ->
            if (alive.get()) {
                saving = false
                if (!failed && value != null) {
                    seen = value
                    deferredIds = deferredIds - ids.toSet()
                }
                error = failed || value == null
            }
        }
    }

    var fireworksFinished by remember(batchKey) { mutableStateOf(false) }
    var autoAckRequested by remember(batchKey) { mutableStateOf(false) }
    var sounded by remember(batchKey) { mutableStateOf(false) }
    val fireworksTimeline = remember(batchKey) { CelebrationTimeline() }
    val fireworksElapsed = remember(batchKey) { mutableLongStateOf(0L) }

    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(batchKey, canPresent, hasFreshUnlock) {
        if (canPresent && hasFreshUnlock && !sounded) {
            NativeTactileAudio.achievementChime(context)
            NativeHaptics.confirm(view)
            sounded = true
        }
    }
    LaunchedEffect(batchKey, fireworksFinished, autoAckAllowed, canPresent, error) {
        if (canPresent && autoAckAllowed && fireworksFinished && !autoAckRequested && !error && !foldingOut) {
            autoAckRequested = true
            acknowledge()
        }
    }

    BackHandler(enabled = canPresent && !foldingOut && !saving) {
        if (error) deferBatch() else acknowledge()
    }

    val first = batch.first()
    val firstTitle = ui.text(first.definition.title)
    val firstFurnishing = RoomPresentationProjection.items.firstOrNull { it.achievementId == first.definition.id }
    val furnishingLine = firstFurnishing?.let { item ->
        ui.text("解锁摆设：{0}", if (ui.language == "en") item.englishTitle else item.title)
    }
    val subtitle = if (batch.size == 1) ui.text(first.definition.description) else ui.text("另有 {0} 项已同步解锁", batch.size - 1)
    val detailLine = if (batch.size == 1) furnishingLine else furnishingLine ?: ui.text(first.definition.description)
    val sealLabel = when {
        batch.size > 1 -> ui.text("{0} 项成就", batch.size)
        else -> null
    }
    val eyebrow = ui.text(if (first.definition.hidden) "隐藏成就" else "新的成就")

    Box(Modifier.fillMaxSize()) {
        if (hasFreshUnlock && !fireworksFinished && !foldingOut) {
            key(batchKey) {
                NativeCelebrationBurst(
                    burst = CelebrationBurst(1, CelebrationKind.ACHIEVEMENT),
                    active = canPresent && !foldingOut,
                    banner = false,
                    minimal = minimal,
                    glassTransparency = glassTransparency,
                    timeline = fireworksTimeline,
                    elapsedState = fireworksElapsed,
                ) {
                    fireworksFinished = true
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(safeTopInsets)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .testTag("achievement-celebration-plaque")
                .semantics { liveRegion = LiveRegionMode.Polite }
                .dismissibleTopPlaque(
                    unfold = unfold,
                    dragOffset = dragOffset,
                    dragEnabled = !saving && !foldingOut,
                    clickEnabled = !saving && !foldingOut && !error,
                    onClick = { acknowledge() },
                    onSwipeDismiss = { if (error) deferBatch() else acknowledge() },
                ),
        ) {
            CelebrationTopPlate(
                minimal = minimal,
                style = CelebrationPlateStyle.ACHIEVEMENT,
                eyebrow = eyebrow,
                title = firstTitle,
                subtitle = subtitle,
                detailLine = detailLine,
                sealLabel = sealLabel,
                glassTransparency = glassTransparency,
                active = canPresent && !foldingOut && hasFreshUnlock && !error,
                actionLabel = when {
                    error -> ui.text("重试")
                    !autoAckAllowed || saving -> ui.text("全部关闭")
                    else -> null
                },
                actionPending = saving,
                onAction = if (error || !autoAckAllowed || saving) ({ acknowledge() }) else null,
                errorMessage = if (error) ui.text("展示回执未保存，请重试。") else null,
                secondaryActionLabel = if (error) ui.text("稍后再试") else null,
                onSecondaryAction = if (error) deferBatch else null,
            )
        }
    }
}
