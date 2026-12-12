package com.blockcolc.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
        device.waitForIdle(600)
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
            compose.onNodeWithText("显示好友小屋").performScrollTo().assertIsOn()
            compose.onNodeWithText("专注状态").performScrollTo().assertIsOff()
            photo("settings")
            compose.onNodeWithText("关闭好友功能").performScrollTo().performClick()
            compose.onNodeWithText("确认关闭").assertIsDisplayed()
            compose.onAllNodesWithContentDescription("返回").onLast().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("确认关闭").fetchSemanticsNodes().isEmpty() }
            assertTrue(view.account!!.getBoolean("friendsEnabled"))
            compose.runOnIdle { view=CloudView(ready=true) }
            compose.onNodeWithText("请先在设置中登录。").assertIsDisplayed()
            compose.onNodeWithText("显示好友小屋").assertDoesNotExist()
        } finally {
            controller.testClose()
            if(directory.exists()) { check(directory.parentFile==context.noBackupFilesDir);directory.deleteRecursively() }
        }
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
        val snapshot=CommunityWire.snapshot(JSONObject().put("environment","ocean-island").put("plots",plots),library,"自添加建筑")
        val now=Instant.now()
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
        val grants=AtomicInteger()
        val gate=CompletableDeferred<Unit>()
        var awaiting by mutableStateOf(false)
        var language by mutableStateOf("zh-CN")
        var target by mutableStateOf<String?>(null)
        val history=JSONObject().put("today","2026-12-12").put("complete",true)
            .put("days",JSONArray().put(JSONObject().put("date","2026-12-12").put("actualFocusMs",4_920_000L)))
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,if(language=="en")2f else 1f)) {
                NativeTheme(ClientPreferences(language=language,themeMode=if(language=="en")"dark" else "light",
                    fontStyle="pixel"),resources,reduceMotion=true) {
                    Box(Modifier.fillMaxSize())
                    CompositionLocalProvider(LocalVisitLibrary provides library,LocalFriendTarget provides target) {
                        NativeSheet(Unit,{if(language=="en") "Friends" else "好友"},{},initiallyExpanded=true,contentSpacing=androidx.compose.ui.unit.Dp(0f)){
                            key(view.account!!.getString("id")) {
                                NativeFriendDirectory(view=view,now=now.toEpochMilli(),
                                    loadThumbnail={id ->
                                        check(id=="ink" || id=="paper")
                                        loads.incrementAndGet()
                                        if(awaiting) gate.await()
                                        if(id=="ink") snapshot else snapshot.copy(environment="classic-island",plots=snapshot.plots.take(1))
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
        compose.onNodeWithText("显示好友小屋").assertIsOn().performClick().assertIsOff()
        assertEquals(1,grants.get())
        compose.runOnIdle { target="ink" }
        compose.waitUntil(15000){thumbs()==1}
        compose.onNodeWithText("全部好友").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("林间风").assertDoesNotExist()
        assertEquals(2,loads.get())
        photo("target")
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
        compose.onNodeWithText("Show friend houses").performScrollTo().assertIsOn()
        photo("english-large")
    }
}
