package com.blockcolc.preview.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.*
import com.blockcolc.cloud.AccountPreferenceOutbox
import com.blockcolc.cloud.CloudFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable internal fun cloudText(zh:String,en:String)=if(LocalNativeUi.current.language=="en")en else zh

@Composable internal fun NativeSyncIssueBanner(controller:NativeCloudController,view:CloudView,modifier:Modifier=Modifier){
    val color=MaterialTheme.colorScheme
    val retry=view.syncRetry
    val updating=view.working(CloudAction.SYNC)||retry.inFlight
    var seconds by remember(retry.nextAt){mutableStateOf(retry.secondsUntilRetry(SystemClock.elapsedRealtime()))}
    LaunchedEffect(retry.nextAt){
        seconds=null
        val deadline=retry.nextAt?:return@LaunchedEffect
        while(true){
            val now=SystemClock.elapsedRealtime()
            val remaining=retry.secondsUntilRetry(now)?:break
            seconds=remaining
            if(remaining==0L)break
            delay((deadline-now-(remaining-1)*1000).coerceAtLeast(1L))
        }
    }
    val retryLabel=when{
        updating->cloudText("同步中","Syncing")
        seconds!=null->cloudText("重新同步 ${seconds}s","Retry ${seconds}s")
        else->cloudText("重新同步","Sync again")
    }
    val english=LocalNativeUi.current.language=="en"
    BoxWithConstraints(modifier.fillMaxWidth().testTag("home-sync-issue").background(color.error)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).navigationBarsPadding()
        .padding(horizontal=16.dp).heightIn(min=68.dp),contentAlignment=Alignment.Center){
        val compact=maxWidth<(if(english)380.dp else 310.dp)||LocalDensity.current.fontScale>1.25f
        Column(Modifier.fillMaxWidth()){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Row(Modifier.weight(1f).semantics{liveRegion=LiveRegionMode.Polite},verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    if(!compact)NativeMotionGlyph("cloud",0,Modifier.size(20.dp),color.onError)
                    Text(cloudText("云同步未完成","Cloud sync incomplete"),color=color.onError,
                        style=MaterialTheme.typography.bodyLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                CompositionLocalProvider(LocalContentColor provides color.onError){
                    FormalTextAction(retryLabel,if(compact)"" else "reset",controller::refresh,enabled=!view.busy,
                        maxLines=1,pending=updating,disabledColor=color.onError.copy(alpha=.8f))
                    FormalTextAction(cloudText("忽略","Ignore"),if(compact)"" else "close",controller::ignoreSyncIssue,maxLines=1)
                }
            }
            if(updating)controller.displayedProgress()?.let{NativeCloudProgress(it,onError=true)}
        }
    }
}

