package com.blockcolc.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.DomainEngine
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.ui.*
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** No account or network. Synthetic API projections go through the real
 * Compose sheet, native catalog, settlement layout, and image painter. */
class FriendCenterTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val policy get() = JSONObject().put("status", false).put("name",false)
        .put("time",false).put("daily",false)
    private fun account(id:String="owner") = JSONObject().put("id",id).put("username","local_fixture")
        .put("friendsEnabled",true).put("sharing",policy)
    private fun row(id:String, name:String, active:Boolean, grant:Boolean=false) = JSONObject()
        .put("id",id).put("name",name).put("status","accepted").put("focusing",active)
        .put("village",JSONObject().put("canVisit",grant).put("visit",false))
    private fun photo(label:String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(instrumentation)
        device.waitForIdle(1000)
        // As in P3NativePagesTest, settle the display after the semantics have
        // changed; UiAutomation can otherwise return the preceding frame.
        android.os.SystemClock.sleep(120)
        check(device.takeScreenshot(File(context.filesDir,"friend-center-$label.png")))
    }

    @Test fun integratedAccountEntrySupportsSafeSettingsAndNoSession() {
        val directory = File(context.noBackupFilesDir, "cloud-test-friend-ui-" + UUID.randomUUID())
        val controller = NativeCloudController.isolated(context,PreviewRuntime.get(context),CloudTransport(context),directory)
        val resources = UiResources.load()
        var profile by mutableStateOf(true)
        var social by mutableStateOf(false)
        var view by mutableStateOf(CloudView(ready=true,account=account()))
        try {
            compose.setContent {
                NativeTheme(ClientPreferences(language="zh-CN",themeMode="light"),resources,reduceMotion=true){
                    CompositionLocalProvider(LocalOpenFriendCenter provides {profile=false;social=true}) {
                        NativeCloudPanels(controller,view,profile,social,{profile=false},{social=false})
                    }
                }
            }
            compose.onNodeWithText("好友功能").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("还没有好友").fetchSemanticsNodes().isNotEmpty() }
            photo("empty")
            compose.onNodeWithText("添加好友").performClick()
            compose.onNodeWithContentDescription("添加好友码").performScrollTo().assertIsDisplayed()
            photo("invite")
            compose.onNodeWithText("设置").performScrollTo().performClick()
            compose.onNodeWithText("显示世界内好友").performScrollTo().assertIsOn()
            compose.onNodeWithText("专注状态").performScrollTo().assertIsOff()
            photo("settings")
            compose.onNodeWithText("关闭好友功能").performScrollTo().performClick()
            compose.onNodeWithText("确认关闭").assertIsDisplayed()
            compose.onAllNodesWithContentDescription("返回").onLast().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("确认关闭").fetchSemanticsNodes().isEmpty() }
            assertTrue(view.account!!.getBoolean("friendsEnabled"))
            compose.runOnIdle { view=CloudView(ready=true) }
            compose.onNodeWithText("请先在设置中登录。").assertIsDisplayed()
            compose.onNodeWithText("显示世界内好友").assertDoesNotExist()
        } finally {
            controller.testClose()
            if(directory.exists()) { check(directory.parentFile==context.noBackupFilesDir);directory.deleteRecursively() }
        }
    }

    @Test fun minimalRefreshAndHouseDetailRetryRenderAndRecover() {
        val resources = UiResources.load()
        val peer = row("ink", "小满", true).put("historyRevision", "one")
        val ready = CloudView(account=account(), friends=listOf(peer))
        val houses = FriendHouses("owner", ready.friendWindows(System.currentTimeMillis()), false) {}
        val state = GlassFriendState().apply { showPeer("ink") }
        val requests = AtomicInteger()
        val detail = GlassFriends(state, ready) { _, _ ->
            if (requests.incrementAndGet()==1) error("temporary failure")
            JSONObject().put("today","2026-12-12").put("complete",true).put("days",JSONArray())
        }
        var offline by mutableStateOf(true)
        compose.setContent {
            NativeTheme(ClientPreferences(themeMode="dark"),resources,reduceMotion=true) {
                NativeGlass(100, Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=20.dp,vertical=16.dp)) {
                        if (offline) NativeMinimalFriends(ready.copy(friendsError="REQUEST_TIMEOUT"), false,
                            { _, _ -> error("unexpected history") }, { offline=false })
                        else CompositionLocalProvider(LocalFriendHouses provides houses) {
                            GlassFriendPage(detail, Modifier.fillMaxSize(), null)
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("刷新失败，重试").assertIsDisplayed()
        photo("minimal-retry")
        compose.onNodeWithText("刷新失败，重试").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("重试").assertIsDisplayed()
        photo("detail-retry")
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("今日专注",substring=true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, requests.get())
        photo("detail-recovered")
        compose.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test fun selectedFriendThumbnailFollowsTheDialogsSystemFont() {
        val resources=UiResources.load()
        val library=NativeBlueprintLibrary.from(DomainEngine.initial("UTC"),BuiltinBlueprintCatalog.load())
        val item=library.items.first { it.original && it.selectable && it.category=="native" }
        val plot=JSONObject().put("index",1).put("blueprint",item.id).put("progress",8500)
        val snapshot=CommunityWire.snapshot(JSONObject().put("environment","ocean-island")
            .put("plots",JSONArray().put(plot)),library)
        val now=Instant.now()
        val reading=row("ink","小满",true,true).put("currentName","半导体物理")
            .put("startedAt",now.minusSeconds(720).toString()).put("endsAt",now.plusSeconds(1080).toString())
            .put("historyRevision","today").put("todayActualFocusMs",4_920_000L)
        val day=java.time.LocalDate.now().toString()
        val history=JSONObject().put("today",day).put("complete",true)
            .put("days",JSONArray().put(JSONObject().put("date",day).put("actualFocusMs",4_920_000L)))
        val state=CloudView(ready=true,account=account(),friends=listOf(reading))
        val loads=AtomicInteger()
        compose.setContent {
            NativeTheme(ClientPreferences(language="zh-CN",themeMode="light",fontStyle="pixel"),resources,reduceMotion=true) {
                Box(Modifier.fillMaxSize())
                CompositionLocalProvider(LocalVisitLibrary provides library,LocalFriendTarget provides "ink") {
                    NativeSheet(Unit,{"好友"},{},initiallyExpanded=true,contentSpacing=androidx.compose.ui.unit.Dp(0f)){
                        NativeFriendDirectory(view=state,now=now.toEpochMilli(),
                            loadThumbnail={check(it=="ink"); loads.incrementAndGet(); snapshot},
                            loadHistory={check(it=="ink"); history},grantThumbnail={_,_->false},
                            onOrder={},onHouses={},onSharing={_,_->},onRemove={},refresh={},invitations={},privacy={})
                    }
                }
            }
        }
        val thumb=compose.onNodeWithTag("friend-thumbnail",useUnmergedTree=true)
        compose.waitUntil(20000) {
            compose.onAllNodesWithTag("friend-thumbnail",useUnmergedTree=true).fetchSemanticsNodes().size==1
        }
        val scale=context.resources.configuration.fontScale
        val expected=InstrumentationRegistry.getArguments().getString("requiredDialogFontScale")?.toFloat()?:scale
        val node=thumb.assertIsDisplayed().fetchSemanticsNode()
        val density=node.layoutInfo.density
        assertEquals(expected,scale,.01f)
        assertEquals(scale,density.fontScale,.01f)
        val width=if(scale>=1.5f)64f else 80f
        assertEquals(width*density.density,node.size.width.toFloat(),1f)
        assertEquals(node.size.width,node.size.height)
        compose.onNodeWithText("小满").assertIsDisplayed()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("今日专注").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("今日专注").assertIsDisplayed()
        photo("target-system")
        compose.onNodeWithText("全部好友").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("小满").performScrollTo().assertIsDisplayed()
        compose.waitUntil(10000) {
            compose.onAllNodesWithTag("friend-thumbnail",useUnmergedTree=true).fetchSemanticsNodes().size==1
        }
        thumb.assertIsDisplayed()
        assertEquals(1,loads.get())
        photo("list-system")
    }

    @Test fun galleryFiltersPermissionsAndPrivatePicturesFollowCurrentAccount() {
        val resources = UiResources.load()
        val library=NativeBlueprintLibrary.from(DomainEngine.initial("UTC"),BuiltinBlueprintCatalog.load())
        val sample=library.items.filter{it.original && it.selectable && it.category=="native"}.take(4)
        assertTrue(sample.isNotEmpty())
        val plots=JSONArray()
        sample.forEachIndexed { i, item ->
            plots.put(JSONObject().put("index",i+1).put("blueprint",item.id).put("progress",if(i==3)7000 else 10000))
        }
        val snapshot=CommunityWire.snapshot(JSONObject().put("environment","ocean-island").put("plots",plots),library)
        val now=Instant.now()
        var clock by mutableLongStateOf(now.toEpochMilli())
        var unbuilt = false
        var remount by mutableStateOf(false)
        val reading=row("ink","小满",true,true).put("currentName","半导体物理")
            .put("startedAt",now.minusSeconds(720).toString()).put("endsAt",now.plusSeconds(1080).toString())
            .put("historyRevision","today").put("todayActualFocusMs",4_920_000L)
        val second=row("paper","初七",false,true)
        val third=row("wind","林间风",true).put("currentName","翻译练习")
        val readOnly=row("other","Mutsumi Focus",false,true).put("readOnly",true)
        val waiting=JSONObject().put("status","pending").put("incoming",true).put("id","next")
        val rows=listOf(reading,second,third,readOnly,waiting)
        var view by mutableStateOf(CloudView(ready=true,account=account(),friends=rows,
            friendOrder=listOf("ink","paper","wind","other")))
        val loads=AtomicInteger()
        val mounts=AtomicInteger()
        val grants=AtomicInteger()
        val gate=CompletableDeferred<Unit>()
        var awaiting by mutableStateOf(false)
        var language by mutableStateOf("zh-CN")
        var target by mutableStateOf<String?>(null)
        val history=JSONObject().put("today","2026-12-12").put("complete",true)
            .put("days",JSONArray().put(JSONObject().put("date","2026-12-12").put("actualFocusMs",4_920_000L)))
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,if(remount)2f else 1f)) {
                NativeTheme(ClientPreferences(language=language,themeMode=if(language=="en")"dark" else "light",
                    fontStyle="pixel"),resources,reduceMotion=true) {
                    Box(Modifier.fillMaxSize())
                    CompositionLocalProvider(LocalVisitLibrary provides library,LocalFriendTarget provides target) {
                        NativeSheet(Unit,{if(language=="en") "Friends" else "好友"},{},initiallyExpanded=true,contentSpacing=androidx.compose.ui.unit.Dp(0f)){
                            key(view.account!!.getString("id")) {
                                DisposableEffect(Unit) {
                                    mounts.incrementAndGet()
                                    onDispose {}
                                }
                                NativeFriendDirectory(view=view,now=clock,
                                    loadThumbnail={id ->
                                        check(id=="ink" || id=="paper")
                                        loads.incrementAndGet()
                                        if(awaiting) gate.await()
                                        if(unbuilt) snapshot.copy(plots=emptyList()) else if(id=="ink") snapshot else snapshot.copy(environment="classic-island",plots=snapshot.plots.take(1))
                                    },
                                    loadHistory={check(it=="ink");history},
                                    grantThumbnail={ id,value -> check(id=="ink");grants.incrementAndGet();value },
                                    onOrder={},onHouses={ view=view.copy(showFriendHouses=it) },
                                    onSharing={_,_->error("unrelated sharing")},onRemove={},refresh={},
                                    invitations={NativeText("测试邀请")},privacy={},
                                )
                            }
                        }
                    }
                }
            }
        }
        fun thumbs()=compose.onAllNodesWithTag("friend-thumbnail",useUnmergedTree=true).fetchSemanticsNodes().size
        compose.waitUntil(25000) { thumbs()==2 }
        assertEquals(2,loads.get())
        compose.onNodeWithText("拜访聚落").assertDoesNotExist()
        compose.onNodeWithText("共同建设").assertDoesNotExist()
        compose.onNodeWithText("邀请 1").assertIsDisplayed()
        photo("directory")
        compose.runOnIdle { view=view.copy(friends=rows.map{JSONObject(it.toString())}) }
        compose.waitForIdle()
        assertEquals(2,loads.get())
        compose.onNodeWithText("专注中 2").performClick()
        compose.onNodeWithText("初七").assertDoesNotExist()
        compose.onNodeWithText("林间风").assertIsDisplayed()
        compose.onNodeWithText("小满").performClick()
        compose.onNodeWithText("对该好友可见").performScrollTo().performClick()
        compose.onNodeWithText("分享聚落缩略图").performScrollTo().assertIsOff().performClick()
        compose.waitUntil(5000){grants.get()==1}
        compose.onNodeWithText("分享聚落缩略图").assertIsOn()
        compose.onNodeWithText("设置").performScrollTo().performClick()
        compose.onNodeWithText("显示世界内好友").assertIsOn().performClick().assertIsOff()
        assertEquals(1,grants.get())
        compose.runOnIdle { target="ink" }
        compose.waitUntil(15000){thumbs()==1}
        compose.onNodeWithText("全部好友").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("林间风").assertDoesNotExist()
        assertEquals(2,loads.get())
        photo("target")
        compose.runOnIdle { clock+=10_000 }
        compose.waitForIdle()
        assertEquals(1,mounts.get())
        assertEquals(2,loads.get())
        // An authorized empty lot is not a permanent negative cache entry.
        compose.runOnIdle { unbuilt=true; clock+=50_000 }
        compose.waitUntil(6000) {
            compose.onAllNodes(hasText("暂无建筑") or hasContentDescription("暂无建筑"),useUnmergedTree=true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(3,loads.get())
        compose.runOnIdle { unbuilt=false; clock+=60_000 }
        compose.waitUntil(15000) { thumbs()==1 }
        assertEquals(4,loads.get())
        assertEquals(1,mounts.get())
        // Material's dialog is keyed by density. Recreating it drops the sheet's
        // in-memory cache; only the single visible grant can be requested again.
        compose.runOnIdle { remount=true }
        compose.waitUntil(15000){mounts.get()==2 && thumbs()==1}
        assertEquals(5,loads.get())
        compose.runOnIdle { clock+=10_000 }
        compose.waitForIdle()
        assertEquals(5,loads.get())
        photo("target-remounted")
        compose.runOnIdle { view=view.copy(friendsError="REQUEST_TIMEOUT") }
        compose.waitUntil(3000){thumbs()==0}
        compose.onNodeWithText("刷新失败，重试").assertExists()
        val prior=loads.get()
        compose.runOnIdle { awaiting=true;view=view.copy(friendsError=null) }
        compose.waitUntil(6000){loads.get()>prior}
        compose.runOnIdle {
            view=view.copy(friends=listOf(row("ink","小满",false)))
        }
        compose.waitForIdle()
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(0,thumbs())
        compose.onNodeWithText("小满").performScrollTo().assertIsDisplayed()
        photo("revoked")
        compose.runOnIdle {
            target=null
            language="en"
            view=CloudView(ready=true,account=account("reader-two"),friends=listOf(row("wind","Forest",true)))
        }
        compose.onNodeWithText("Forest").performScrollTo().assertIsDisplayed()
        photo("english-list")
        compose.onNodeWithText("小满").assertDoesNotExist()
        assertEquals(0,thumbs())
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        compose.onNodeWithText("Show friends in world").performScrollTo().assertIsOn()
        photo("english-settings")
    }

    @Test fun friendHistoryHeatmapSupportsDaySelectionAndInspection() {
        val resources = UiResources.load()
        val now = Instant.now()
        val reading = row("ink", "小满", true, false).put("currentName", "编译原理")
            .put("startedAt", now.minusSeconds(600).toString()).put("endsAt", now.plusSeconds(1200).toString())
            .put("historyRevision", "multi-day").put("todayActualFocusMs", 5_400_000L)
        val days = JSONArray()
        val end = java.time.LocalDate.of(2026, 12, 25)
        for (offset in 35 downTo 0) {
            val d = end.minusDays(offset.toLong())
            val ms = when (offset) {
                0 -> 5_400_000L // 1 小时 30 分钟
                1 -> 2_700_000L // 45 分钟
                2 -> 0L
                3 -> 7_200_000L // 2 小时
                else -> if (offset % 3 == 0) 0L else ((offset % 4) + 1) * 1_800_000L
            }
            days.put(JSONObject().put("date", d.toString()).put("actualFocusMs", ms))
        }
        val history = JSONObject().put("today", end.toString()).put("complete", true).put("days", days)
        val state = CloudView(ready = true, account = account(), friends = listOf(reading))
        compose.setContent {
            NativeTheme(ClientPreferences(language = "zh-CN", themeMode = "light", fontStyle = "pixel"), resources, reduceMotion = true) {
                Box(Modifier.fillMaxSize())
                CompositionLocalProvider(LocalFriendTarget provides "ink") {
                    NativeSheet(Unit, { "好友" }, {}, initiallyExpanded = true, contentSpacing = androidx.compose.ui.unit.Dp(0f)) {
                        NativeFriendDirectory(
                            view = state,
                            now = now.toEpochMilli(),
                            loadThumbnail = { error("no thumbnail grant") },
                            loadHistory = { check(it == "ink"); history },
                            grantThumbnail = { _, _ -> false },
                            onOrder = {},
                            onHouses = {},
                            onSharing = { _, _ -> },
                            onRemove = {},
                            refresh = {},
                            invitations = {},
                            privacy = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("专注热力图").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("专注热力图").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("12月25日", substring = true).assertIsDisplayed()
        photo("heatmap-today")
        compose.onNodeWithContentDescription("前一天").performScrollTo().performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("12月24日", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("45 分钟").assertIsDisplayed()
        compose.onNodeWithText("今天").assertIsDisplayed()
        photo("heatmap-prev-day")
        compose.onNodeWithText("今天").performClick()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("12月25日", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
