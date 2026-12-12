package com.blockcolc.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.DomainEngine
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.ui.*
import com.blockcolc.storage.CloudWorkspace
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** No request to the live service. The host fixture must positively identify
 * itself through the test-only endpoint before any synthetic accounts exist. */
@OptIn(ExperimentalTestApi::class)
class CommunityRoundTripTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val transport by lazy {
        CloudTransport(context,proxy=Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1",18888)))
    }
    private fun api(session:CloudSession, path:String, body:JSONObject?=null) =
        transport.request("/v1/$path", if(body==null)"GET" else "POST", session.token, body?.toString())

    private fun register():CloudSession {
        val name="trip_"+UUID.randomUUID().toString().take(8)
        val device="device_"+UUID.randomUUID()
        val input=JSONObject().put("name",name).put("username",name).put("password",UUID.randomUUID().toString())
            .put("timeZone","UTC").put("deviceName","Emulator").put("deviceId",device)
        val response=transport.request("/v1/register","POST",body=input.toString())
        val account=response.getJSONObject("account")
        val session=CloudSession(response.getString("token"),account.getString("id"),name,device)
        transport.request("/v1/account","PATCH",session.token,JSONObject().put("friendsEnabled",true).toString())
        return session
    }
    private fun client(session:CloudSession):CloudSocialClient {
        val account=api(session,"account")
        return CloudSocialClient(transport,{context.getSharedPreferences("round-trip",0)},
            {session},{CloudView(account=account)},{true},{"test"},{})
    }

    private fun photo(label:String) {
        compose.waitForIdle()
        val device=UiDevice.getInstance(instrumentation)
        device.waitForIdle(800)
        check(device.takeScreenshot(File(context.filesDir,"community-$label.png")))
    }

    @Test fun isolatedUsersVisitRevokeAndSendOneOriginalDesign() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("p3CloudTunnel")=="true")
        check(transport.request("/v1/test/presence").getBoolean("localOnly"))
        val owner=register()
        val viewer=register()
        val first=client(owner)
        val second=client(viewer)
        try {
            val code=api(viewer,"account").getString("friendCode")
            api(owner,"friends/invite",JSONObject().put("code",code))
            api(viewer,"friends/respond",JSONObject().put("id",owner.account).put("action","accept"))
            val project=DomainEngine.command("CreateProject","title" to "not for guests","projectId" to "home",
                "blueprintId" to "builtin-small-workshop",
                "subtasks" to JSONArray().put(JSONObject().put("id","desk").put("title","not for guests")))
            val created=DomainEngine.execute(DomainEngine.initial("UTC"),project,System.currentTimeMillis())
            check(created.ok)
            val head=api(owner,"workspace")
            val gen=api(owner,"execution/claim",JSONObject().put("generation",head.getJSONObject("execution").getLong("generation")))
            val changes=CloudWorkspace.changes(CloudWorkspace.split(created.state).entries,emptyMap())
            api(owner,"sync/commit",JSONObject().put("changes",JSONArray(changes)).put("requestId",UUID.randomUUID().toString())
                .put("epoch",head.getString("epoch")).put("execution",gen.getLong("generation")))
            val catalog=BuiltinBlueprintCatalog.load()
            val source=NativeBlueprintLibrary.from(created.state,catalog)
            val parsed=NativeBlueprintLibrary.importedSnapshot(catalog.content("builtin-small-workshop").json())
                .put("id","private-file").put("title","林间小屋")
            val imported=source.items.single { it.id=="builtin-small-workshop" }.copy(
                id="private-file",displayName="林间小屋",localized=false,category="user",
                canonical=parsed.toString(),voxelCount=parsed.getJSONArray("voxels").length())
            val privateData=JSONObject(parsed.toString())
            privateData.getJSONArray("voxels").getJSONObject(0).put("sign","private-note")
            val upload=CommunityWire.submission(imported.copy(canonical=privateData.toString()),"")
            assertFalse(upload.contains("private-note"))
            assertFalse(upload.contains("private-file"))
            val library=source.copy(items=source.items+imported)
            val grants=runBlocking {
                first.configureVillage(owner.account,viewer.account,true,true)
                val result=second.configureVillage(viewer.account,owner.account,false,true)
                assertEquals(0,result.progress)
                assertTrue(result.canVisit)
                val copy=second.visit(viewer.account,owner.account,library,"?")
                assertEquals(1,copy.plots.size)
                assertEquals("builtin-small-workshop",copy.plots.single().blueprintId)
                assertFalse(copy.toString().contains("not for guests"))
                result
            }
            val sharing=mutableStateOf(grants)
            val resources=UiResources.load()
            val screen=mutableStateOf("visit")
            compose.setContent {
                NativeTheme(ClientPreferences(themeMode="light"),resources) {
                    CompositionLocalProvider(
                        LocalVisitLibrary provides library,
                        LocalDesignAccount provides DesignAccount(second,viewer.account){}
                    ) {
                        Column {
                            if(screen.value=="visit") NativeVillageActions(second,viewer.account,owner.account,
                                "小岛邻居",sharing.value,true)
                            else NativeDesignDesk(library,true)
                        }
                    }
                }
            }
            compose.onNodeWithText("拜访聚落").performClick()
            compose.waitUntilAtLeastOneExists(hasTestTag("village-album"),15000)
            compose.onNodeWithText("导出短片").assertDoesNotExist()
            compose.onNodeWithText("保存明信片").assertExists()
            photo("visit")
            runBlocking {
                first.configureVillage(owner.account,viewer.account,false,false)
                val denied=runCatching { second.visit(viewer.account,owner.account,library,"?") }.exceptionOrNull()
                assertEquals("VILLAGE_PRIVATE",(denied as CloudFailure).code)
                val data=api(viewer,"friends/summary").getJSONArray("friends").getJSONObject(0)
                sharing.value=VillagePermit.read(data.getJSONObject("village"))
            }
            compose.waitUntilDoesNotExist(hasTestTag("village-album"),10000)
            screen.value="upload"
            compose.onNodeWithTag("blueprint-submissions").performClick()
            compose.waitUntilAtLeastOneExists(hasText("还没有投稿"),15000)
            compose.onNodeWithText("选择自添加图纸").performScrollTo().performClick()
            compose.onNodeWithText("林间小屋").performScrollTo().performClick()
            compose.onNodeWithText("提交审核").assertIsNotEnabled()
            compose.onNodeWithText("我有权以 Apache-2.0 授权此作品").performScrollTo().performClick()
            compose.onNodeWithText("提交审核").performScrollTo().assertIsEnabled()
            compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"),30000)
            compose.onNodeWithText("蓝图预览暂不可用").assertDoesNotExist()
            photo("submit")
            compose.onNodeWithText("提交审核").performClick()
            compose.waitUntilAtLeastOneExists(hasText("等待审核",substring=true),15000)
            compose.onNodeWithText("撤回").performScrollTo().performClick()
            compose.onNodeWithText("确认撤回").performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText("已撤回",substring=true),15000)
            runBlocking {
                assertEquals("withdrawn",second.receipts(viewer.account).single().state)
                assertTrue(first.receipts(owner.account).isEmpty())
            }
        } finally {
            first.shutdownNow()
            second.shutdownNow()
        }
    }
}