@Composable internal fun CloudField(label:String,value:String,onChange:(String)->Unit,secret:Boolean=false,enabled:Boolean=true){
    val colors=MaterialTheme.colorScheme
    var visible by remember{mutableStateOf(false)}
    LaunchedEffect(value.isEmpty()){if(value.isEmpty())visible=false}
    Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        NativeText(label,NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().border(1.dp,colors.outline).background(colors.surface).padding(start=12.dp,end=4.dp),
            verticalAlignment=Alignment.CenterVertically,
        ){
            BasicTextField(value,onChange,Modifier.weight(1f).heightIn(min=44.dp).padding(vertical=10.dp).semantics{contentDescription=label},enabled=enabled,singleLine=true,
                textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),
                cursorBrush=androidx.compose.ui.graphics.SolidColor(colors.primary),
                visualTransformation=if(secret&&!visible)PasswordVisualTransformation()else VisualTransformation.None,
                keyboardOptions=KeyboardOptions(keyboardType=if(secret)KeyboardType.Password else KeyboardType.Text))
            if(secret)NativeIconAction(if(visible)cloudText("隐藏密码","Hide password")else cloudText("显示密码","Show password"),if(visible)"eyeopen"else"eyeclosed",{visible=!visible},enabled=enabled)
        }
    }
}
@Composable private fun CloudGroup(title:String,explanation:String?=null,content:@Composable ColumnScope.()->Unit){
    var expanded by rememberSaveable(title){mutableStateOf(false)}
    NativeDisclosure(title,expanded=expanded,onExpandedChange={expanded=it},contentSpacing=0.dp,
        trailing=explanation?.let{hint->@Composable {NativeInfoAction(title,hint)}},content=content)
}
@Composable internal fun CloudError(code:String?){if(code==null)return
    val english=LocalNativeUi.current.language=="en"
    val message=when(code){
        "LOGIN_FAILED"->if(english)"Username or password is incorrect."else"用户名或密码不正确。"
        "PASSWORD_LENGTH"->if(english)"Use a password of 10–256 characters."else"密码需要 10–256 个字符。"
        "CURRENT_PASSWORD_INVALID"->if(english)"The current password is incorrect."else"当前密码不正确。"
        "PASSWORD_UNCHANGED"->if(english)"Choose a different password."else"请使用不同的新密码。"
        "PASSWORD_MISMATCH"->if(english)"The new passwords do not match."else"两次输入的新密码不一致。"
        "UNAUTHORIZED"->if(english)"Sign in again to continue."else"登录已失效，请重新登录。"
        "USERNAME_FORMAT"->if(english)"Use 3–32 letters, numbers or underscores."else"用户名使用 3–32 位字母、数字或下划线。"
        "USERNAME_TAKEN"->if(english)"This username is already taken."else"这个用户名已被使用。"
        "SYNC_CONFLICT","PLAN_CONFLICT"->if(english)"Both devices changed the same record. Your local data is retained; choose which workspace to use."else"两台设备修改了同一条记录。本机内容已保留，请选择要使用的工作区。"
        "DOMAIN_CONFLICT"->if(english)"Cloud workspace validation did not pass. Your local data is retained; try syncing again."else"云端工作区校验未通过，本机内容已保留；请刷新同步或稍后重试。"
        "LOCAL_SANDBOX_CONFLICT"->if(english)"The cloud layout differs. This device kept your sandbox edits; export a local backup before changing the layout."else"云端布局不同。本机沙盒改动已保留，修改布局前请先导出本地备份。"
        "CLOUD_SANDBOX_MODE_CHANGED"->if(english)"The cloud sync format just changed. Sync again to check the workspace."else"云同步格式刚刚更新，请重新同步核对工作区。"
        "CLOUD_SANDBOX_NEWER"->if(english)"The cloud has newer sandbox data. Update Blockcolc before applying this workspace."else"云端包含新版沙盒数据，请更新方块钟后再应用这份工作区。"
        "WORKSPACE_REPLACED"->if(english)"Cloud history was replaced. Choose before syncing this device."else"云端记录已被替换，请先选择本机的同步方式。"
        "EXECUTION_CHANGED","EXECUTING_ELSEWHERE"->if(english)"Another device controls this plan. Refresh or take over."else"计划由另一台设备执行，请刷新或主动接管。"
        "BACKUP_NOT_SYNCED"->if(english)"Local changes are still syncing. Try backing up again."else"本机改动正在同步，稍后再备份。"
        "EXTERNAL_FOCUS_IN_PROGRESS"->if(english)"This account is focusing in another app."else"这个账号正在其他软件专注。"
        "SHARED_FOCUS_REQUIRED"->if(english)"Update Blockcolc to sync this shared-focus account."else"该账户已开启多设备共用专注，请更新方块钟后继续同步。"
        "SHARED_FOCUS_DISABLED"->if(english)"Shared focus is not enabled on this account."else"该账户未开启多设备共用专注。"
        "PLAN_IN_PROGRESS"->if(english)"Finish or cancel the active focus plan first."else"请先结束当前进行中的专注计划，再调整此项设置。"
        "PLAN_NOT_FOUND","PLAN_NOT_READY"->if(english)"Focus status changed on another device. Refreshing now."else"专注状态已在另一台设备更新。"
        "ORIGIN_ONLY"->if(english)"Only the device that started this focus reports background checks."else"仅发起专注的设备记录后台离开次数。"
        "OFFLINE_ROUND_ALREADY_ENDED"->if(english)"The offline round already ended; syncing its history now."else"离线专注轮次已结束，正在合并历史记录。"
        "CLIENT_UPDATE_REQUIRED"->if(english)"Update Blockcolc to continue cloud sync."else"请更新方块钟后继续云同步。"
        "EXTERNAL_FOCUS_OVERLAP"->if(english)"An offline record overlaps an accepted external session."else"有本机离线记录与已同步的第三方专注重叠。"
        "FRIEND_NOT_FOUND"->if(english)"Friend not found or friends are disabled."else"没有找到好友，或对方未开启好友功能。"
        "LOCAL_CHANGED"->if(english)"Local changes were kept; syncing will retry."else"本机新改动已保留，将重新同步。"
        "REQUEST_TIMEOUT"->if(english)"The cloud request timed out. Sync again to check its result."else"云端请求超时，请重新同步核对结果。"
        "TLS_UNAVAILABLE"->if(english)"Unable to verify the cloud connection. Check the device date and time."else"无法验证云端连接，请检查设备日期和时间。"
        "CLOUD_EMPTY"->if(english)"The cloud workspace is empty. Your local records are kept."else"云端暂无记录，本机内容已保留。"
        "CLOUD_DEVICE_MEMORY_LIMIT"->if(english)"This device ran out of memory while syncing."else"同步时设备可用内存不足。"
        "CLOUD_ASSET_DIGEST","CLOUD_PACKAGE_DIGEST","CLOUD_RESPONSE_TOO_LARGE"->if(english)"The cloud data did not pass verification."else"云端数据未通过校验。"
        else->if(english)"Sync is unavailable. Local focus and data remain usable; try again later."else"同步暂不可用，本地专注和记录仍可使用，请稍后重试。"
    }
    Text(message,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
}

/** Stage changes and terminal clears are immediate. Within one stage the
 * conflated state supplies the newest sample after at most 100 ms, including
 * the tail of a burst followed by an idle network. No timer when unobserved. */
@Composable private fun NativeCloudController.displayedProgress(): CloudSyncProgress? {
    var shown by remember(this) { mutableStateOf<CloudSyncProgress?>(null) }
    LaunchedEffect(this) {
        syncProgress.map { it?.stage }.distinctUntilChanged().collectLatest { stage ->
            if (stage == null) shown = null
            else syncProgress.collect { latest ->
                if (latest?.stage == stage) {
                    shown = latest
                    delay(100)
                }
            }
        }
    }
    return shown
}

@Composable private fun CloudAccountSync(controller: NativeCloudController, view: CloudView, username: String) {
    val colors = MaterialTheme.colorScheme
    val progress = controller.displayedProgress()
    val choosing = view.choiceRequired && (view.working(CloudAction.USE_CLOUD) || view.working(CloudAction.REPLACE_CLOUD))
    val initial = username.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "B"
    NativeSheetCard(
        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        accentBorder = view.error == null,
        accentColor = if (view.error != null) colors.error else colors.primary,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        contentSpacing = 10.dp,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(colors.primary.copy(alpha = 0.12f))
                    .border(1.dp, colors.primary.copy(alpha = 0.48f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(initial, style = MaterialTheme.typography.titleMedium, color = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(username, style = MaterialTheme.typography.titleMedium, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress == null) CloudWorkspaceFeedback(view)
            }
            FormalTextAction(
                label = cloudText("同步", "Sync"),
                icon = "reset",
                onClick = controller::refresh,
                enabled = !view.busy && progress == null,
                pending = view.working(CloudAction.SYNC) || (progress != null && view.receipt?.result != CloudResult.WORKING),
            )
        }
        if (!choosing) progress?.let { NativeCloudProgress(it) }
    }
}

@Composable private fun CloudWorkspaceFeedback(view:CloudView){
    val receipt=view.receipt?.takeUnless{it.result==CloudResult.COMPLETE&&view.error!=null}
    val label=when(receipt?.result){
        CloudResult.WORKING->when(receipt.action){
            CloudAction.USE_CLOUD,CloudAction.REPLACE_CLOUD->cloudText("正在替换工作区…","Replacing workspace…")
            else->cloudText("正在处理…","Working…")
        }
        CloudResult.COMPLETE->when(receipt.action){
            CloudAction.SYNC->cloudText("同步完成","Sync complete")
            CloudAction.USE_CLOUD->cloudText("已使用云端内容","Cloud workspace applied")
            CloudAction.REPLACE_CLOUD->cloudText("已用本机内容替换云端","Cloud workspace replaced")
            CloudAction.TAKEOVER->cloudText("已接管计划","Plan taken over")
            CloudAction.BACKUP->cloudText("云端备份已保存","Cloud backup saved")
            CloudAction.RESTORE->cloudText("云端备份已恢复","Cloud backup restored")
            CloudAction.REVOKE_DEVICE->cloudText("设备已移除","Device removed")
            CloudAction.ENABLE_SHARED_FOCUS->cloudText("已开启多设备共用专注","Shared focus enabled")
            CloudAction.DISABLE_SHARED_FOCUS->cloudText("已切回单设备执行权","Returned to single-device mode")
            CloudAction.RECONCILE_OFFLINE->cloudText("离线记录已处理","Offline records reconciled")
        }
        CloudResult.NEEDS_CHOICE->cloudText("同步暂停，请选择处理方式","Sync paused. Choose how to continue.")
        CloudResult.RETRY_PENDING->cloudText("本机有新改动，稍后继续同步","Local changes pending. Sync will retry.")
        CloudResult.FAILED->null
        null->when{
            view.choiceRequired->cloudText("等待选择同步方式","Choose how to sync")
            view.busy->cloudText("正在连接云端…","Connecting to cloud…")
            view.error!=null->null
            view.accountPending->cloudText("账户设置已保存，等待同步","Account settings saved; sync pending")
            view.lastSync!=null->cloudText("已同步","Synced")
            else->cloudText("尚未同步","Not synced yet")
        }
    }
    Column(Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite}){
        if(label!=null)Text(label,style=MaterialTheme.typography.bodySmall)
        if(view.sandboxLocalOnly) Text(
            cloudText("云同步包含基础布局；新版沙盒细节只保存在本机与本地备份。", "Cloud sync covers the basic layout. New sandbox details stay on this device and in local backups."),
            style=MaterialTheme.typography.bodySmall,
        )
        CloudError(receipt?.error)
        if(view.error!=receipt?.error)CloudError(view.error)
    }
}

@Composable internal fun NativeCloudSettings(view:CloudView,onOpen:()->Unit){
    NativeSettingLink(if(view.account==null)cloudText("登录或创建账户","Sign in or create account")else cloudText("管理账户","Manage account"),onOpen,
        description=if(view.account==null)cloudText("可选开启，离线照常使用","Optional; works offline")else view.account.optString("username"))
}

@Composable private fun NativeCloudPolicySheet(open:Boolean,onClose:()->Unit){
    val english=LocalNativeUi.current.language=="en"
    val context=LocalContext.current
    val uri=LocalUriHandler.current
    val heading=cloudText("云服务条款与隐私说明","Cloud terms & privacy")
    NativeSheet(Unit.takeIf{open},{heading},onClose,initiallyExpanded=true){
        val file=if(english)"en" else "zh-CN"
        var parts by remember(context,file){mutableStateOf<List<String>?>(null)}
        LaunchedEffect(context,file){
            parts=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
                runCatching{context.assets.open("cloud-policy/$file.md").bufferedReader().use{it.readText()}
                    .trim().split(Regex("\\r?\\n\\r?\\n")).drop(1)}.getOrElse{emptyList()}
            }
        }
        val content=parts
        when{
            content==null->NativeBusy(Modifier.size(20.dp))
            content.isEmpty()->Text(cloudText("暂时无法读取说明","Notice unavailable"))
            else->for(part in content){
                if(part.startsWith("## "))Text(part.removePrefix("## "),style=MaterialTheme.typography.titleMedium)
                else Text(part,style=MaterialTheme.typography.bodyMedium)
            }
        }
        NativeSettingLink(cloudText("联系项目维护者","Contact the maintainers"),{
            runCatching{uri.openUri("https://github.com/Dieight/blockcolc")}
        })
    }
}

