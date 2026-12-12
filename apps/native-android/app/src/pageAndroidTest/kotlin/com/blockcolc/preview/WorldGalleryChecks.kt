package com.blockcolc.preview

import android.accessibilityservice.AccessibilityService
import android.graphics.PointF
import android.graphics.Rect
import com.blockcolc.presentation.WorkspaceProjection
import org.json.JSONObject
import java.time.LocalDate

/** Use the same display coordinates as a finger. Never dispatch an action directly. */
internal fun checkWorldGallery(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, selectedRange: Boolean) {
    val baseline = readWorldWorkspace(test)
    val workspace = WorkspaceProjection.from(baseline.domain,System.currentTimeMillis())
    val today = LocalDate.parse(workspace.today)
    val start = today.minusDays(6).toString()
    val week = workspace.range(start,workspace.today)
    check(week.durationMs == 22*3_600_000L)
    val buildings = workspace.memories.buildings.sortedByDescending { it.status == "monument" }
    check(buildings.size == 3 && buildings.first().status == "monument")
    fun back() = check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    fun sameDatabase(name: String) = check(evidence.database(name).getString("domainSha256") == baseline.domain.sha256)
    fun aligned(shot: String, id: String? = null): Boolean {
        val frame = readWorldFrame(test) ?: return false
        return frame.optString("interfaceShot") == shot && worldTravelSettled(frame) &&
            (id == null || frame.optString("interfaceBuilding") == id &&
                frame.optJSONObject("ownerIdentities")?.has("building:$id") == true)
    }
    fun building(index: Int): Boolean {
        val goal = buildings[index]
        val ink = evidence.targets().associateBy { it.id }
        return aligned("GALLERY",goal.id) && ink["gallery/subject"]?.text?.contains(goal.title) == true &&
            ink["gallery/track"]?.text?.replace(" ","")?.contains("${index+1}/3") == true
    }
    fun proof(index: Int, scene: String) {
        val goal = buildings[index]
        val text = evidence.targets().single { it.id == "gallery/subject" }.text
        check(text.contains(goal.title))
        check(if (goal.progress == 10000) text.contains("已落成") else text.contains("${goal.progress/100}%"))
        sameDatabase(scene)
        evidence.observation(scene,JSONObject().put("buildingId",goal.id).put("progress",goal.progress)
            .put("durationMs",goal.durationMs).put("index",index+1).put("title",goal.title))
        evidence.still(scene)
    }
    fun calendar() = test.find("专注日历","Focus calendar")?.takeIf { it.refresh() }?.stateDescription?.toString()
    fun statistics() = test.find("专注热力图","Focus heatmap") != null &&
        test.find("全部建筑","All buildings") != null && evidence.targets().none { it.id.startsWith("day/") }
    fun overview() = aligned("OVERVIEW") && evidence.targets().any { it.id == "overview/summary" }
    fun body(index: Int): PointF {
        val id = buildings[index].id
        val point = test.worldUi {
            val world = checkNotNull(nativeWorld(test.activity.window.decorView))
            val origin = IntArray(2).also(world::getLocationOnScreen)
            // Read-only ray scan locates a visible triangle, even on a rotated viewport.
            // The subsequent Android down/up must still traverse both real dispatch gates.
            val points = (0..16).flatMap { row -> (0..16).map { col ->
                PointF(world.width*(.10f+.05f*col),world.height*(.22f+.041f*row))
            } }.sortedBy { (it.x/world.width-.5f)*(it.x/world.width-.5f) + (it.y/world.height-.52f)*(it.y/world.height-.52f) }
            val pick = checkNotNull(points.firstOrNull { world.visibleBuildingAt(it.x,it.y) == id }) { "No visible building $id" }
            PointF(origin[0]+pick.x,origin[1]+pick.y)
        }
        evidence.observation("visible-mesh",JSONObject().put("id",id).put("x",point.x.toDouble()).put("y",point.y.toDouble()))
        return point
    }
    fun swipe(point: PointF, forward: Boolean) {
        val delta = test.activity.resources.displayMetrics.widthPixels * (if (forward) -.16f else .16f)
        dragWorld(test,listOf(point),listOf(PointF(point.x+delta,point.y)))
    }
    fun trackTap(forward: Boolean) {
        val mark = evidence.targets().single { it.id == "gallery/track" }
        val x = mark.x + (if (forward) mark.right-mark.x else mark.left-mark.x)*.48f
        evidence.observation("half-track",JSONObject().put("x",x.toDouble()).put("y",mark.y.toDouble())
            .put("centerX",mark.x.toDouble()).put("forward",forward))
        test.tap(x,mark.y)
    }

    evidence.transition("quick","overview","overview/open",{ evidence.tap("overview/open") },::overview)
    evidence.still("overview")
    if (!selectedRange) {
        val roof = body(0)
        evidence.transition("overview","direct-monument","building/tap/"+buildings[0].id,
            { test.tap(roof.x,roof.y) },{ building(0) })
        proof(0,"direct-monument")
        val facade = body(0)
        evidence.transition("direct-monument","overview-return","building/tap/"+buildings[0].id,
            { test.tap(facade.x,facade.y) },::overview)
        evidence.still("overview-return")
        sameDatabase("overview-return")
    }
    evidence.transition("overview","statistics","nav/statistics",{ evidence.tap("nav/statistics") },{
        statistics() && calendar()?.let { it.contains(start) && it.contains(workspace.today) } == true
    })
    val selected = checkNotNull(calendar())
    check(test.find("本段建筑","Selected dates") != null)
    evidence.observation("seven-days",JSONObject().put("selection",selected).put("durationMs",week.durationMs))
    evidence.still("seven-days")
    if (selectedRange) {
        val id = week.targets.filter { !it.unknown }.groupBy { it.buildingId }.maxBy { (_, entries) -> entries.sumOf { it.durationMs } }.key
        val index = buildings.indexOfFirst { it.id == id }
        check(index == 2 && week.targets.filter { it.buildingId == id }.sumOf { it.durationMs } == 20*3_600_000L)
        val row = buildings[index].title + "  ›"
        val before = Rect().also(test.waitFor(row)::getBoundsInScreen)
        check(!before.isEmpty)
        evidence.still("contribution-before")
        evidence.transition("contribution","contribution-building","gallery/period/$id",{
            test.tap(before.exactCenterX(),before.exactCenterY())
        },{ building(index) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("20 h") } })
        evidence.still("contribution-building")
        sameDatabase("period-ownership")
        evidence.transition("contribution-building","contribution-return","system/back",::back,{
            val restored = test.find(row)
            restored != null && restored.refresh() && restored.isVisibleToUser &&
                Rect().also(restored::getBoundsInScreen) == before && selected == calendar()
        })
        evidence.observation("restored-row",JSONObject().put("before",before.flattenToString()).put("selection",calendar())
            .put("after",Rect().also(checkNotNull(test.find(row))::getBoundsInScreen).flattenToString()))
        evidence.still("contribution-return")
    }
    val all = Rect().also(test.waitFor("全部建筑","All buildings")::getBoundsInScreen)
    evidence.transition("statistics","gallery-first","gallery/open",
        { test.tap(all.exactCenterX(),all.exactCenterY()) },{ building(0) })
    proof(0,"gallery-first")
    evidence.transition("gallery-first","gallery-second","gallery/next",{ trackTap(true) },{ building(1) },"gallery/track")
    proof(1,"gallery-second")
    val counter = evidence.targets().single { it.id=="gallery/track" }
    evidence.transition("gallery-second","gallery-third","gallery/next",
        { swipe(PointF(counter.x,counter.y),true) },{ building(2) },"gallery/track")
    proof(2,"gallery-third")
    evidence.transition("gallery-third","gallery-details","gallery/details",{ evidence.tap("gallery/details") },{
        building(2) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("累计 20 h") && it.text.contains("20 轮") }
    },"gallery/subject")
    evidence.still("gallery-details")
    evidence.transition("gallery-details","gallery-third","gallery/details",::back,{
        building(2) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("59%") }
    })
    evidence.transition("gallery-third","gallery-second-return","gallery/previous",
        { trackTap(false) },{ building(1) },"gallery/track")
    proof(1,"gallery-second-return")
    val middle = body(1)
    evidence.transition("gallery-second-return","gallery-first-return","gesture/previous",
        { swipe(middle,false) },{ building(0) })
    proof(0,"gallery-first-return")
    val church = body(0)
    evidence.transition("gallery-first-return","statistics-restored","building/tap/"+buildings[0].id,
        { test.tap(church.x,church.y) },{
            val restored = test.find("全部建筑","All buildings")
            restored != null && selected == calendar() && Rect().also(restored::getBoundsInScreen)==all
        })
    evidence.still("statistics-restored")
    sameDatabase("statistics-restored")
}
