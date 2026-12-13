package com.blockcolc.preview

import android.accessibilityservice.AccessibilityService
import android.graphics.PointF
import android.graphics.Rect
import com.blockcolc.presentation.WorkspaceProjection
import org.json.JSONObject
import java.time.LocalDate

/** The heatmap and the contribution list can occupy distinct viewports. Scroll only
 * on entry. On return, read the original rectangle before visiting the calendar. */
internal fun stableStatisticsBounds(test: ImmersivePageInstrumentation, vararg labels: String): Rect {
    var bounds = Rect().also(test.waitFor(*labels)::getBoundsInScreen)
    var since = android.os.SystemClock.uptimeMillis()
    waitForVisual("settled statistics row: "+labels.first(), 5_000) {
        val now = android.os.SystemClock.uptimeMillis()
        val node = test.find(*labels)
        val current = Rect()
        if (node != null && node.refresh() && node.isVisibleToUser) node.getBoundsInScreen(current)
        if (bounds != current) {
            bounds = current
            since = now
        }
        !bounds.isEmpty && now-since >= 300
    }
    return bounds
}

internal fun statisticsSelection(test: ImmersivePageInstrumentation): String =
    checkNotNull(test.waitFor("专注日历","Focus calendar").stateDescription).toString()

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
    // Only copy the displayed frame and view bounds on the main thread. A diagnostic
    // grid is many independent rays, not a 255-touch Android gesture.
    data class Probe(val width: Int, val height: Int, val x: Int, val y: Int,
                     val pick: (Float, Float) -> String?)
    fun probe(): Probe {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
        return test.worldUi {
            val world = checkNotNull(nativeWorld(test.activity.window.decorView))
            val origin = IntArray(2).also(world::getLocationOnScreen)
            Probe(world.width,world.height,origin[0],origin[1],checkNotNull(world.visibleBuildingProbe()))
        }
    }
    fun proof(index: Int, scene: String) {
        val goal = buildings[index]
        val text = evidence.targets().single { it.id == "gallery/subject" }.text
        check(text.contains(goal.title))
        check(if (goal.progress == 10000) text.contains("已落成") else text.contains("${goal.progress/100}%"))
        sameDatabase(scene)
        // Residency in the GPU owner table alone does not make a building visible.
        // Count rays whose first *touchable mesh* under the live view is the named building.
        // This is a sparse visibility check, not a claim about pixel coverage.
        val frame = probe()
        val started = android.os.SystemClock.elapsedRealtimeNanos()
        var targetHits = 0
        var otherHits = 0
        for (row in 1..17) for (column in 1..15) {
            val id = frame.pick(frame.width * column / 16f, frame.height * row / 18f)
            if (id == goal.id) targetHits++ else if (id != null) otherHits++
        }
        val mesh = JSONObject().put("sampleCount", 17 * 15).put("targetHits", targetHits)
            .put("otherHits", otherHits).put("probeNs", android.os.SystemClock.elapsedRealtimeNanos() - started)
        check(building(index)) { "The displayed building changed while sampling $scene" }
        evidence.observation(scene,JSONObject().put("buildingId",goal.id).put("progress",goal.progress)
            .put("durationMs",goal.durationMs).put("index",index+1).put("title",goal.title).put("visibleMesh",mesh))
        check(mesh.getInt("targetHits") > 0) { "The selected building has no reachable visible mesh: " + goal.id }
        evidence.still(scene)
    }
    fun statistics() = test.find("专注热力图","Focus heatmap") != null &&
        evidence.targets().none { it.id.startsWith("day/") }
    fun overview() = aligned("OVERVIEW") && evidence.targets().any { it.id == "overview/summary" }
    fun body(index: Int): PointF {
        val id = buildings[index].id
        val frame = probe()
        // Locate a visible triangle; Android must still deliver the real pointer events.
        val points = (0..16).flatMap { row -> (0..16).map { col ->
            PointF(frame.width*(.10f+.05f*col),frame.height*(.22f+.041f*row))
        } }.sortedBy { (it.x/frame.width-.5f)*(it.x/frame.width-.5f) + (it.y/frame.height-.52f)*(it.y/frame.height-.52f) }
        val pick = checkNotNull(points.firstOrNull { frame.pick(it.x,it.y) == id }) { "No visible building $id" }
        val point = PointF(frame.x+pick.x,frame.y+pick.y)
        evidence.observation("visible-mesh",JSONObject().put("id",id).put("x",point.x.toDouble()).put("y",point.y.toDouble()))
        return point
    }
    fun swipe(point: PointF, forward: Boolean) {
        val delta = test.activity.resources.displayMetrics.widthPixels * (if (forward) -.16f else .16f)
        dragWorld(test,listOf(point),listOf(PointF(point.x+delta,point.y)))
    }
    fun seek(index: Int, drag: Boolean = false) {
        val mark = evidence.targets().single { it.id == "gallery/track" }
        val x = mark.left + (.06f + .88f * index / buildings.lastIndex) * (mark.right-mark.left)
        evidence.observation("absolute-seek",JSONObject().put("x",x.toDouble()).put("y",mark.y.toDouble())
            .put("index",index).put("drag",drag))
        if (drag) dragWorld(test, listOf(PointF(mark.x, mark.y)), listOf(PointF(x, mark.y)))
        else test.tap(x, mark.y)
    }
    fun pinch() {
        val view = probe()
        fun point(f: Float) = PointF(view.x + view.width * f,view.y + view.height * .52f)
        dragWorld(test,listOf(point(.27f),point(.73f)),listOf(point(.42f),point(.58f)))
    }

    evidence.transition("quick","overview","overview/open",{ evidence.tap("overview/open") },::overview)
    evidence.still("overview")
    if (!selectedRange) {
        val roof = body(0)
        evidence.transition("overview","direct-monument","building/tap/"+buildings[0].id,
            { test.tap(roof.x,roof.y) },{ building(0) })
        proof(0,"direct-monument")
        val facade = body(0)
        evidence.transition("direct-monument","direct-details","building/tap/"+buildings[0].id,
            { test.tap(facade.x,facade.y) },{
                building(0) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("累计") }
            })
        evidence.still("direct-details")
        val view = probe()
        val visibleNeighbor = (2..24).asSequence().flatMap { row -> (1..24).asSequence().map { col ->
            PointF(view.width * col / 25f, view.height * row / 27f)
        } }.mapNotNull { p ->
            val id = view.pick(p.x,p.y)
            val index = buildings.indexOfFirst { it.id == id }
            if (index <= 0 || evidence.targets().any { item ->
                    view.x + p.x in item.left..item.right && view.y + p.y in item.top..item.bottom
                }) null else index to p
        }.firstOrNull()
        if (visibleNeighbor != null) {
            val (index, p) = visibleNeighbor
            evidence.transition("direct-details","neighbor","building/tap/"+buildings[index].id,
                { test.tap(view.x+p.x,view.y+p.y) },{ building(index) })
            proof(index,"neighbor")
        } else evidence.observation("neighbor",JSONObject().put("visibleInSample",false))
        evidence.transition(if (visibleNeighbor == null) "direct-details" else "neighbor","overview-return",
            "gesture/overview",::pinch,::overview)
        evidence.still("overview-return")
        sameDatabase("overview-return")
    }
    evidence.transition("overview","statistics","nav/statistics",{ evidence.tap("nav/statistics") },{
        statistics()
    })
    val selected = statisticsSelection(test)
    check(selected.contains(start) && selected.contains(workspace.today))
    evidence.observation("seven-days",JSONObject().put("selection",selected).put("durationMs",week.durationMs))
    evidence.still("seven-days")
    stableStatisticsBounds(test,"本段建筑","Selected dates")
    if (selectedRange) {
        val id = week.targets.filter { !it.unknown }.groupBy { it.buildingId }.maxBy { (_, entries) -> entries.sumOf { it.durationMs } }.key
        val index = buildings.indexOfFirst { it.id == id }
        check(index == 2 && week.targets.filter { it.buildingId == id }.sumOf { it.durationMs } == 20*3_600_000L)
        val row = buildings[index].title + "  ›"
        val visibleOnEntry = test.find(row)?.isVisibleToUser == true
        val before = stableStatisticsBounds(test,row)
        evidence.still("contribution-before")
        evidence.transition("contribution","contribution-building","gallery/period/$id",{
            test.tap(before.exactCenterX(),before.exactCenterY())
        },{ building(index) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("20 h") } })
        evidence.still("contribution-building")
        sameDatabase("period-ownership")
        evidence.transition("contribution-building","contribution-return","system/back",::back,{
            val restored = test.find(row)
            restored != null && restored.refresh() && restored.isVisibleToUser &&
                Rect().also(restored::getBoundsInScreen) == before
        })
        evidence.observation("restored-row",JSONObject().put("before",before.flattenToString())
            .put("selection",selected).put("visibleBeforeSeek",visibleOnEntry)
            .put("after",Rect().also(checkNotNull(test.find(row))::getBoundsInScreen).flattenToString()))
        evidence.still("contribution-return")
        check(statisticsSelection(test)==selected) { "Selected dates changed during the exhibit" }
    }
    val all = stableStatisticsBounds(test,"全部建筑","All buildings")
    evidence.still("all-before")
    evidence.transition("statistics","gallery-first","gallery/open",
        { test.tap(all.exactCenterX(),all.exactCenterY()) },{ building(0) })
    proof(0,"gallery-first")
    evidence.transition("gallery-first","gallery-second","gallery/seek/1",{ seek(1) },{ building(1) },"gallery/track")
    proof(1,"gallery-second")
    evidence.transition("gallery-second","gallery-third","gallery/seek/2",
        { seek(2,drag=true) },{ building(2) },"gallery/track")
    proof(2,"gallery-third")
    evidence.transition("gallery-third","gallery-details","gallery/details",{ evidence.tap("gallery/details") },{
        building(2) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("累计 20 h") && it.text.contains("20 轮") }
    },"gallery/subject")
    evidence.still("gallery-details")
    evidence.transition("gallery-details","gallery-third","gallery/details",::back,{
        building(2) && evidence.targets().any { it.id=="gallery/subject" && it.text.contains("59%") }
    })
    evidence.transition("gallery-third","gallery-second-return","gallery/seek/1",
        { seek(1) },{ building(1) },"gallery/track")
    proof(1,"gallery-second-return")
    val middle = body(1)
    evidence.transition("gallery-second-return","gallery-first-return","gesture/previous",
        { swipe(middle,false) },{ building(0) })
    proof(0,"gallery-first-return")
    evidence.transition("gallery-first-return","statistics-restored","gallery/exit",
        { evidence.tap("gallery/exit") },{
            val restored = test.find("全部建筑","All buildings")
            restored != null && restored.refresh() && restored.isVisibleToUser &&
                Rect().also(restored::getBoundsInScreen)==all
        })
    evidence.still("statistics-restored")
    check(statisticsSelection(test)==selected) { "Selected dates changed in the tour" }
    sameDatabase("statistics-restored")
}
