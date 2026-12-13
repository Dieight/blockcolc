package com.blockcolc.preview

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.abs

/** Android touch packets with actual independent pointer IDs and pinch separation. */
internal fun dragWorld(test: ImmersivePageInstrumentation, start: List<PointF>, end: List<PointF>) {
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
    test.worldUi { w = view.width; h = view.height; view.getLocationOnScreen(origin) }
    fun pt(x: Float, y: Float) = PointF(origin[0] + w * x, origin[1] + h * y)
    fun checkGesture(from: String, to: String, action: String, start: List<PointF>, end: List<PointF>) {
        val before = evidence.targets().associateBy { it.id }
        val field = if (start.size == 2) "interfaceCameraRadius" else "interfaceCameraAzimuth"
        val previous = checkNotNull(readWorldFrame(test)).getDouble(field)
        evidence.transition(from, to, action, { dragWorld(test, start, end) }, {
            val frame = readWorldFrame(test)
            frame != null && abs(frame.getDouble(field)-previous) > .001 && worldTravelSettled(frame) &&
                evidence.targets().associateBy { it.id }.let { next ->
                    before.isNotEmpty() && before.keys == next.keys && before.all { (id, b) ->
                        val a = next.getValue(id)
                        b.left == a.left && b.top == a.top && b.bottom == a.bottom && b.right == a.right
                    }
                }
        })
        evidence.still(to)
    }
    val from = listOf(pt(.4f, .31f))
    val to = listOf(pt(.47f, .3f))
    checkGesture("quick", "quick-orbit", "gesture/rotate", from, to)
    checkGesture("quick-orbit", "quick", "gesture/rotate-back", to, from)
    val narrow = listOf(pt(.43f, .34f), pt(.57f, .34f))
    val wide = listOf(pt(.39f, .34f), pt(.61f, .34f))
    checkGesture("quick", "quick-zoom", "gesture/pinch", narrow, wide)
    evidence.transition("quick-zoom", "overview", "gesture/overview", { dragWorld(test, wide, narrow) }, {
        evidence.targetFor("overview/back") != null && readWorldFrame(test)?.let(::worldTravelSettled) == true
    })
    checkGesture("overview", "overview-zoom", "gesture/pinch", narrow, wide)
    evidence.transition("overview-zoom","quick","overview/back",{ evidence.tap("overview/back") },{
        evidence.targetFor("open/plan") != null && readWorldFrame(test)?.let(::worldTravelSettled) == true
    })
}
