package com.blockcolc.preview

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

/** Android touch packets with actual independent pointer IDs and pinch separation. */
private fun drag(test: ImmersivePageInstrumentation, start: List<PointF>, end: List<PointF>) {
    require(start.size in 1..2 && end.size == start.size)
    val down = SystemClock.uptimeMillis()
    val properties = Array(start.size) { i -> MotionEvent.PointerProperties().apply {
        id = i
        toolType = MotionEvent.TOOL_TYPE_FINGER
    } }
    fun inject(action: Int, count: Int, fraction: Float) {
        val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
            x = start[i].x + fraction * (end[i].x - start[i].x)
            y = start[i].y + fraction * (end[i].y - start[i].y)
            pressure = 1f
            size = .1f
        } }
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
    }
    inject(MotionEvent.ACTION_DOWN, 1, 0f)
    if (start.size == 2) inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, 0f)
    for (step in 1..9) {
        SystemClock.sleep(28)
        inject(MotionEvent.ACTION_MOVE, start.size, step / 9f)
    }
    if (start.size == 2) inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, 1f)
    inject(MotionEvent.ACTION_UP, 1, 1f)
}

internal fun checkWorldGestures(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence) {
    val view = test.activity.window.decorView
    var w = 0
    var h = 0
    val origin = IntArray(2)
    test.runOnMainSync { w = view.width; h = view.height; view.getLocationOnScreen(origin) }
    fun pt(x: Float, y: Float) = PointF(origin[0] + w * x, origin[1] + h * y)
    fun moved(initial: Map<String, PhysicalObject>) = evidence.targets().any { after ->
        initial[after.id]?.let { before -> abs(after.x - before.x) + abs(after.y - before.y) > w * .018f } == true
    }
    fun checkGesture(from: String, to: String, action: String, start: List<PointF>, end: List<PointF>) {
        val before = evidence.targets().associateBy { it.id }
        evidence.transition(from, to, action, { drag(test, start, end) }, { moved(before) })
        evidence.still(to)
    }
    fun has(id: String) = evidence.targets().any { it.id == id }
    fun clock(): PhysicalObject = evidence.targets().first { it.id == "clock" }
    fun moveDistrict(from: String, to: String, reverse: Boolean, marker: String) {
        val left = listOf(pt(.35f, .38f), pt(.43f, .5f))
        val right = listOf(pt(.67f, .38f), pt(.75f, .5f))
        val action = if (reverse) "gesture/previous" else "gesture/next"
        evidence.transition(from, to, action, { drag(test, if (reverse) left else right, if (reverse) right else left) }, { has(marker) })
    }
    moveDistrict("timer", "tasks", false, "open/projects")
    moveDistrict("tasks", "timer", true, "open/plan")
    evidence.transition("timer", "plan", "gesture/detail", {
        val target = clock()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, target.x, target.y, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(test.uiAutomation.injectInputEvent(event, true))
            } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN)
        try { SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 90L) } finally { send(MotionEvent.ACTION_UP) }
    }, { has("plan/mode") }, physicalId = "clock")
    evidence.transition("plan", "timer", "back", { evidence.tap("back") }, { has("open/plan") })
    checkGesture("timer", "timer-orbit", "gesture/rotate", listOf(pt(.46f, .46f)), listOf(pt(.54f, .44f)))
    checkGesture("timer-orbit", "timer-zoom", "gesture/pinch", listOf(pt(.43f, .45f), pt(.57f, .45f)),
        listOf(pt(.39f, .45f), pt(.61f, .45f)))
    evidence.transition("timer-zoom", "focus", "gesture/primary", {
        val target = clock()
        test.tap(target.x, target.y)
        SystemClock.sleep(100)
        test.tap(target.x, target.y)
    }, { has("open/end") }, physicalId = "clock")
    evidence.still("focus")
}
