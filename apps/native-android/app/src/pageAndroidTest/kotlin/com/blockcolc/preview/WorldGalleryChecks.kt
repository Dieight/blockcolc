package com.blockcolc.preview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.blockcolc.domain.DomainEngine
import org.json.JSONArray
import org.json.JSONObject

/** The tours use the selected real building and previously saved contributions. */
internal fun checkWorldGallery(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, selectedRange: Boolean) {
    fun has(id: String) = evidence.targets().any { it.id == id }
    fun aligned(shot: String, project: String? = null): Boolean {
        val f = readWorldFrame(test) ?: return false
        return f.optString("interfaceShot") == shot && (project == null || f.optString("interfaceBuilding") == project) &&
            worldTravelSettled(f)
    }
    fun route(from: String, to: String, action: String, arrive: () -> Boolean) =
        evidence.transition(from, to, action, { evidence.tap(action) }, arrive)
    fun expect(id: String) = evidence.targets().single { it.id == id }.text
    fun rows(a: JSONArray) = List(a.length()) { a.getJSONObject(it) }
    val baseline = readWorldWorkspace(test)
    val saved = baseline.domain.projectionJson()
    val projects = rows(saved.getJSONArray("projects")).filter { it.getString("status") != "deleted" }
        .sortedByDescending { it.getString("status") == "monument" }
    val sessions = rows(saved.getJSONArray("focusHistory"))
    check(projects.size == 3 && projects.first().getString("status") == "monument")
    var firstProjectedId: String? = null
    fun buildingState(index: Int): Boolean {
        val p = projects[index]
        val id = p.getString("id")
        if (!has("gallery/subject") || !expect("gallery/subject").contains(p.getString("title"))) return false
        if (firstProjectedId != id) {
            firstProjectedId = id
            evidence.observation("gallery-first-projection", JSONObject().put("projectId", id)
                .put("worldShot", shotReceipt(readWorldFrame(test))))
        }
        return aligned("GALLERY", id)
    }
    fun buildingProof(index: Int, scene: String) {
        val p = projects[index]
        val id = p.getString("id")
        val attributed = sessions.filter { it.getString("projectId") == id }
        val minutes = attributed.sumOf { it.getLong("actualDurationMs") } / 60_000
        val completed = attributed.count { it.getString("status").startsWith("completed") && it.getLong("actualDurationMs") > 0 }
        val percent = DomainEngine.progress(p) / 100
        val subjects = expect("gallery/subject")
        val number = Regex("""\d+""")
        check(subjects.contains(p.getString("title")) && (if (percent == 100) subjects.contains("落成") else subjects.contains("$percent%")))
        check(number.find(expect("gallery/contribution"))?.value?.toLong() == minutes)
        check(number.find(expect("gallery/record"))?.value?.toInt() == completed)
        check(expect("gallery/track").replace(" ", "").contains("${index + 1}/${projects.size}"))
        val receipt = evidence.database(scene)
        check(receipt.getString("domainSha256") == baseline.domain.sha256)
        val gpu = checkNotNull(readWorldFrame(test))
        check(gpu.getJSONObject("ownerIdentities").has("building:$id"))
        evidence.observation(scene, JSONObject().put("projectId", id).put("persistedTitle", p.getString("title"))
            .put("progressPercent", percent).put("completed", completed).put("minutes", minutes)
            .put("renderedBuildingId", gpu.getString("interfaceBuilding")).put("index", index + 1))
        evidence.still(scene)
    }
    route("quick", "overview", "overview/open") { has("nav/statistics") }
    route("overview", "statistics", "nav/statistics") { has("gallery/open") && has("day/range") }
    fun shownDates() = evidence.targets().map { it.id }.filter { it.matches(Regex("""day/\d{4}-\d{2}-\d{2}""")) }.sorted()
    if (selectedRange) {
        evidence.tap("week/prev")
        waitForVisual("earlier calendar week") { has("week/next") }
        val days = shownDates()
        check(days.size >= 6)
        val from = days[1]
        val to = days[days.lastIndex - 1]
        evidence.tap(from)
        waitForVisual("first selected date") { expect("display").contains(from.takeLast(5)) }
        evidence.tap("day/range")
        waitForVisual("range selection enabled") { expect("day/range").contains("✓") }
        evidence.tap(to)
        waitForVisual("selected dates visible") { expect("display").contains(from.takeLast(5)) && expect("display").contains(to.takeLast(5)) }
    }
    val beforeDays = shownDates()
    check(beforeDays.isNotEmpty())
    val dates = expect("display")
    val calendar = if (selectedRange) "calendar-range" else "calendar"
    evidence.still("$calendar-before-gallery")
    route(calendar, "gallery-first", "gallery/open") { buildingState(0) }
    buildingProof(0, "gallery-first")
    route("gallery-first", "gallery-second", "gallery/next") { buildingState(1) }
    buildingProof(1, "gallery-second")
    val track = evidence.targets().single { it.id == "gallery/track" }
    evidence.transition("gallery-second", "gallery-third", "gallery/next", {
        val start = SystemClock.uptimeMillis()
        val width = test.activity.resources.displayMetrics.widthPixels
        fun touch(kind: Int, ratio: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), kind,
                (track.x - ratio * width * .16f).coerceAtLeast(2f), track.y, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(test.uiAutomation.injectInputEvent(event, true))
            } finally { event.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, 0f)
        try {
            for (step in 1..8) { SystemClock.sleep(24); touch(MotionEvent.ACTION_MOVE, step / 8f) }
            touch(MotionEvent.ACTION_UP, 1f)
        } catch (error: Throwable) { touch(MotionEvent.ACTION_CANCEL, 1f); throw error }
    }, { buildingState(2) }, "gallery/track")
    buildingProof(2, "gallery-third")
    route("gallery-third", "gallery-second-return", "gallery/previous") { buildingState(1) }
    buildingProof(1, "gallery-second-return")
    route("gallery-second-return", "$calendar-restored", "gallery/exit") {
        aligned("STANDARD") && has("gallery/open") && has("display") && (!selectedRange || has("week/next")) &&
            shownDates() == beforeDays && expect("display") == dates
    }
    evidence.still("$calendar-restored")
    check(evidence.database("$calendar-restored").getString("domainSha256") == baseline.domain.sha256)
    evidence.observation("$calendar-restored", JSONObject().put("changedRange", selectedRange)
        .put("firstVisibleDate", beforeDays.first()).put("lastVisibleDate", beforeDays.last()).put("display", dates))
}
