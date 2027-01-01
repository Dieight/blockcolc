package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.errors.AppErrorCode
import com.blockcolc.presentation.errors.AppErrorMapper
import com.blockcolc.preview.WorkspaceUiState
import java.util.UUID

/** A UI request owns only its own receipt; an unrelated saved operation must
 * never close this editor or clear its draft. IDs survive Activity recreation. */
@Stable class NativeRequest(pending:String?=null,error:String?=null){
    var pending by mutableStateOf(pending);private set
    var error by mutableStateOf(error);private set
    val busy get()=pending!=null
    fun submit(work:(String)->Unit){if(busy)return;val id=UUID.randomUUID().toString();pending=id;error=null;work(id)}
    fun clearError(){error=null}
    internal fun finish(saved:Boolean,reason:String?){pending=null;error=if(saved)null else reason?:"SAVE_FAILED"}
    internal fun savedState()=listOf(pending?:"",error?:"",processIdentity)
    companion object {
        private val processIdentity=UUID.randomUUID().toString()
        internal fun restore(state:List<String>):NativeRequest {
            // An Activity recreation keeps its in-flight receipt. A dead
            // process has no callback to wait for: reload committed facts,
            // not an indefinitely disabled UI request from that process.
            return NativeRequest(if(state.getOrNull(2)==processIdentity)state[0].ifEmpty{null}else null,state.getOrNull(1)?.ifEmpty{null})
        }
    }
}

@Composable fun rememberNativeRequest(snapshot:WorkspaceUiState,onSaved:()->Unit={}):NativeRequest{
    val request=rememberSaveable(snapshot.generation,snapshot.roomContext,saver=Saver<NativeRequest,List<String>>(
        save={it.savedState()},restore={NativeRequest.restore(it)})){NativeRequest()}
    val saved by rememberUpdatedState(onSaved)
    LaunchedEffect(snapshot.receipts,request.pending){
        val id=request.pending?:return@LaunchedEffect
        val receipt=snapshot.receipts.find{it.id==id}?:return@LaunchedEffect
        request.finish(receipt.saved,receipt.reason)
        if(receipt.saved)saved()
    }
    return request
}

@Composable fun NativeRequestError(request:NativeRequest,message:String="保存失败，请重试。"){
    NativeRequestError(request.error,message)
}

@Composable internal fun NativeRequestError(reason:String?,message:String="保存失败，请重试。"){
    if(reason==null)return
    val ui=LocalNativeUi.current
    val errorInk=MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current).error
    val mapped=AppErrorMapper.fromDomainOrRequest(reason)
    if(mapped!=null){
        Text(
            mapped.message(ui.language),
            color=errorInk,
            modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite},
        )
    }else{
        Column(modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite},verticalArrangement=Arrangement.spacedBy(2.dp)){
            Text(ui.text(message),color=errorInk)
            Text(
                "[${AppErrorCode.STORAGE_WRITE_FAILED.tag}]",
                style=MaterialTheme.typography.labelSmall,
                color=errorInk.copy(alpha=0.8f),
            )
        }
    }
}

internal fun nativeRequestErrorKey(reason:String,fallback:String="保存失败，请重试。")=when(reason){
    "CLOUD_VIEW_ONLY"->"请在账户与云同步中将本机设为执行设备。"
    "EXTERNAL_FOCUS_IN_PROGRESS"->"这个账号正在其他软件专注。请结束后再试。"
    "HABIT_BUILDING_SELECTION_REQUIRED"->"先选择下一栋建筑，再继续这项习惯。"
    "PLAN_IN_PROGRESS"->"当前已有进行中的专注计划，请先同步或结束当前计划。"
    "PLAN_NOT_FOUND","PLAN_NOT_READY"->"专注状态已更新，正在同步最新进度。"
    "ORIGIN_ONLY"->"该项状态由发起专注的设备同步。"
    "SHARED_FOCUS_REQUIRED"->"请更新方块钟后继续同步多设备专注。"
    "NETWORK_UNAVAILABLE","REQUEST_TIMEOUT"->"网络暂不可用，请稍后重试。"
    "BUSY"->"上一项操作仍在完成，请稍后重试。"
    "VIEW_NOT_READY"->"页面尚未更新，请刷新后重试。"
    "OUT_OF_MEMORY"->"可用内存不足，请稍后重试。"
    else->fallback
}

/** TextFieldValue is the source for both selection and composing text. No
 * saved snapshot is written back while the user is editing. Candidate Enter
 * is not a submit; the explicit action remains available for every keyboard. */
@Composable fun NativeTextEntry(label:String,value:TextFieldValue,onValueChange:(TextFieldValue)->Unit,enabled:Boolean=true,singleLine:Boolean=true,onDone:(()->Unit)?=null){
    val colors=MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current)
    BasicTextField(value,onValueChange,enabled=enabled,singleLine=singleLine,
        textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),
        cursorBrush=SolidColor(colors.primary),
        keyboardOptions=KeyboardOptions(imeAction=if(onDone!=null)ImeAction.Done else ImeAction.Default),
        keyboardActions=KeyboardActions(onDone={if(value.composition==null)onDone?.invoke()}),
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).border(1.dp,colors.outline).background(colors.surface).padding(horizontal=12.dp,vertical=10.dp).semantics{contentDescription=label},
        decorationBox={input->Box{if(value.text.isEmpty())Text(label,style=MaterialTheme.typography.bodyLarge,color=colors.onSurfaceVariant);input()}})
}
