package com.blockcolc.preview.world

import androidx.compose.ui.semantics.CustomAccessibilityAction
import com.blockcolc.preview.ui.NativeUi

// Compose UI 1.7.5 checks size < 32, including navigation actions.
private const val MAX_ACTIONS = 31
private const val TARGETS_PER_PAGE = MAX_ACTIONS - 2

internal fun worldAccessibilityActions(
    ui: NativeUi,
    targets: List<String>,
    labels: Map<String, String>,
    page: Int,
    onPage: (Int) -> Unit,
    onPick: (String) -> Unit,
): List<CustomAccessibilityAction> = buildList {
    val paged = targets.size > MAX_ACTIONS
    val pages = if (paged) (targets.size + TARGETS_PER_PAGE - 1) / TARGETS_PER_PAGE else 1
    val current = page.coerceIn(0, pages - 1)
    val start = current * TARGETS_PER_PAGE
    val end = if (paged) minOf(start + TARGETS_PER_PAGE, targets.size) else targets.size
    fun turn(label: String, destination: Int) {
        val hint = ui.text("第 {0} 页，共 {1} 页", destination + 1, pages)
        add(CustomAccessibilityAction(ui.text(label) + " · " + hint) { onPage(destination); true })
    }
    if (current > 0) turn("上一页", current - 1)
    for (index in start until end) {
        val id = targets[index]
        val title = labels[id] ?: id
        // Repeated habit and reward names must remain distinct action labels.
        val target = if (paged) "${index + 1} · $title" else title
        add(CustomAccessibilityAction(ui.text("查看 {0}", target)) { onPick(id); true })
    }
    if (current + 1 < pages) turn("下一页", current + 1)
}
