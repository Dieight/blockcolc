package com.blockcolc.preview

import android.content.Intent
import android.os.Looper
import android.os.MessageQueue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal object BlockcolcWidgetRouter {
    const val EXTRA_TARGET_PAGE = "blockcolc_widget_page"
    private val allowedPages = setOf("timer", "tasks", "statistics")
    var pendingPage by mutableStateOf<String?>(null)
    fun routeFrom(intent: Intent?) {
        val requested = intent?.getStringExtra(EXTRA_TARGET_PAGE)?.takeIf { it in allowedPages } ?: return
        pendingPage = requested
        intent.removeExtra(EXTRA_TARGET_PAGE)
    }
}

private class RetainedPageMeasurement {
    var constraints: Constraints? = null
}

@Composable internal fun Modifier.retainedPageLayout(visible: Boolean): Modifier {
    val measured = remember { RetainedPageMeasurement() }
    return layout { measurable, constraints ->
        // Prewarm once per viewport. Hidden pages keep UI state without
        // making an active page lay out their dirty subtrees.
        if (!visible && constraints == measured.constraints && constraints.hasFixedWidth && constraints.hasFixedHeight) {
            layout(constraints.maxWidth, constraints.maxHeight) {}
        } else {
            val child = measurable.measure(constraints)
            measured.constraints = constraints
            layout(child.width, child.height) { if (visible) child.place(0, 0) }
        }
    }
}

/** Idle is a scheduling opportunity, not a timer bypass. The active launch
 * effect cancels/removes this handler on background, loading or interaction. */
internal suspend fun awaitNativePageIdle() = suspendCancellableCoroutine<Unit> { continuation ->
    val queue = Looper.myQueue()
    val idle = MessageQueue.IdleHandler {
        if (continuation.isActive) continuation.resume(Unit)
        false
    }
    queue.addIdleHandler(idle)
    continuation.invokeOnCancellation { queue.removeIdleHandler(idle) }
}
