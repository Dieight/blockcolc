package com.blockcolc.preview

import android.view.KeyEvent
import com.blockcolc.cloud.CloudTransport
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit.SECONDS

/** Both accounts and the peer's focus history reside in the disposable HTTPS service. */
internal fun checkImmersiveFriends(test:ImmersivePageInstrumentation){
    val args=test.arguments
    val context=test.targetContext
    val runtime=PreviewRuntime.get(context)
    val port=checkNotNull(args.getString("cloudPort")).toInt()
    val certificate=Base64.getDecoder().decode(checkNotNull(args.getString("cloudCertificate")))
    val transport=CloudTransport.isolatedPageTest(context,port,certificate)
    val controller=NativeCloudController.isolated(context,runtime,transport,File(context.noBackupFilesDir,"cloud-test-"+UUID.randomUUID()))
    fun press(vararg label:String)=pressWorkspaceLabel(test,*label)
    fun back()=test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    fun visible(label:String)=test.find(label)?.isVisibleToUser==true
    fun glass()=readWorldFrame(test)?.optJSONObject("colorPipeline")?.optBoolean("glassFullscreen")==true
    fun friendStatus(expected:String)=controller.snapshot().friends.any{it.optString("name")=="青山"&&it.optString("status")==expected}
    fun editor(label:String,value:String){
        press(label)
        test.setText(label,value)
        press("保存")
        waitForFact("returned from $label editor"){visible("返回驿站") && visible("密码") && !visible("保存")}
    }
    fun WorldVisualEvidence.waitForAction(action:String){
        waitForFact("settled world action $action",45_000){
            worldInputReady()&&readWorldFrame(test)?.let(::worldTravelSettled)==true&&targetFor(action)!=null
        }
    }
    runtime.testCloud(true).get(15,SECONDS)
    NativeCloudController.installPageTestController(context,controller)
    var original: Throwable? = null
    try {
        test.launch()
        val evidence=WorldVisualEvidence(test,"flow-friends")
        evidence.waitForAction("overview/open")
        evidence.tap("overview/open")
        evidence.waitForAction("overview/directory")
        evidence.tap("overview/directory")
        for(destination in listOf("nav/statistics","nav/study","nav/friends")){
            evidence.waitForAction("directory/next")
            evidence.tap("directory/next")
            evidence.waitForAction(destination)
        }
        evidence.tap("nav/friends")
        waitForFact("signed-out station"){visible("登录账户")&&glass()}
        evidence.still("friends-signed-out")
        press("登录账户")
        editor("用户名","reader")
        editor("密码","isolated-reader-password")
        press("登录")
        waitForFact("signed in to the local HTTPS service",60_000){
            controller.snapshot().let{it.account?.optString("username")=="reader"&&!it.busy&&it.error==null}
        }
        back()
        waitForFact("accepted friend and pending invitation"){visible("小河")&&visible("青山")&&glass()}
        evidence.still("friends-signed-in")

        evidence.transition("friends","friend-detail","friend/river",{press("小河")},{
            visible("今日专注")&&visible("7 分钟")&&visible("专注热力图")&&glass()
        })
        press("总计")
        waitForFact("shared history total"){visible("累计专注")&&visible("32 分钟")}
        evidence.still("accepted-friend")
        press("对该好友可见")
        waitForFact("existing personal sharing policy"){visible("使用默认设置")}
        back()

        press("青山")
        waitForFact("pending invitation opened"){visible("接受邀请")&&glass()}
        check(!visible("专注热力图")&&!visible("对该好友可见"))
        evidence.still("pending-friend")
        press("接受邀请")
        waitForFact("local server accepted the invitation"){friendStatus("accepted")&&visible("青山")}
        press("青山")
        waitForFact("unshared history omitted"){visible("对该好友可见")&&glass()}
        check(!visible("专注热力图")&&!visible("暂时无法读取专注统计"))
        evidence.still("unshared-friend")

        val riverLogin=transport.request("/v1/login","POST",body=JSONObject()
            .put("username","river").put("password","isolated-river-password")
            .put("deviceId",UUID.randomUUID().toString()).put("deviceName","Policy check").toString())
        val riverToken=riverLogin.getString("token")
        back()
        press("小河")
        waitForFact("previously shared calendar"){visible("专注热力图")}
        transport.request("/v1/account","PATCH",riverToken,JSONObject()
            .put("sharing",JSONObject().put("status",true).put("name",true).put("time",true).put("daily",false)).toString())
        controller.refreshFriends()
        waitForFact("withdrawn visibility removes the mounted history"){
            controller.snapshot().friends.firstOrNull{it.optString("name")=="小河"}?.has("historyRevision")==false&&
                !visible("专注热力图")&&!visible("7 分钟")
        }
        evidence.still("history-withdrawn")
        evidence.finish()
    } catch (failure: Throwable) {
        original = failure
        throw failure
    } finally {
        val cleanup = listOf<() -> Unit>(
            { test.stopActivity() },
            { NativeCloudController.installPageTestController(context,null) },
            { controller.testClose() },
            { runtime.testCloud(false).get(15,SECONDS) }
        )
        var first = original
        for (close in cleanup) try {
            close()
        } catch (failure: Throwable) {
            first?.addSuppressed(failure) ?: run { first = failure }
        }
        if (original == null) first?.let { throw it }
    }
}