/** Do not leave an authorized image visible until the next ten-second poll. */
@Composable private fun FriendNetworkWatch(controller: NativeCloudController, account: String) {
    val context = LocalContext.current
    DisposableEffect(context, controller, account) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
            ?: return@DisposableEffect onDispose {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            // Callbacks are serialized by Android. API 23 reports each network,
            // so losing Wi-Fi must not count as offline if cellular is still up.
            val networks = mutableSetOf<Network>()
            var lost = false
            override fun onAvailable(network: Network) {
                if (Build.VERSION.SDK_INT >= 24) networks.clear()
                networks.add(network)
                if (lost) controller.community.refreshChangedFriends()
                lost = false
            }
            override fun onLost(network: Network) {
                networks.remove(network)
                if (networks.isEmpty()) {
                    lost = true
                    controller.community.networkLost(account)
                }
            }
        }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= 24) manager.registerDefaultNetworkCallback(callback)
            else manager.registerNetworkCallback(NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        }.isSuccess
        onDispose {
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
}

@Composable internal fun NativeCloudPanels(controller:NativeCloudController,view:CloudView,accountOpen:Boolean,friendsOpen:Boolean,onCloseAccount:()->Unit,onCloseFriends:()->Unit,onOpenFocusConflicts:()->Unit={}){
    val english=LocalNativeUi.current.language=="en"
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    fun tr(zh:String,en:String)=if(english)en else zh
    var username by rememberSaveable{mutableStateOf("")};var password by remember{mutableStateOf("")};var registration by rememberSaveable{mutableStateOf(false)}
    var restoreConfirm by remember{mutableStateOf(false)};var logoutConfirm by remember{mutableStateOf(false)}
    // The task badge and world windows also depend on the summary after the sheet closes.
    if (view.account?.optBoolean("friendsEnabled") == true && view.friends.isNotEmpty()) {
        FriendNetworkWatch(controller, view.account.getString("id"))
    }
    var removing by remember(friendsOpen,view.account?.optString("id")){mutableStateOf<String?>(null)}
    var passwordOpen by remember{mutableStateOf(false)}
    var passwordPending by remember{mutableStateOf(false)}
    var policyOpen by rememberSaveable{mutableStateOf(false)}
    NativeSheet(Unit.takeIf{accountOpen},{tr("账户与云同步","Account & cloud")},onCloseAccount,
        initiallyExpanded=true,
        contentSpacing=if(view.account==null)12.dp else 0.dp){
        if(view.account==null){
            if(view.revocationUnconfirmed) NativeSheetCallout(
                tr("已退出本机并停止同步。服务器未确认撤销会话；你可以在其他已登录设备上撤销此设备。","Signed out on this device and sync has stopped. The server did not confirm revocation; you can revoke this device from another signed-in device."),
                icon="info",
            )
            NativeSheetCallout(
                tr("不登录也能完整使用方块钟。登录后同步记录和偏好，导入的材质包、音频留在本机。","All features work without an account. Sync records and preferences; imported textures and audio stay on this device."),
                icon="cloud",
                accent=true,
            )
            NativeSegments(listOf("login" to tr("登录","Sign in"),"register" to tr("注册","Register")),if(registration)"register"else"login",{registration=it=="register"},!view.busy)
            NativeSheetCard(padding=PaddingValues(horizontal=14.dp,vertical=10.dp),contentSpacing=6.dp){
                CloudField(tr("用户名","Username"),username,{username=it})
                CloudField(tr("密码（至少 10 位）","Password (at least 10 characters)"),password,{password=it},true)
            }
            NativeAction(if(registration)tr("创建账户","Create account")else tr("登录并同步","Sign in & sync"),{controller.login(username,password,registration);password=""},Modifier.fillMaxWidth(),pending=view.busy,enabled=view.ready&&username.isNotBlank()&&password.length>=10)
            if(view.error=="LOCAL_CREDENTIALS_UNAVAILABLE")NativeAction(tr("退出本机账户","Sign out on this device"),controller::logout,Modifier.fillMaxWidth(),primary=false)
        }else{
            val account=view.account
            CloudAccountSync(controller,view,account.optString("username"))
            NativeSettingLink(tr("修改密码","Change password"),{passwordOpen=true})
            if(view.choiceRequired){
                Spacer(Modifier.height(6.dp))
                NativeSheetCallout(
                    if (view.sandboxConflict) tr(
                        "可以保持本机规划不动。若要应用云端，请先到设置的「本地备份 → 导出 JSON」另存规划，再回来选择使用云端。替换也会留下本机回滚点。",
                        "You can leave this device's plan unchanged. To apply the cloud layout, first save a copy in Settings → Local backups → Export JSON, then return here. Applying the cloud layout also keeps a local rollback."
                    ) else tr(
                        "本机与云端都有内容，请选择一次。替换前保留本机回滚点；相同记录的冲突不会擅自覆盖。",
                        "Both workspaces have content. Choose once. A local rollback is kept before replacement; conflicting records are not overwritten."
                    ),
                    icon="info",
                    danger=true,
                )
                val choices=listOf(
                    Triple("cloud",CloudAction.USE_CLOUD,tr("使用云端内容","Use cloud workspace")),
                    Triple("local",CloudAction.REPLACE_CLOUD,tr("以本机替换云端","Replace cloud with this device"))
                )
                for((strategy,action,label)in choices){
                    val working=view.working(action)
                    NativeInlineAction(label,{controller.choose(strategy)},"check",enabled=!view.busy,pending=working)
                    if(working)controller.displayedProgress()?.let{NativeCloudProgress(it)}
                }
            }
            NativeSeparator()
            if (view.sharedFocusEnabled) {
                CloudGroup(
                    tr("多设备共用专注与设备", "Shared focus & devices"),
                    tr("任一设备可直接开始、查看与结束同一份专注计划，无需手动接管", "Start, view or finish the same focus plan from any device without manual takeover"),
                ) {
                    val activePhase = view.sharedFocus?.phase
                    val statusSummary = when {
                        view.offlineRunning != null -> tr("当前为本机离线临时专注（待同步）", "Local temporary focus active (pending sync)")
                        view.focusConflicts.isNotEmpty() -> tr("有 {0} 条离线专注重叠待选择", "{0} offline overlap(s) awaiting choice").replace("{0}", view.focusConflicts.size.toString())
                        view.offlinePendingCount > 0 -> tr("有 {0} 条本机专注记录待连网同步", "{0} offline focus record(s) pending sync").replace("{0}", view.offlinePendingCount.toString())
                        activePhase in setOf("focus", "extension", "rest", "ready", "report") -> tr("已开启 · 当前多端同步进行中", "Enabled · active plan synced across devices")
                        else -> tr("已开启 · 任一设备可直接开始专注", "Enabled · start directly from any device")
                    }
                    NativeSheetCallout(
                        text = statusSummary,
                        modifier = Modifier.padding(vertical = 6.dp),
                        icon = if (view.focusConflicts.isNotEmpty()) "info" else "cloud",
                        accent = view.focusConflicts.isEmpty(),
                        danger = view.focusConflicts.isNotEmpty(),
                    )
                    if (view.focusConflicts.isNotEmpty()) {
                        NativeSeparator()
                        NativeInlineAction(
                            tr("处理离线专注重叠", "Resolve offline focus overlaps"),
                            { onCloseAccount(); onOpenFocusConflicts() },
                            "info",
                            tr("前往选择", "Resolve"),
                            enabled = !view.busy,
                        )
                    }
                    if (view.sharedFocus?.isActivePlan != true && view.offlineRunning == null) {
                        NativeSeparator()
                        NativeInlineAction(
                            tr("切回单设备执行权", "Switch back to single-device executor"),
                            controller::disableSharedFocus,
                            "reset",
                            tr("切回", "Switch"),
                            enabled = !view.busy,
                            pending = view.working(CloudAction.DISABLE_SHARED_FOCUS),
                        )
                    }
                    val colors = MaterialTheme.colorScheme
                    view.devices.forEach { device ->
                        NativeSeparator()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = NativeSettingsRowHeight),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(device.optString("name"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (device.optBoolean("current")) {
                                Box(
                                    Modifier
                                        .background(colors.primary.copy(alpha = 0.10f))
                                        .border(1.dp, colors.primary.copy(alpha = 0.40f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(tr("本机", "This device"), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                                }
                            } else {
                                NativeIconAction(tr("移除设备", "Revoke device"), "close", { controller.revokeDevice(device.getString("id")) }, enabled = !view.busy)
                            }
                        }
                    }
                }
            } else {
                CloudGroup(
                    tr("多设备共用专注", "Shared multi-device focus"),
                    tr("开启后任一设备可直接开始与结束专注，去掉日常接管；需已登录设备更新至支持版本", "Start and finish focus from any device without takeover; all signed-in devices must support shared focus"),
                ) {
                    NativeSheetCallout(
                        text = tr("开启后多端直接同步同一份倒计时，不再区分执行设备与仅查看。若还有旧版设备未更新，可暂缓开启。",
                            "Devices share one live countdown without manual takeover. Wait to enable if an older client still signs in to this account."),
                        modifier = Modifier.padding(vertical = 6.dp),
                        icon = "cloud",
                        accent = true,
                    )
                    NativeInlineAction(
                        tr("开启多设备共用专注", "Enable shared focus"),
                        controller::enableSharedFocus,
                        "play",
                        tr("开启", "Enable"),
                        enabled = !view.busy,
                        pending = view.working(CloudAction.ENABLE_SHARED_FOCUS),
                    )
                }
                NativeSeparator()
                CloudGroup(tr("执行设备","Execution device"),tr("一台执行，其他设备可接管","One executor; other devices can take over")){
                    if(!view.owned)NativeInlineAction(tr("本机仅查看","View only"),controller::takeover,"play",
                        tr("接管","Take over"),enabled=!view.busy,pending=view.working(CloudAction.TAKEOVER))
                    val colors = MaterialTheme.colorScheme
                    view.devices.forEachIndexed{index,device->
                        if(index>0||!view.owned)NativeSeparator()
                        Row(Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Text(device.optString("name"),Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
                            if(device.optBoolean("current")){
                                Box(
                                    Modifier
                                        .background(colors.primary.copy(alpha = 0.10f))
                                        .border(1.dp, colors.primary.copy(alpha = 0.40f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(tr("本机","This device"),style=MaterialTheme.typography.labelSmall,color=colors.primary)
                                }
                            } else NativeIconAction(tr("移除设备","Revoke device"),"close",{controller.revokeDevice(device.getString("id"))},enabled=!view.busy)
                        }
                    }
                }
            }
            NativeSeparator()
            CloudGroup(tr("云端备份","Cloud backup"),tr("每日合并，只保留一份","One merged daily recovery snapshot")){
                NativeInlineAction(view.backup?.optString("date")?:tr("尚无云端备份","No cloud backup yet"),
                    controller::captureBackup,"cloud",tr("立即备份","Back up now"),enabled=!view.busy,pending=view.working(CloudAction.BACKUP))
                if(view.backup!=null){
                    NativeSeparator()
                    NativeInlineAction(tr("恢复云端备份","Restore cloud backup"),{restoreConfirm=true},"import",
                        enabled=!view.busy,pending=view.working(CloudAction.RESTORE))
                }
            }
            LocalOpenFriendCenter.current?.let { openFriends ->
                NativeSeparator()
                NativeSettingLink(tr("好友功能","Friends"),openFriends,
                    value=when {
                        !account.has("friendsEnabled") -> tr("正在读取","Loading")
                        !account.optBoolean("friendsEnabled") -> tr("未开启","Off")
                        else -> null
                    })
            }
            NativeSeparator()
            CloudGroup(tr("第三方接入","App integrations")){
                NativeIntegrations(controller,account.getString("id"),account.optBoolean("friendsEnabled"))
            }
            NativeSeparator()
            NativeInlineAction(tr("退出登录","Sign out"),{logoutConfirm=true},"close",enabled=!view.busy)
        }
        if(view.account==null)CloudError(view.error)
        if(view.account!=null)NativeSeparator()
        NativeSettingLink(tr("云服务条款与隐私说明","Cloud terms & privacy"),{policyOpen=true})
    }
    NativeCloudPolicySheet(accountOpen&&policyOpen,{policyOpen=false})
    val passwordAccount=view.account?.optString("id")?.takeIf{accountOpen&&passwordOpen&&it.isNotEmpty()}
    NativeSheet(passwordAccount,{tr("修改密码","Change password")},{passwordOpen=false},
        dismissible=!passwordPending){accountId->
        var current by remember{mutableStateOf("")}
        var next by remember{mutableStateOf("")}
        var confirmation by remember{mutableStateOf("")}
        var passwordError by remember{mutableStateOf<String?>(null)}
        var saved by remember{mutableStateOf(false)}
        CloudField(tr("当前密码","Current password"),current,{current=it;saved=false;passwordError=null},true,!passwordPending)
        CloudField(tr("新密码（10–256 位）","New password (10–256 characters)"),next,{next=it;saved=false;passwordError=null},true,!passwordPending)
        CloudField(tr("确认新密码","Confirm new password"),confirmation,{confirmation=it;saved=false;passwordError=null},true,!passwordPending)
        Text(tr("修改后，其他设备和浏览器需要重新登录。","Other devices and browsers will need to sign in again."),
            style=MaterialTheme.typography.bodySmall)
        NativeAction(tr("保存新密码","Save new password"),{
            if(passwordPending)return@NativeAction
            when{
                next!=confirmation->passwordError="PASSWORD_MISMATCH"
                current==next->passwordError="PASSWORD_UNCHANGED"
                else->{
                    focus.clearFocus();keyboard?.hide();passwordError=null;passwordPending=true
                    controller.changePassword(accountId,current,next){error->
                        passwordPending=false;passwordError=error
                        if(error==null){current="";next="";confirmation="";saved=true}
                    }
                }
            }
        },Modifier.fillMaxWidth(),pending=passwordPending,enabled=current.isNotEmpty()&&next.length in 10..256&&confirmation.isNotEmpty())
        if(saved)Text(tr("密码已更新。","Password updated."),style=MaterialTheme.typography.bodySmall)
        CloudError(passwordError)
    }
    NativeSheet(Unit.takeIf{friendsOpen},{tr("好友","Friends")},onCloseFriends,initiallyExpanded=true,contentSpacing=0.dp){
        val account=view.account
        when{
            account==null->NativeSheetCallout(tr("请先在设置中登录。","Sign in first in Settings."),icon="cloud")
            !account.has("friendsEnabled")||!account.has("sharing")->{
                NativeInlineAction(tr("读取好友设置","Load friend settings"),controller::refresh,"reset",
                    enabled=!view.busy,pending=view.busy)
            }
            !account.optBoolean("friendsEnabled")->{
                NativeEmptyStatePlate(
                    motif=NativeEmptyMotif.FRIENDS_BRIDGE,
                    title=tr("好友功能未开启","Friends are off"),
                    caption=tr("新账户默认不分享。重新开启会沿用原有分享选项，聚落预览需另行授权。",
                        "Sharing is off for new accounts. Re-enabling restores prior sharing choices. Settlement previews need separate permission."),
                    compact=true,
                )
                Spacer(Modifier.height(10.dp))
                NativeAction(tr("开启好友功能","Enable friends"),{
                    controller.account(JSONObject().put("friendsEnabled",true),account.getString("id"))
                },Modifier.fillMaxWidth(),pending=view.accountPending,enabled=!view.busy&&!view.accountPending,icon="friends")
            }
            else->key(account.getString("id")){
                NativeFriendsPanel(controller,view,onRemove={removing=it})
            }
        }
        CloudError(view.friendsError)
        if(view.accountPending)NativeText(tr("设置待同步，云端权限暂未更新。","Settings pending. Cloud access has not changed yet."),
            NativeTextRole.CAPTION)
    }
    NativeSheet(Unit.takeIf{restoreConfirm},{tr("恢复云端备份？","Restore cloud backup?")},{restoreConfirm=false}){
        NativeSheetCallout(tr("本机当前内容会先保留回滚点。其他设备需重新选择同步方式。","A local rollback is kept first. Other devices must choose how to sync again."),icon="import")
        NativeAction(tr("确认恢复","Restore"),{restoreConfirm=false;controller.restoreBackup()},Modifier.fillMaxWidth())
    }
    val removable=view.friends.find{it.optString("id")==removing&&it.optString("status")=="accepted"}
    NativeSheet(removing?.takeIf{friendsOpen&&removable!=null},{tr("移除好友？","Remove friend?")},{removing=null}){id->
        val name=removable?.optString("name").orEmpty()
        NativeSheetCallout(tr("移除 $name 后，彼此的专注状态、热力图和聚落预览将不再共享。重新添加需要对方再次接受邀请。","After removing $name, neither of you will see the other's focus status, heatmap or settlement preview. Adding them again needs a new invite."),icon="close",danger=true)
        NativeAction(tr("确认移除","Remove"),{
            if(removing==id&&removable!=null){removing=null;controller.respond(id,"remove")}
        },Modifier.fillMaxWidth(),enabled=!view.busy&&removing==id&&removable!=null,danger=true,icon="close")
    }
    NativeSheet(Unit.takeIf{logoutConfirm},{tr("退出登录？","Sign out?")},{logoutConfirm=false}){
        NativeSheetCallout(tr("本机内容保留，停止云同步与好友状态上传。","Local data stays. Cloud sync and friend updates stop."),icon="cloud")
        NativeAction(tr("退出登录","Sign out"),{logoutConfirm=false;controller.logout()},Modifier.fillMaxWidth())
    }
}

@Composable
private fun NativeIntegrations(controller: NativeCloudController, account: String, friendsEnabled: Boolean) {
    val english = LocalNativeUi.current.language == "en"
    fun tr(zh: String, en: String) = if (english) en else zh
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember(account) { mutableStateOf<JSONObject?>(null) }
    var pending by remember(account) { mutableStateOf<String?>(null) }
    val busy = pending != null
    var problem by remember(account) { mutableStateOf<String?>(null) }
    var name by rememberSaveable(account, stateSaver=TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var attempted by remember(account) { mutableStateOf(false) }
    var upload by rememberSaveable(account) { mutableStateOf(false) }
    var read by rememberSaveable(account) { mutableStateOf(false) }
    var days by rememberSaveable(account) { mutableStateOf("90") }
    var generated by remember(account) { mutableStateOf<String?>(null) }
    var copied by remember(account) { mutableStateOf(false) }
    var revoking by remember(account) { mutableStateOf<JSONObject?>(null) }
    fun send(method: String = "GET", body: JSONObject? = null, id: String? = null) {
        if (pending != null) return
        pending = method
        problem = null
        scope.launch {
            try {
                val response = controller.integrations(account, method, body, id)
                if (method == "POST") {
                    generated = response.getString("token")
                    response.remove("token")
                    copied = false
                    name = TextFieldValue()
                    attempted = false
                }
                settings = response
                if (method == "DELETE") revoking = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                problem = (error as? CloudFailure)?.code ?: "NETWORK_UNAVAILABLE"
            } finally {
                pending = null
            }
        }
    }
    LaunchedEffect(account) { send() }
    val current = settings
    val canEdit = current != null && !busy
    NativeToggle(tr("允许好友通过第三方查看我的分享","Allow friends to view my shares in other apps"),
        value=friendsEnabled && current?.optBoolean("shareWithIntegrations") == true, enabled=friendsEnabled && canEdit) {
        send("PATCH", JSONObject().put("shareWithIntegrations", it))
    }
    val tokens = current?.getJSONArray("tokens")
    for (index in 0 until (tokens?.length() ?: 0)) {
        val token = checkNotNull(tokens).getJSONObject(index)
        val permissions = listOfNotNull(
            tr("上报专注","Report focus").takeIf { token.getBoolean("uploadFocus") },
            tr("读取好友","Read friends").takeIf { token.getBoolean("readFriends") },
            token.optString("expiresAt").take(10),
        )
        NativeSeparator()
        NativeInlineAction(token.getString("name"), { revoking=token }, "close", tr("撤销","Revoke"),
            description={Text(permissions.joinToString(" · "),style=MaterialTheme.typography.bodySmall)}, enabled=!busy)
    }
    NativeSeparator()
    val secret = generated
    if (secret == null) {
        val missingName = attempted && name.text.isBlank()
        val missingAccess = attempted && !missingName && !upload && !read
        NativeTextEntry(tr("接入软件名称","App name"), name, { if (it.text.length <= 64) name=it }, enabled=canEdit)
        if (missingName) IntegrationFormError(tr("请输入接入软件名称。","Enter the app name."))
        NativeToggle(tr("上报专注并结算","Report and settle focus"), value=upload, enabled=canEdit) { upload=it }
        NativeSeparator()
        NativeToggle(tr("读取好友","Read friends"), value=read, enabled=canEdit) { read=it }
        if (missingAccess) IntegrationFormError(tr("请至少选择一项权限。","Select at least one permission."))
        NativeSeparator()
        NativeSettingsOptionTitle(tr("令牌有效期","Token expiry"))
        NativeSegments(listOf("30","90","365").map { it to tr("$it 天","$it days") }, days, { days=it }, canEdit)
        NativeSeparator()
        val canRetryLoad = current == null && problem != null
        NativeInlineAction(
            if (canRetryLoad) tr("重试加载","Retry loading") else tr("生成令牌","Generate token"),
            {
                if (current == null) send()
                else {
                    attempted = true
                    if (name.text.isNotBlank() && (upload || read)) {
                        send("POST", JSONObject().put("name",name.text.trim()).put("uploadFocus",upload)
                            .put("readFriends",read).put("days",days.toInt()))
                    }
                }
            },
            if (canRetryLoad) "reset" else "plus",
            enabled = canEdit || canRetryLoad, pending = pending == "GET" || pending == "POST",
        )
    } else {
        NativeInlineAction(tr("接入令牌仅显示一次","Copy your token before closing"), {
            val data = android.content.ClipData.newPlainText("blockcolc token", secret)
            if(android.os.Build.VERSION.SDK_INT>=33) data.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE,true)
            }
            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(data)
            copied = true
        }, "copy", if(copied)tr("已复制","Copied") else tr("复制令牌","Copy token"))
        NativeInlineAction(tr("完成","Done"), { generated=null }, "check")
    }
    CloudError(problem)
    NativeSheet(revoking,{tr("撤销接入令牌","Revoke integration token")},{if(!busy)revoking=null},dismissible=!busy){selected->
        NativeSheetCallout(tr("该软件将无法再使用此令牌。","This app will lose access from this token."),icon="close",danger=true)
        NativeAction(tr("撤销","Revoke"),{send("DELETE",id=selected.getString("id"))},Modifier.fillMaxWidth(),pending=busy,enabled=!busy,danger=true,icon="close")
    }
}

@Composable private fun IntegrationFormError(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
}

@Composable internal fun CloudSharing(value:JSONObject,enabled:Boolean,includeStatus:Boolean=true,onChange:(JSONObject)->Unit){
    val labels=listOf("status" to cloudText("专注状态","Focus status"),"name" to cloudText("当前任务","Current task"),"time" to cloudText("开始与结束时间","Start and end times"),"daily" to cloudText("每日专注时长","Daily focus time"))
    for((key,label)in labels)if(includeStatus||key!="status")NativeToggle(label,value=value.optBoolean(key),enabled=enabled){checked->
        onChange(JSONObject(value.toString()).put(key,checked))
    }
}

/** Default sharing is independent of both the social account switch and
 * local house visibility. The outbox keeps an offline change per account. */
@Composable internal fun NativeFriendPrivacy(controller:NativeCloudController,view:CloudView){
    val account=view.account ?: return
    val accountId=account.getString("id")
    val enabled=account.optBoolean("friendsEnabled")
    val sharing=AccountPreferenceOutbox.editable(account).getJSONObject("sharing")
    var confirming by remember(accountId){mutableStateOf(false)}
    NativeText(cloudText("单独设置过的好友仍沿用各自的分享选项。","Individual friend settings override these defaults."),
        NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.onSurfaceVariant)
    CloudSharing(sharing,enabled&&!view.busy){ next ->
        controller.account(JSONObject().put("sharing",next),accountId)
    }
    NativeSeparator()
    FormalTextAction(cloudText("关闭好友功能","Disable friends"),"close",{confirming=true},
        enabled=enabled&&!view.busy&&!view.accountPending)
    val disableTitle = cloudText("关闭好友功能？","Disable friends?")
    NativeSheet(accountId.takeIf{confirming&&enabled},{disableTitle},{confirming=false}){
        NativeSheetCallout(cloudText("好友关系会保留，但双方的聚落预览授权将被清除，重新开启后需再次授权。只想隐藏专注状态，请关闭对应的分享选项。",
            "Your friends stay connected, but both sides must grant settlement preview access again. To hide only your focus status, change its sharing option instead."),
            icon="close",danger=true)
        NativeAction(cloudText("确认关闭","Disable friends"),{ confirming=false
            controller.account(JSONObject().put("friendsEnabled",false),accountId)
        },Modifier.fillMaxWidth(),enabled=!view.busy&&!view.accountPending,danger=true,icon="close")
    }
}
