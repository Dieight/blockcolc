package com.blockcolc.preview.world

import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.blockcolc.world.WorldInterfaceTarget
import com.blockcolc.world.WorldInterfaceControls
import kotlin.math.ceil
import kotlin.math.floor

/** The accessibility tree and direct touch share the visible screen rectangles. */
internal class WorldSceneAccessibility(
    private val view: View,
    private val controls: WorldInterfaceControls,
    private val activate: (String) -> Unit,
    private val english: Boolean,
    private val scene: () -> com.blockcolc.world.WorldInterfaceScene
) : View.AccessibilityDelegate() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private val ids = mutableMapOf<String, Int>()
    private var next = 1
    private var focused = NONE
    private var hovered = NONE
    private val original = view.importantForAccessibility

    private fun number(key: String) = ids.getOrPut(key) { next++ }
    private fun target(id: Int) = controls.interfaceTargets().firstOrNull { number(it.id) == id }
    private fun spokenName(item: WorldInterfaceTarget) = when (item.id) {
        "gallery/track" -> if (english) "Next building, ${item.text}" else "切换建筑，${item.text}"
        else -> item.text
    }
    private fun rangeFor(item: WorldInterfaceTarget): com.blockcolc.world.WorldInterfaceTimeScale? = when (item.id) {
        "clock/scale", "clock/idle" -> scene().timeScale
        "gallery/track" -> scene().objects.firstOrNull { it.id == item.id && it.count > 1 }?.let {
            com.blockcolc.world.WorldInterfaceTimeScale(it.position + 1, 1, it.count, 1)
        }
        else -> null
    }

    private fun bounds(item: WorldInterfaceTarget) = Rect(floor(item.left).toInt(), floor(item.top).toInt(),
        ceil(item.right).toInt(), ceil(item.bottom).toInt())

    private val provider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            if (id == View.NO_ID) {
                val info = AccessibilityNodeInfo.obtain(view)
                view.onInitializeAccessibilityNodeInfo(info)
                for (item in controls.interfaceTargets()) info.addChild(view, number(item.id))
                return info
            }
            val item = target(id) ?: return null
            val rect = bounds(item)
            if (!rect.intersect(0, 0, view.width, view.height)) return null
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            return AccessibilityNodeInfo.obtain().apply {
                setSource(view, id)
                setParent(view)
                packageName = view.context.packageName
                className = if (item.action.isEmpty()) "android.widget.TextView" else "android.widget.Button"
                contentDescription = spokenName(item)
                viewIdResourceName = "${view.context.packageName}:id/world_${item.id.replace(Regex("[^a-zA-Z0-9_]"), "_")}"
                setBoundsInParent(rect)
                rect.offset(location[0], location[1])
                setBoundsInScreen(rect)
                isEnabled = true
                isVisibleToUser = view.isShown
                isFocusable = true
                isAccessibilityFocused = focused == id
                addAction(if (focused == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                    else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                isClickable = item.action.isNotEmpty()
                if (isClickable) addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                rangeFor(item)?.let { range ->
                    if (item.id != "clock/idle") className = "android.widget.SeekBar"
                    rangeInfo=AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                        range.minMinutes.toFloat(),range.maxMinutes.toFloat(),range.minutes.toFloat())
                    isScrollable=true
                    if(range.minutes<range.maxMinutes)addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    if(range.minutes>range.minMinutes)addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                    if(android.os.Build.VERSION.SDK_INT>=24)addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
                }
            }
        }

        override fun findFocus(focus: Int): AccessibilityNodeInfo? =
            if (focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focused != NONE) createAccessibilityNodeInfo(focused) else null

        override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
            if (id == View.NO_ID) return view.performAccessibilityAction(action, arguments)
            val item = target(id) ?: return false
            val range = rangeFor(item)
            if (range != null) {
                val next=when{
                    action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD->range.minutes+range.stepMinutes
                    action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD->range.minutes-range.stepMinutes
                    android.os.Build.VERSION.SDK_INT>=24&&action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id->{
                        val value=arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,Float.NaN)?:return false
                        if(!value.isFinite())return false
                        kotlin.math.round(value).toInt()
                    }
                    else->null
                }
                if(next!=null){
                    val value = next.coerceIn(range.minMinutes, range.maxMinutes)
                    activate(if (item.id == "gallery/track") "gallery/seek/" + (value - 1) else "time/commit/$value")
                    event(id,AccessibilityEvent.TYPE_VIEW_SELECTED)
                    return true
                }
            }
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> {
                    if (item.action.isEmpty()) return false
                    activate(item.action)
                    event(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (focused == id) return false
                    if (focused != NONE) event(focused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    focused = id
                    event(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focused != id) return false
                    focused = NONE
                    event(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                }
                else -> return false
            }
            return true
        }
    }

    override fun getAccessibilityNodeProvider(host: View) = provider

    fun install() {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        view.accessibilityDelegate = this
        view.setOnHoverListener { _, e ->
            if (!manager.isTouchExplorationEnabled) return@setOnHoverListener false
            val item = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else
                controls.interfaceTargets().filter { bounds(it).contains(e.x.toInt(), e.y.toInt()) }
                    .minByOrNull { (it.x-e.x)*(it.x-e.x)+(it.y-e.y)*(it.y-e.y) }
            val id = item?.let { number(it.id) } ?: NONE
            if (id != hovered) {
                if (id != NONE) event(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
                if (hovered != NONE) event(hovered, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                hovered = id
            }
            id != NONE || e.actionMasked == MotionEvent.ACTION_HOVER_EXIT
        }
        changed()
    }

    fun changed() {
        if (focused != NONE && target(focused) == null) focused = NONE
        if (manager.isEnabled) view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    fun close() {
        view.setOnHoverListener(null)
        view.accessibilityDelegate = null
        view.importantForAccessibility = original
    }

    private fun event(id: Int, type: Int) {
        if (!manager.isEnabled) return
        val event = AccessibilityEvent.obtain(type)
        event.setSource(view, id)
        event.packageName = view.context.packageName
        event.contentDescription = target(id)?.let(::spokenName)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }

    private companion object { const val NONE = Int.MIN_VALUE }
}
