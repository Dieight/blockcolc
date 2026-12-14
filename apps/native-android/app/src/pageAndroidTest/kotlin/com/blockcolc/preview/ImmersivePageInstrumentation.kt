package com.blockcolc.preview

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.util.ArrayDeque

/** SDK-only device runner. The three packages (release, ordinary diagnostic,
 * and this target) have separate application IDs and separate data directories. */
class ImmersivePageInstrumentation : Instrumentation() {
    lateinit var arguments: Bundle
        private set
    @Volatile private var resumed: Activity? = null
    val activity: Activity get() = checkNotNull(resumed) { "The production activity is not resumed" }

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        this.arguments = arguments ?: Bundle()
        start()
    }
    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        if (activity.packageName == targetContext.packageName) resumed = activity
    }
    override fun callActivityOnDestroy(activity: Activity) {
        if (resumed === activity) resumed = null
        super.callActivityOnDestroy(activity)
    }

    override fun onStart() {
        val result = Bundle()
        val suite = arguments.getString("suite") ?: "visuals"
        try {
            check(targetContext.packageName == "com.blockcolc.preview.pages")
            when {
                suite == "visuals" || suite == "prepare" || suite == "lifecycle" -> prepareImmersiveVisuals(this)
                suite == "prepare-performance" -> prepareImmersivePerformance(this)
                suite.startsWith("flow-") -> prepareImmersiveWorkspace(this)
                else -> error("Unknown page suite: $suite")
            }
            if (suite != "prepare" && suite != "prepare-performance") {
                if(suite=="flow-friends")checkImmersiveFriends(this)
                else {
                    launch()
                    when (suite) {
                        "visuals" -> checkImmersiveVisuals(this)
                        "lifecycle" -> checkWorldLifecycle(this)
                        else -> checkImmersiveFlows(this)
                    }
                }
            }
            result.putString("stream", "PASS $suite\n")
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            runCatching { screenshot("$suite-failure") }
            val tree = runCatching { labelsOnScreen().joinToString(" | ") }.getOrDefault("")
            val diagnostic = failure.stackTraceToString() + "\nVisible controls: " + tree
            result.putString("stream", "FAIL $suite\n$diagnostic\n")
            android.util.Log.e("BlockcolcPages", diagnostic)
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    fun launch(): Activity {
        val intent = checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(targetContext.packageName))
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return startActivitySync(intent).also { waitForIdleSync() }
    }
    fun stopActivity() {
        resumed?.let { current -> runOnMainSync { current.finishAndRemoveTask() } }
        waitForIdleSync()
    }

    internal fun nodes(): List<AccessibilityNodeInfo> {
        if(android.os.Build.VERSION.SDK_INT>=34)uiAutomation.clearCache()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        uiAutomation.rootInActiveWindow?.let(queue::add)
        val found = mutableListOf<AccessibilityNodeInfo>()
        while (queue.isNotEmpty() && found.size < 3000) {
            val node = queue.removeFirst()
            found.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return found
    }
    private fun labels(node: AccessibilityNodeInfo): List<String> =
        listOfNotNull(node.text, node.contentDescription).flatMap { value ->
            listOf(value.toString()) + value.toString().split('\n', ',').map(String::trim)
        }.filter(String::isNotBlank)

    fun labelsOnScreen(): List<String> = nodes().filter { it.isVisibleToUser }.flatMap(::labels).distinct()
    fun find(vararg labels: String): AccessibilityNodeInfo? {
        val matches = nodes().filter { node -> this.labels(node).any { it in labels } }
        return matches.firstOrNull { it.isVisibleToUser && it.isClickable }
            ?: matches.firstOrNull { it.isVisibleToUser } ?: matches.firstOrNull()
    }

    fun waitFor(vararg labels: String): AccessibilityNodeInfo = waitFor(15_000, *labels)
    fun waitFor(timeoutMs: Long, vararg labels: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var scrollAt = SystemClock.uptimeMillis() + 1_200
        var backwards = false
        while (SystemClock.uptimeMillis() < deadline) {
            val match = find(*labels)
            if (match != null) {
                if (match.isVisibleToUser) return match
                match.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            }
            if (SystemClock.uptimeMillis() >= scrollAt) {
                val move = if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                if (nodes().none { it.isVisibleToUser && it.isScrollable && it.performAction(move) }) backwards = !backwards
                scrollAt = SystemClock.uptimeMillis() + 450
            }
            SystemClock.sleep(90)
        }
        error("Could not locate ${labels.toList()}. Visible: ${labelsOnScreen()}")
    }

    fun click(vararg labels: String) {
        val node = waitFor(*labels)
        var parent: AccessibilityNodeInfo? = node
        while (parent != null) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            parent = parent.parent
        }
        val rect = Rect().also(node::getBoundsInScreen)
        check(!rect.isEmpty) { "Empty touch target for ${labels.toList()}" }
        tap(rect.exactCenterX(), rect.exactCenterY())
    }
    fun tap(x: Float, y: Float, holdMillis: Long = 0L): Long {
        val down = SystemClock.uptimeMillis()
        var up = down
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            if (action == MotionEvent.ACTION_UP && holdMillis > 0) SystemClock.sleep(holdMillis)
            val timestamp = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_UP) up = timestamp
            val event = MotionEvent.obtain(down, timestamp, action, x, y, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(uiAutomation.injectInputEvent(event, true)) { "Touch injection failed at ($x, $y)" }
            } finally { event.recycle() }
        }
        return up - down
    }
    fun setText(label: String, value: String) {
        val node = waitFor(label)
        val data = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        var ancestor: AccessibilityNodeInfo? = node
        while (ancestor != null) {
            if (ancestor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data)) return
            ancestor = ancestor.parent
        }
        // Some input decorators expose the hint and editable child separately.
        click(label)
        val focused = uiAutomation.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        check(focused?.isEditable == true && focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data)) {
            "Could not type into $label"
        }
    }
    fun screenshot(label: String): File {
        require(label.matches(Regex("[a-zA-Z0-9_.-]{1,120}")))
        val dir = File(targetContext.filesDir, "page-instrumentation").apply { mkdirs() }
        val file = File(dir, "$label.png")
        val image = checkNotNull(uiAutomation.takeScreenshot())
        try {
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
        return file
    }
}
