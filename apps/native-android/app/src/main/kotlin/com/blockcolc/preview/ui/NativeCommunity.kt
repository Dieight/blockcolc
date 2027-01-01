package com.blockcolc.preview.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** The friends summary has no village revision. Revalidate only visible
 * grants on the existing summary clock, including previously empty plots. */
internal class VillagePreview(val image: ImageBitmap?, private val loadedAt: Long) {
    fun fresh(now: Long) = now - loadedAt in 0L until 60_000L
}

@Composable internal fun NativeVillageThumbnail(
    account: String,
    peer: String,
    cache: android.util.LruCache<String, VillagePreview>,
    now: Long,
    load: suspend () -> SettlementHistory,
) = key(account, peer) {
    val library = LocalVisitLibrary.current
    val request by rememberUpdatedState(load)
    var visible by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<VillagePreview?>(null) }
    var failed by remember { mutableStateOf(false) }
    val expired = preview?.fresh(now) == false
    val currentTime by rememberUpdatedState(now)
    LaunchedEffect(visible, attempt, expired) {
        if (!visible) {
            // A long scroll may leave off-screen rows mounted. Let only the LRU
            // retain their bitmaps so memory remains bounded by the viewport.
            preview = null
            return@LaunchedEffect
        }
        if (failed || preview?.fresh(now) == true) return@LaunchedEffect
        cache.get(peer)?.takeIf { it.fresh(now) }?.let { preview = it; return@LaunchedEffect }
        // Avoid fanning out to every row of a scrollable sheet during a fling.
        delay(140)
        try {
            val snapshot = request()
            val rendered = if (snapshot.plots.isEmpty()) null else thumbnailPainter.withPermit {
                withContext(Dispatchers.Default) {
                    val catalog = NativeBlueprintLibrary(library.items.filter { it.original })
                    val board = SettlementBoard.build(snapshot, catalog, cancelled = { !isActive })
                    val album = SettlementAlbum.prepare(board) { !isActive }
                    ensureActive()
                    album.frame(AlbumView(snapshot.today), 224, 224).pixels.asImageBitmap()
                }
            }
            ensureActive()
            val result = VillagePreview(rendered, currentTime)
            cache.put(peer, result)
            preview = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ensureActive()
            cache.remove(peer)
            preview = null
            failed = true
        }
    }
    val colors = MaterialTheme.colorScheme
    val largeType = LocalDensity.current.fontScale >= 1.5f
    Box(
        Modifier.padding(horizontal = 8.dp).size(if (largeType) 64.dp else 80.dp)
            .border(1.dp, colors.outlineVariant).background(colors.surfaceVariant)
            .onGloballyPositioned { visible = !it.boundsInWindow().isEmpty },
        contentAlignment = Alignment.Center,
    ) {
        val shown = preview?.image
        when {
            shown != null -> Image(shown, cloudText("聚落缩略图", "Settlement thumbnail"),
                Modifier.fillMaxSize().testTag("friend-thumbnail"))
            failed -> NativeIconAction(cloudText("重新读取聚落", "Retry thumbnail"), "reset", {
                failed = false
                attempt++
            })
            preview != null -> {
                val empty = cloudText("暂无建筑", "No buildings")
                if (largeType) PixelGlyph("cube", Modifier.size(20.dp).semantics { contentDescription = empty }, colors.onSurfaceVariant)
                else NativeText(empty, NativeTextRole.CAPTION, Modifier.padding(8.dp), color = colors.onSurfaceVariant)
            }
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
    val colors=MaterialTheme.colorScheme
    val auth=LocalDesignAccount.current ?: return
    val account=auth.account
    var open by rememberSaveable(account){mutableStateOf(false)}
    NativeSettingLink(ui.text("蓝图投稿"),{if(account==null)auth.login() else open=true},
        value=if(account==null)ui.text("登录")else null,modifier=Modifier.testTag("blueprint-submissions"))
    if(account==null)return
    val client=auth.client
    val scope=rememberCoroutineScope()
    var sending by remember(account){mutableStateOf(false)}
    NativeSubPage(Unit.takeIf{open},{ui.text("蓝图投稿")},{open=false},dismissible=!sending,contentSpacing=14.dp){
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
        fun showFailure(e:Throwable) {
            if(e is CancellationException)throw e
            problem=true
            val causes=generateSequence(e){it.cause}.take(8).toList()
            val code=causes.filterIsInstance<CloudFailure>().firstOrNull()?.code?:when{
                causes.any{it is OutOfMemoryError}->"CLOUD_DEVICE_MEMORY_LIMIT"
                causes.any{it is javax.net.ssl.SSLException}->"TLS_UNAVAILABLE"
                causes.any{it is java.net.SocketTimeoutException}->"REQUEST_TIMEOUT"
                else->"NETWORK_UNAVAILABLE"
            }
            message=com.blockcolc.presentation.errors.AppErrorMapper.fromCloud(code).message(ui.language)
        }
        LaunchedEffect(retry,account){
            loading=true
            try {receipts=client.receipts(account)}
            catch(e:Exception){showFailure(e)}
            finally{loading=false}
        }
        if(originals.isEmpty()){
            NativeEmptyStatePlate(NativeEmptyMotif.CLOUD_SKY,ui.text("先在蓝图库导入一张原创建筑图纸。"),compact=true)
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
                NativeText(ui.text("只提交选中的建筑、图名和署名。告示牌文字和原始坐标会移除。作者可在收录前撤回。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                NativeToggle(ui.text("我有权以 Apache-2.0 授权此作品"),value=consent,enabled=!sending){consent=it}
                NativeText(ui.text("维护者审核后，入选作品将随版本在应用和公开仓库发布。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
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
            FormalTextAction(ui.text("刷新"),"reset",{message="";retry++},pending=loading,enabled=!loading&&!sending)
        }
        if(message.isNotEmpty())NativeText(if(problem)message else ui.text(message),NativeTextRole.BODY,
            color=if(problem)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if(!loading&&receipts.isEmpty()&&!problem&&originals.isNotEmpty())
            NativeEmptyStatePlate(NativeEmptyMotif.NOTE_SHEET,ui.text("还没有投稿"),compact=true)
        for((index,receipt) in receipts.withIndex()) key(receipt.id){
            if(index>0)NativeSeparator()
            var confirm by remember(receipt.id){mutableStateOf(false)}
            val status=when(receipt.state){
                "selected"->listOfNotNull(ui.text("已入选"),receipt.release?.takeIf{it.isNotBlank()}).joinToString(" · ")
                "rejected"->ui.text("未入选")
                "withdrawn"->ui.text("已撤回")
                "expired"->ui.text("已过期")
                else->ui.text("等待审核")
            }
            Row(Modifier.fillMaxWidth().heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    NativeText(receipt.title,NativeTextRole.BODY,maxLines=2)
                    NativeText(status+" · "+ui.text("{0} 个方块",receipt.blocks),NativeTextRole.CAPTION,
                        color=if(receipt.state=="selected")colors.primary else colors.onSurfaceVariant)
                }
                if(receipt.state=="pending")FormalTextAction(ui.text("撤回"),"close",{confirm=!confirm},enabled=!loading&&!sending)
            }
            if(confirm && receipt.state=="pending"){
                NativeText(ui.text("撤回后服务器将移除待审图纸，本机原件保留。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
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
    if(item.voxelCount<=CommunityWire.blockLimit) NativeBlueprintPreview(
        item, Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant), previewHeight=208.dp)
    NativeText(item.displayName+" · "+LocalNativeUi.current.text("{0} 个方块",item.voxelCount),NativeTextRole.BODY)
}
