package com.blockcolc.preview.ui

import androidx.compose.foundation.layout.*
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

@Composable internal fun NativeVillageActions(client:CloudSocialClient,account:String,peer:String,
                                              name:String,server:VillagePermit,online:Boolean) {
    val ui=LocalNativeUi.current
    val library=LocalVisitLibrary.current
    val scope=rememberCoroutineScope()
    var local by remember(account,peer,server){mutableStateOf<VillagePermit?>(null)}
    val permit=local ?: server
    var sharing by rememberSaveable(account,peer){mutableStateOf(false)}
    var visiting by rememberSaveable(account,peer){mutableStateOf(false)}
    var busy by remember(account,peer){mutableStateOf(false)}
    var failed by remember(account,peer){mutableStateOf(false)}
    fun change(visit:Boolean=permit.visit,build:Boolean=permit.build) {
        if(busy)return
        busy=true
        failed=false
        scope.launch {
            try { local=client.configureVillage(account,peer,visit,build) }
            catch(e:CancellationException){throw e}
            catch(_:Exception){failed=true}
            finally{busy=false}
        }
    }
    val progress=permit.progress
    val status=when {
        progress==10000->ui.text("共建灯塔已落成")
        progress!=null->ui.text("共建灯塔 · {0}%",progress/100)
        permit.invited->ui.text("邀请你一起建灯塔")
        permit.build->ui.text("等待对方加入")
        else->null
    }
    if(permit.canVisit){
        FormalTextAction(ui.text("拜访聚落"),"map",{visiting=true},enabled=online&&!busy)
    }
    NativeDisclosure(ui.text("聚落与共建"),status,sharing,{sharing=it},trailing={
        if(busy)NativeBusy(Modifier.size(18.dp))
    }){
        NativeToggle(ui.text("允许对方拜访"),value=permit.visit,enabled=!busy,trailing={
            NativeInfoAction(ui.text("允许对方拜访"),ui.text("分享聚落环境、原生蓝图、位置和进度。自添加图纸显示问号。任务名和留言不会分享。"))
        }) { change(visit=it) }
        NativeToggle(ui.text(if(permit.invited && !permit.build)"接受共同建设" else "共同建设"),value=permit.build,enabled=!busy,
            trailing={NativeInfoAction(ui.text("共同建设"),ui.text("双方开启后，每人专注 150 分钟建成灯塔。只共享合计进度，关闭会清空这次共建。"))}
        ){ change(build=it) }
        if(progress!=null) {
            NativeText(ui.text("各自专注 150 分钟 · 合计 {0}%",progress/100),NativeTextRole.CAPTION,accent=true)
        }
        if(failed)NativeText(ui.text("未能更新，请重试。"),NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.error)
    }
    // Clear even the closing animation's frame on revocation or a lost session.
    if(!server.canVisit || !online){LaunchedEffect(Unit){visiting=false};return}
    val hidden=ui.text("自添加建筑")
    NativeSheet(Unit.takeIf { visiting },{name},{visiting=false},initiallyExpanded=true){
        var snapshot by remember { mutableStateOf<SettlementHistory?>(null) }
        var error by remember { mutableStateOf(false) }
        var reload by remember { mutableIntStateOf(0) }
        LaunchedEffect(reload,account,peer){
            error=false
            try { snapshot=client.visit(account,peer,library,hidden) }
            catch(e:CancellationException){throw e}
            catch(_:Exception){error=true}
        }
        val book=snapshot
        if(error) NativeAction(ui.text("重新读取聚落"),{reload++},primary=false,icon="reset")
        else if(book==null) NativeBusy(Modifier.size(24.dp))
        else NativeAlbumPanel(book,library,visit=true)
    }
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
