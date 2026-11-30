package com.blockcolc.preview.world

import androidx.compose.runtime.*
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.NativeCloudController
import com.blockcolc.preview.ui.isFriendCode
import com.blockcolc.preview.ui.normalizeFriendCode
import com.blockcolc.world.*
import org.json.JSONObject

/** Account and friend operations at the settlement's post office. Passwords never enter scene data. */
internal class WorldPostOffice {
    var route by mutableStateOf("")
        private set
    var friendId by mutableStateOf("")
        private set
    private var name by mutableStateOf("")
    private var password by mutableStateOf("")
    private var confirming by mutableStateOf("")
    var history by mutableStateOf<JSONObject?>(null)
    var historyError by mutableStateOf(false)

    fun enter(id: String? = null) {
        route = if (id == null) "account" else "visit"
        friendId = id.orEmpty()
        confirming = ""
        history = null
        historyError = false
    }
    fun close() {
        route = ""
        friendId = ""
        password = ""
        confirming = ""
        history = null
    }
    fun scene(base: WorldInterfaceScene, v: CloudView, en: Boolean): WorldInterfaceScene {
        fun t(zh: String, english: String) = if (en) english else zh
        val objects = mutableListOf<WorldInterfaceObject>()
        fun display(key: String, label: String, value: String) {
            objects += WorldInterfaceObject(key, WorldInterfaceRole.DISPLAY, label, value)
        }
        fun action(key: String, label: String, value: String = "", enabled: Boolean = true) {
            objects += WorldInterfaceObject(key, WorldInterfaceRole.ACTION, label, value, key.takeIf { enabled })
        }
        val friend = v.friends.find { it.optString("id") == friendId }
        when {
            confirming.isNotEmpty() -> {
                display("decision", t("确认操作", "Confirm action"), when (confirming) {
                    "cloud/remove" -> friend?.optString("name").orEmpty()
                    "cloud/logout" -> t("退出本机账户", "Sign out on this device")
                    "cloud/local" -> t("以本机记录替换云端", "Replace cloud records with local records")
                    else -> t("使用云端记录", "Use cloud records")
                })
                action("cloud/confirm", t("确认", "Confirm"), enabled=!v.busy)
            }
            route == "visit" && friend != null -> {
                display("friend-name", friend.optString("name"), friend.optString("taskTitle"))
                if (friend.optString("status") == "pending") {
                    if (friend.optBoolean("incoming")) action("cloud/accept", t("接受邀请", "Accept invite"), enabled=!v.busy)
                    action("cloud/remove", t("撤回或拒绝", "Withdraw or decline"), enabled=!v.busy)
                } else {
                    val days = history?.optJSONArray("days")
                    val total = days?.let { (0 until it.length()).sumOf { i -> it.optJSONObject(i)?.optLong("actualFocusMs",0L)?.coerceAtLeast(0) ?: 0L } }
                    val duration = total?.let { "${it/60000} min" } ?: if(historyError)t("暂不可用","Unavailable") else t("读取中","Loading")
                    display("friend-time", t("累计专注", "Total focus"), duration)
                    if(days != null) for(i in (days.length()-7).coerceAtLeast(0) until days.length()) {
                        val day = days.optJSONObject(i) ?: continue
                        val minutes = day.optLong("actualFocusMs", 0)/60000
                        objects += WorldInterfaceObject("friend-day-$i", WorldInterfaceRole.CELL,
                            day.optString("date"), "$minutes min", level = (minutes/25).toInt().coerceIn(0,4))
                    }
                    action("cloud/remove", t("移除好友", "Remove friend"), enabled=!v.busy)
                }
            }
            v.account == null -> {
                display("post-office", t("好友驿站", "Post office"), t("登录后与好友分享专注", "Sign in to share focus with friends"))
                action("cloud/name",t("用户名","Username"),name)
                action("cloud/password",t("密码","Password"),if(password.isEmpty()) "" else "•••")
                val ready = !v.busy && name.isNotBlank() && password.isNotBlank()
                action("cloud/login",t("登录","Sign in"),enabled=ready)
                action("cloud/register",t("创建账户","Create account"),enabled=ready)
            }
            v.choiceRequired -> {
                display("sync",t("选择同步方式","Choose sync strategy"),"")
                action("cloud/cloud",t("使用云端记录","Use cloud"),enabled=!v.busy)
                action("cloud/local",t("以本机替换云端","Replace cloud"),enabled=!v.busy)
            }
            else -> {
                display("account-name",v.account.optString("username"),v.account.optString("friendCode"))
                if(v.account.optBoolean("friendsEnabled")) action("cloud/invite",t("输入好友码","Enter a friend code"),enabled=!v.busy)
                else action("cloud/enable",t("开启好友功能","Enable friends"),enabled=!v.busy)
                action("cloud/refresh",t("同步","Sync"),enabled=!v.busy)
                action("cloud/logout",t("退出账户","Sign out"),enabled=!v.busy)
            }
        }
        (v.error ?: v.friendsError)?.let { display("cloud-error",t("服务提示","Service message"),it) }
        action("cloud/back",t("返回驿站","Back to the station"))
        return base.copy(site=WorldInterfaceSite.FRIENDS,title=objects.first().text,objects=objects)
    }

    fun activate(action:String, cloud:NativeCloudController, view:CloudView, en:Boolean):WorldHostAction? {
        when(action) {
            "cloud/back" -> if(confirming.isEmpty())close() else confirming=""
            "cloud/name" -> return WorldHostAction("text",action,if(en)"Username" else "用户名",name)
            "cloud/password" -> return WorldHostAction("text",action,if(en)"Password" else "密码")
            "cloud/invite" -> return WorldHostAction("text",action,if(en)"Friend code" else "好友码")
            "cloud/login","cloud/register" -> if(!view.busy && name.isNotBlank() && password.isNotEmpty()){
                cloud.login(name,password,action=="cloud/register"); password=""
            }
            "cloud/remove","cloud/logout","cloud/cloud","cloud/local" -> confirming=action
            "cloud/confirm" -> {
                if(view.busy)return null
                when(confirming) {
                    "cloud/remove" -> { cloud.respond(friendId,"remove");close() }
                    "cloud/logout" -> { cloud.logout();close() }
                    "cloud/local","cloud/cloud" -> cloud.choose(confirming.substringAfter('/'))
                }
                confirming=""
            }
            "cloud/accept" -> if(!view.busy){cloud.respond(friendId,"accept");close()}
            "cloud/refresh" -> cloud.refresh()
            "cloud/enable" -> {
                val sharing=JSONObject(view.account?.optJSONObject("sharing")?.toString() ?: "{}").put("status",true)
                cloud.account(JSONObject().put("friendsEnabled",true).put("sharing",sharing))
            }
        }
        return null
    }
    fun submit(id:String, value:String, cloud:NativeCloudController):Boolean = when(id){
        "cloud/name" -> {name=value.trim();true}
        "cloud/password" -> {password=value;true}
        "cloud/invite" -> normalizeFriendCode(value).let { code -> isFriendCode(code).also { if(it)cloud.invite(code) } }
        else -> false
    }
}
