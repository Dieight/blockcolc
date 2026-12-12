package com.blockcolc.preview.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.blockcolc.preview.world.AlbumView
import com.blockcolc.preview.world.SettlementAlbum
import com.blockcolc.preview.world.SettlementBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.CloudSocialClient
import com.blockcolc.preview.CommunityWire
import com.blockcolc.preview.DesignReceipt
import com.blockcolc.preview.VillagePermit
import com.blockcolc.preview.blueprints.NativeBlueprintPreview
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalVisitLibrary=staticCompositionLocalOf { NativeBlueprintLibrary() }

/** The image belongs only to a visible, authorized friend card. Neither a
 * screenshot nor an entire friend's album is ever kept in a persistent cache. */
private val thumbnailPainter = kotlinx.coroutines.sync.Semaphore(1)

@Composable internal fun NativeVillageThumbnail(
    account: String,
    peer: String,
    cache: android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>,
    load: suspend () -> SettlementHistory,
) = key(account, peer) {
    val library = LocalVisitLibrary.current
    val request by rememberUpdatedState(load)
    var visible by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var image by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var empty by remember { mutableStateOf(false) }
    LaunchedEffect(visible, attempt) {
        if (!visible) {
            // A long scroll may leave off-screen rows mounted. Let only the LRU
            // retain their bitmaps so memory remains bounded by the viewport.
            image = null
            return@LaunchedEffect
        }
        if (image != null || empty || failed) return@LaunchedEffect
        cache.get(peer)?.let { image = it; return@LaunchedEffect }
        // Avoid fanning out to every row of a scrollable sheet during a fling.
        delay(140)
        try {
            val snapshot = request()
            if (snapshot.plots.isEmpty()) {
                empty = true
                return@LaunchedEffect
            }
            val rendered = thumbnailPainter.withPermit {
                withContext(Dispatchers.Default) {
                    val catalog = NativeBlueprintLibrary(library.items.filter { it.original })
                    val board = SettlementBoard.build(snapshot, catalog, cancelled = { !isActive })
                    val album = SettlementAlbum.prepare(board) { !isActive }
                    ensureActive()
                    album.frame(AlbumView(snapshot.today), 224, 224).pixels.asImageBitmap()
                }
            }
            ensureActive()
            cache.put(peer,rendered)
            image=rendered
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(80.dp).background(colors.surfaceVariant)
            .onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
        contentAlignment = Alignment.Center,
    ) {
        val shown = image
        when {
            shown != null -> Image(shown, cloudText("聚落缩略图", "Settlement thumbnail"),
                Modifier.fillMaxSize().testTag("friend-thumbnail"))
            failed -> NativeIconAction(cloudText("重新读取聚落", "Retry thumbnail"), "reset", {
                failed = false
                attempt++
            })
            empty -> NativeText(cloudText("暂无建筑", "No buildings"), NativeTextRole.CAPTION,
                Modifier.padding(8.dp), color = colors.onSurfaceVariant)
            else -> if (visible) NativeBusy(Modifier.size(18.dp))
        }
    }
}

@Composable internal fun NativeVillageAccess(
    account: String, peer: String, server: VillagePermit, online: Boolean,
    grant: suspend (String, Boolean) -> Boolean,
) {
    val ui = LocalNativeUi.current
    val scope = rememberCoroutineScope()
    var local by remember(account, peer, server.visit) { mutableStateOf<Boolean?>(null) }
    var busy by remember(account, peer) { mutableStateOf(false) }
    var failed by remember(account, peer) { mutableStateOf(false) }
    NativeToggle(cloudText("分享聚落缩略图", "Share settlement thumbnail"),
        value = local ?: server.visit, enabled = online && !busy, trailing = {
            if (busy) NativeBusy(Modifier.size(18.dp))
            else NativeInfoAction(cloudText("分享聚落缩略图", "Share settlement thumbnail"),
                ui.text("分享聚落环境、原生蓝图、位置和进度。自添加图纸显示问号。任务名和留言不会分享。"))
        }) { selected ->
        if (!busy) {
            busy = true
            failed = false
            scope.launch {
                try { local = grant(peer, selected) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }
    }
    if (failed) NativeText(ui.text("未能更新，请重试。"), NativeTextRole.CAPTION,
        color = MaterialTheme.colorScheme.error)
}

internal class DesignAccount(val client:CloudSocialClient,val account:String?,val login:()->Unit)
internal val LocalDesignAccount=staticCompositionLocalOf<DesignAccount?>{null}

@Composable internal fun NativeDesignDesk(library:NativeBlueprintLibrary,available:Boolean) {
    val ui=LocalNativeUi.current
    val auth=LocalDesignAccount.current ?: return
    val account=auth.account
    var open by rememberSaveable(account){mutableStateOf(false)}
    NativeSettingLink(ui.text("蓝图投稿"),{if(account==null)auth.login() else open=true},
        value=if(account==null)ui.text("登录")else null,modifier=Modifier.testTag("blueprint-submissions"))
    if(account==null)return
    val client=auth.client
    val scope=rememberCoroutineScope()
    var sending by remember(account){mutableStateOf(false)}
    NativeSheet(Unit.takeIf{open},{ui.text("蓝图投稿")},{open=false},dismissible=!sending,blurBackground=false){
        val originals=remember(library){library.items.filter{it.category=="user"}}
        var selected by rememberSaveable{mutableStateOf<String?>(null)}
        val item=originals.find{it.id==selected}
        var chooser by rememberSaveable{mutableStateOf(false)}
        var credit by rememberSaveable(stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue())}
        var consent by remember(item){mutableStateOf(false)}
        var receipts by remember{mutableStateOf(emptyList<DesignReceipt>())}
        var message by remember{mutableStateOf("")}
        var problem by remember{mutableStateOf(false)}
        var loading by remember{mutableStateOf(false)}
        var retry by remember{mutableIntStateOf(0)}
        fun showFailure(e:Exception) {
            if(e is CancellationException)throw e
            problem=true
            message=when((e as? CloudFailure)?.code){
                "SUBMISSION_PERMISSION"->"请确认作品授权"
                "SUBMISSION_QUOTA"->"最多同时待审 4 份，每天投稿 8 次。"
                "REQUEST_TOO_LARGE","SUBMISSION_TOO_LARGE"->"图纸超过 6 万方块或 8 MiB。"
                "INVALID_BLUEPRINT","SUBMISSION_TITLE"->"图纸无效，或名称超过 80 个字符。"
                "SUBMISSION_NOT_PENDING"->"稿件状态已更新，请刷新。"
                "UNAUTHORIZED"->"请重新登录"
                else->"请求失败，请重试。"
            }
        }
        LaunchedEffect(retry,account){
            loading=true
            try {receipts=client.receipts(account)}
            catch(e:Exception){showFailure(e)}
            finally{loading=false}
        }
        if(originals.isEmpty()){
            NativeText(ui.text("先在蓝图库导入一张原创建筑图纸。"),NativeTextRole.BODY)
        }else {
            NativeDisclosure(ui.text("选择自添加图纸"),item?.displayName,chooser,{chooser=it},enabled=!sending) {
                for(entry in originals) {
                    NativeSettingLink(entry.displayName,{selected=entry.id;chooser=false},
                        value=ui.text("{0} 个方块",entry.voxelCount))
                }
            }
            if(item!=null) {
                SubmissionPreview(item)
                NativeTextEntry(ui.text("署名（留空则匿名）"),credit,{if(it.text.length<=48)credit=it},enabled=!sending)
                NativeText(ui.text("只提交选中的建筑、图名和署名。告示牌文字和原始坐标会移除。作者可在收录前撤回。"),NativeTextRole.CAPTION)
                NativeToggle(ui.text("我有权以 Apache-2.0 授权此作品"),value=consent,enabled=!sending){consent=it}
                NativeText(ui.text("维护者审核后，入选作品将随版本在应用和公开仓库发布。"),NativeTextRole.CAPTION)
                val oversized=item.voxelCount>CommunityWire.blockLimit
                if(oversized)NativeText(ui.text("图纸超过 6 万方块或 8 MiB。"),NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.error)
                NativeAction(ui.text("提交审核"),{
                    if(!sending) {
                        sending=true
                        message=""
                        scope.launch {
                            try{
                                val (saved,duplicate)=client.submitDesign(account,item,credit.text)
                                receipts=listOf(saved)+receipts.filterNot{it.id==saved.id}
                                problem=false
                                message=if(duplicate)"这张图纸已经提交。" else "投稿已收到"
                                selected=null
                            }catch(e:Exception){showFailure(e)}
                            finally{sending=false}
                        }
                    }
                },Modifier.fillMaxWidth(),pending=sending,enabled=available&&!oversized&&consent&&!loading&&!sending,icon="export")
            }
        }
        NativeSeparator()
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            NativeText(ui.text("我的投稿"),NativeTextRole.SECTION,Modifier.weight(1f))
            NativeIconAction(ui.text("刷新"),"reset",{message="";retry++},pending=loading,enabled=!loading&&!sending)
        }
        if(message.isNotEmpty())NativeText(ui.text(message),NativeTextRole.BODY,
            color=if(problem)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if(!loading&&receipts.isEmpty()&&!problem)NativeText(ui.text("还没有投稿"),NativeTextRole.CAPTION)
        for(receipt in receipts){
            var confirm by remember(receipt.id){mutableStateOf(false)}
            val status=when(receipt.state){
                "selected"->ui.text("已入选")+" · "+receipt.release.orEmpty()
                "rejected"->ui.text("未入选")
                "withdrawn"->ui.text("已撤回")
                "expired"->ui.text("已过期")
                else->ui.text("等待审核")
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    NativeText(receipt.title,NativeTextRole.BODY,maxLines=2)
                    NativeText(status+" · "+ui.text("{0} 个方块",receipt.blocks),NativeTextRole.CAPTION)
                }
                if(receipt.state=="pending")FormalTextAction(ui.text("撤回"),"close",{confirm=!confirm},enabled=!loading&&!sending)
            }
            if(confirm && receipt.state=="pending"){
                NativeText(ui.text("撤回后服务器将移除待审图纸，本机原件保留。"),NativeTextRole.CAPTION)
                NativeAction(ui.text("确认撤回"),{
                    if(!sending) {
                        sending=true
                        scope.launch {
                            try {
                                client.withdrawDesign(account,receipt.id)
                                receipts=receipts.map{if(it.id==receipt.id)it.copy(state="withdrawn")else it}
                                problem=false;message="已撤回"
                            }catch(e:Exception){showFailure(e)}
                            finally{confirm=false;sending=false}
                        }
                    }
                },Modifier.fillMaxWidth(),pending=sending,enabled=!sending,danger=true)
            }
        }
    }
}

@Composable private fun SubmissionPreview(item:NativeBlueprintItem){
    if(item.voxelCount<=CommunityWire.blockLimit)NativeBlueprintPreview(item)
    NativeText(item.displayName+" · "+LocalNativeUi.current.text("{0} 个方块",item.voxelCount),NativeTextRole.BODY)
}
