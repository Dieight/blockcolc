package com.blockcolc.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** tools/start-mock-community.mjs supplies a temporary public test certificate
 * to androidTest only. Never use the application CA or an external account. */
@OptIn(ExperimentalTestApi::class)
class CommunityRoundTripTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val transport by lazy {
        CloudTransport(instrumentation.context, "https://127.0.0.1:17823", Proxy.NO_PROXY)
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
    private fun client(session:CloudSession, current:AtomicReference<CloudView>):CloudSocialClient {
        val account=api(session,"account")
        current.set(CloudView(account=account))
        return CloudSocialClient(transport,{context.getSharedPreferences("round-trip",0)},
            {session},current::get,{true},{"test"},{update -> current.updateAndGet { update(it) }})
    }

    private fun photo(label:String) {
        compose.waitForIdle()
        val device=UiDevice.getInstance(instrumentation)
        device.waitForIdle(800)
        check(device.takeScreenshot(File(context.filesDir,"community-$label.png")))
    }

    @Test fun isolatedUsersVisitRevokeAndSendOneOriginalDesign() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mockCommunity")=="true")
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        val fixture = transport.request("/v1/test/presence")
        check(fixture.getBoolean("localOnly") && fixture.getString("fixture") == "community-v1")
        val owner=register()
        val viewer=register()
        val frame=AtomicReference(CloudView())
        val first=client(owner,AtomicReference(CloudView()))
        val second=client(viewer,frame)
        try {
            val code=api(viewer,"account").getString("friendCode")
            api(owner,"friends/invite",JSONObject().put("code",code))
            api(viewer,"friends/respond",JSONObject().put("id",owner.account).put("action","accept"))
            // Exercise real focus and report commands. A 0% foundation alone
            // cannot distinguish a bundled bottle from the unknown placeholder.
            val catalog=BuiltinBlueprintCatalog.load()
            val defaultId=NativeBlueprintLibrary.DEFAULT_PROJECT_BLUEPRINT_ID
            var document=DomainEngine.initial("UTC")
            var now=System.currentTimeMillis()-120_000L
            fun step(type:String,vararg fields:Pair<String,Any?>) {
                val result=DomainEngine.execute(document,DomainEngine.command(type,*fields),now)
                check(result.ok) { "$type: ${result.error}" }
                document=result.state
            }
            fun build(project:String,blueprint:String,progress:Int,asset:JSONObject?=null) {
                val task="task-$project"
                val session="focus-$project"
                step("CreateProject","title" to "not for guests","projectId" to project,
                    "blueprintId" to blueprint,"importedBlueprint" to asset,
                    "subtasks" to JSONArray().put(JSONObject().put("id",task).put("title","not for guests")))
                step("StartFocus","sessionId" to session,"subtaskId" to task,"plannedDurationMs" to 60_000)
                now+=60_000L
                step("CompleteFocus")
                step("ReportSubtaskProgress","reportId" to "report-$project","subtaskId" to task,
                    "focusSessionIds" to JSONArray(listOf(session)),"progressBasisPoints" to progress)
            }
            build("home","builtin-small-workshop",8500)
            build("bottle",defaultId,10000,NativeBlueprintLibrary.importedSnapshot(catalog.content(defaultId).json()))
            val head=api(owner,"workspace")
            val gen=api(owner,"execution/claim",JSONObject().put("generation",head.getJSONObject("execution").getLong("generation")))
            val workspace=CloudWorkspace.split(document)
            assertEquals(1,workspace.assets.size)
            workspace.assets.forEach { (sha,bytes) -> transport.request("/v1/assets/$sha","PUT",owner.token,bytes) }
            val changes=CloudWorkspace.changes(workspace.entries,emptyMap())
            api(owner,"sync/commit",JSONObject().put("changes",JSONArray(changes)).put("requestId",UUID.randomUUID().toString())
                .put("epoch",head.getString("epoch")).put("execution",gen.getLong("generation")))
            val source=NativeBlueprintLibrary.from(document,catalog)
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
            runBlocking { first.configureVillage(owner.account,viewer.account,true) }
            second.refreshChangedFriends()
            compose.waitUntil(15000){ frame.get().friends.singleOrNull()?.optJSONObject("village")?.optBoolean("canVisit")==true }
            runBlocking {
                val copy=second.visit(viewer.account,owner.account,library)
                assertEquals(listOf("builtin-small-workshop",defaultId),copy.plots.map { it.blueprintId })
                assertEquals(listOf(8500,10000),copy.plots.map { it.progress(copy.today) })
                assertFalse(copy.toString().contains("not for guests"))
            }
            val sharing=mutableStateOf(frame.get())
            val resources=UiResources.load()
            val screen=mutableStateOf("visit")
            compose.setContent {
                NativeTheme(ClientPreferences(themeMode="light"),resources) {
                    CompositionLocalProvider(
                        LocalVisitLibrary provides library,
                        LocalDesignAccount provides DesignAccount(second,viewer.account){}
                    ) {
                        Column {
                            if(screen.value=="visit") NativeSheet(Unit,{"好友"},{},initiallyExpanded=true,contentSpacing=0.dp) {
                                NativeFriendDirectory(
                                    view=sharing.value,now=System.currentTimeMillis(),
                                    loadThumbnail={ second.visit(viewer.account,it,library) },
                                    loadHistory={ second.friendHistory(viewer.account,it) },
                                    grantThumbnail={ peer, grant -> second.configureVillage(viewer.account,peer,grant).visit },
                                    onOrder={},onHouses={},onSharing={_,_->},onRemove={},refresh={},
                                    invitations={},privacy={},
                                )
                            }
                            else NativeDesignDesk(library,true)
                        }
                    }
                }
            }
            compose.waitUntil(15000){ compose.onAllNodesWithTag("friend-thumbnail",useUnmergedTree=true).fetchSemanticsNodes().size==1 }
            compose.onNodeWithTag("village-album").assertDoesNotExist()
            compose.onNodeWithText("拜访聚落").assertDoesNotExist()
            compose.onNodeWithText("保存明信片").assertDoesNotExist()
            photo("visit")
            runBlocking {
                first.configureVillage(owner.account,viewer.account,false)
                val denied=runCatching { api(viewer,"friends/village/"+owner.account) }.exceptionOrNull()
                assertEquals("VILLAGE_PRIVATE",(denied as CloudFailure).code)
            }
            second.refreshChangedFriends()
            compose.waitUntil(15000){ frame.get().friends.singleOrNull()?.optJSONObject("village")?.optBoolean("canVisit")==false }
            sharing.value=frame.get()
            compose.waitUntil(10000){ compose.onAllNodesWithTag("friend-thumbnail",useUnmergedTree=true).fetchSemanticsNodes().isEmpty() }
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
