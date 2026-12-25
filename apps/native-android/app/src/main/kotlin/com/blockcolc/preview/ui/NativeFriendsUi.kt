package com.blockcolc.preview.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.NativeCloudController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Optional outside the signed-in workspace (for instance during first use). */
internal val LocalOpenFriendCenter = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalFriendTarget = compositionLocalOf<String?> { null }

internal fun CloudView.orderedFriends(preferred:List<String> = friendOrder):List<JSONObject>{
    val ranks=preferred.withIndex().associate{(index,id)->id to index}
    return friends.filter{it.optString("status")=="accepted" && !it.isNull("id") && it.optString("id").isNotBlank()}.sortedWith(
        compareBy<JSONObject>{ranks[it.getString("id")]?:Int.MAX_VALUE}.thenBy{it.optString("name")}.thenBy{it.getString("id")},
    )
}

private fun JSONObject.villagePeer():String? {
    val shared = optJSONObject("visible")?.optBoolean("status") ?: (opt("focusing") is Boolean)
    if(!shared)return null
    return (opt("id") as? String)?.takeIf{it.isNotBlank()}
}

/** The roof belongs to the same palette as the small house in the world.
 * Window status is also written out in the accessible row description. */
@Composable internal fun FriendHouse(peer:String,lit:Boolean) {
    val roof=androidx.compose.ui.graphics.Color(
        com.blockcolc.preview.world.VisitorLight.colour(peer) or 0xff000000.toInt())
    val palette=MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current)
    val frame=palette.onSurface
    val wall=palette.surfaceContainerHigh
    val light=if(lit)androidx.compose.ui.graphics.Color(0xffffbd41) else palette.onSurfaceVariant
    Canvas(Modifier.size(22.dp)) {
        val unit=kotlin.math.floor(size.minDimension/12f)
        val o=(size.minDimension-12*unit)*.5f
        fun block(x:Int,y:Int,w:Int,h:Int,color:androidx.compose.ui.graphics.Color)=drawRect(
            color, Offset(o+unit*x,o+unit*y),androidx.compose.ui.geometry.Size(unit*w,unit*h))
        block(1,5,10,7,frame)
        block(2,6,8,5,wall)
        block(5,7,2,4,frame)
        for(x in listOf(2,8)) block(x,7,2,2,light)
        for(row in 0..4) block(4-row,row+1,row*2+4,1,roof)
        block(0,5,12,1,frame)
        if(lit) {
            block(1,0,1,2,light)
            block(10,1,1,1,light)
        }
    }
}

private data class FriendRowBounds(val top:Float,val height:Int){
    val center get()=top+height/2f
    val bottom get()=top+height
}

private class FriendDrag(val id:String,val order:List<String>,val rows:Map<String,FriendRowBounds>){
    val from=order.indexOf(id)
    private val row=rows.getValue(id)
    private val gap=(rows.getValue(order[1]).top-rows.getValue(order[0]).bottom).coerceAtLeast(0f)
    fun target(offset:Float):Int{
        val center=row.center+offset
        val index=if(offset>0)order.indices.lastOrNull{it>from&&rows.getValue(order[it]).center<=center}
            else order.indices.firstOrNull{it<from&&rows.getValue(order[it]).center>=center}
        return index?:from
    }
    fun offset(index:Int,target:Int):Float{
        val step=row.height+gap
        return when {
            target>from&&index in from+1..target -> -step
            target<from&&index in target until from -> step
            else -> 0f
        }
    }
    fun landing(target:Int):Float{
        val destination=rows.getValue(order[target])
        return if(target>from)destination.bottom-row.bottom else destination.top-row.top
    }
    fun orderAt(target:Int)=order.toMutableList().apply{add(target,removeAt(from))}
}

@Composable internal fun NativeOrderedFriendList(
    accountId:String,view:CloudView,onOrder:(List<String>)->Unit,
    card:@Composable (JSONObject,Modifier,Boolean)->Unit,
){
    val reduced=LocalNativeUi.current.reduceMotion
    var previewOrder by remember(accountId){mutableStateOf<List<String>?>(null)}
    var drag by remember(accountId){mutableStateOf<FriendDrag?>(null)}
    var landing by remember(accountId){mutableStateOf(false)}
    var target by remember(accountId){mutableIntStateOf(0)}
    val rowBounds=remember(accountId){mutableMapOf<String,FriendRowBounds>()}
    val accepted=view.orderedFriends(drag?.order?:previewOrder?:view.friendOrder)
    val ids=accepted.map{it.getString("id")}
    val latestIds by rememberUpdatedState(ids)
    val dragOffset=remember(accountId){mutableFloatStateOf(0f)}
    val scope=rememberCoroutineScope()
    val moveUp=cloudText("上移","Move up")
    val moveDown=cloudText("下移","Move down")
    val saveOrder by rememberUpdatedState(onOrder)
    LaunchedEffect(view.friendOrder){
        if(previewOrder==view.friendOrder)previewOrder=null
    }

    fun start(id:String):FriendDrag?{
        val order=latestIds
        if(drag!=null||order.size<2||id !in order||order.any{it !in rowBounds})return null
        return FriendDrag(id,order,rowBounds.toMap()).also{
            dragOffset.floatValue=0f
            target=it.from
            drag=it
        }
    }

    fun land(to:Int){
        val held=drag?:return
        if(landing)return
        landing=true
        target=to
        if(to!=held.from){
            val next=held.orderAt(to)
            previewOrder=next
            saveOrder(next)
        }
        scope.launch{
            val motion=Animatable(dragOffset.floatValue)
            motion.animateTo(held.landing(to),tween(if(reduced)0 else 250,easing=FastOutSlowInEasing)){
                dragOffset.floatValue=value
            }
            drag=null
            landing=false
        }
    }

    fun move(id:String,to:Int):Boolean{
        val order=latestIds
        if(to !in order.indices||order.getOrNull(to)==id||start(id)==null)return false
        land(to)
        return true
    }

    for((index,friend) in accepted.withIndex())key(accountId,friend.getString("id")){
        val id=friend.getString("id")
        val held=drag
        val currentIndex=held?.order?.indexOf(id)?:index
        val offset=key(held){
            animateFloatAsState(held?.offset(currentIndex,target)?:0f,
                tween(if(reduced)0 else 190,easing=FastOutSlowInEasing),label="friend-row-move")
        }
        val pickup=animateFloatAsState(if(held?.id==id&&!landing&&!reduced)1.014f else 1f,
            tween(if(reduced)0 else 150,easing=FastOutSlowInEasing),label="friend-row-pickup")
        val reorder=if(ids.size<2)Modifier else Modifier
            .onGloballyPositioned{coordinates->
                rowBounds[id]=FriendRowBounds(coordinates.positionInRoot().y,coordinates.size.height)
            }
            .pointerInput(accountId,id){
                detectDragGesturesAfterLongPress(
                    onDragStart={start(id)},
                    onDragEnd={if(drag?.id==id)land(target)},
                    onDragCancel={drag?.takeIf{it.id==id}?.let{land(it.from)}},
                ){change,amount->
                    val current=drag
                    if(current!=null&&current.id==id&&!landing){
                        change.consume()
                        dragOffset.floatValue+=amount.y
                        target=current.target(dragOffset.floatValue)
                    }
                }
            }.zIndex(if(held?.id==id)1f else 0f)
            .graphicsLayer{
                translationY=if(held?.id==id)dragOffset.floatValue else offset.value
                scaleX=pickup.value
                scaleY=pickup.value
            }
            .semantics{
                customActions=buildList{
                    if(index>0)add(CustomAccessibilityAction(moveUp){move(id,index-1)})
                    if(index<ids.lastIndex)add(CustomAccessibilityAction(moveDown){move(id,index+1)})
                }
            }
        card(friend,reorder,held?.id==id)
    }
}

/** Invite codes are 18 hexadecimal characters. Pasted text may contain
 * spaces, dashes, lower case or surrounding words. */
internal fun normalizeFriendCode(raw:String):String=raw.filterNot{it.isWhitespace()||it=='-'||it=='·'}.uppercase()
internal fun isFriendCode(code:String)=code.length==18&&code.all{it in '0'..'9'||it in 'A'..'F'}
private val friendCodeToken=Regex("(?<![A-Za-z0-9])(?:[0-9A-Fa-f]{18}|[0-9A-Fa-f]{6}(?:[ \\t·-]+[0-9A-Fa-f]{6})+)(?![A-Za-z0-9])")
internal fun pastedFriendCode(raw:String):String?=friendCodeToken.findAll(raw)
    .map{normalizeFriendCode(it.value)}.filter(::isFriendCode).distinct().singleOrNull()
internal fun groupedFriendCode(code:String)=code.chunked(6).joinToString(" ")

@Composable internal fun NativeCopyFriendCode(code:String){
    val clipboard=LocalClipboardManager.current
    var receipt by remember(code){mutableIntStateOf(0)}
    LaunchedEffect(code,receipt){if(receipt>0){delay(1100);receipt=0}}
    val copied=cloudText("已复制","Copied")
    NativeIconAction(cloudText("复制好友码","Copy friend code"),if(receipt>0)"check"else"copy",{
        clipboard.setText(AnnotatedString(code))
        receipt++
    },Modifier.semantics{if(receipt>0){stateDescription=copied;liveRegion=LiveRegionMode.Polite}},enabled=code.isNotBlank())
}

@Composable internal fun NativeFriendsPanel(controller:NativeCloudController,view:CloudView,onRemove:(String)->Unit){
    val accountId=checkNotNull(view.account).getString("id")
    var now by remember(accountId){mutableLongStateOf(controller.focusNow() ?: System.currentTimeMillis())}
    LaunchedEffect(accountId){
        while(true){
            controller.refreshFriends()
            now=controller.focusNow() ?: System.currentTimeMillis()
            delay(10_000)
        }
    }
    val library = LocalVisitLibrary.current
    NativeFriendDirectory(
        view = view, now = now,
        loadThumbnail = { peer -> controller.community.visit(accountId,peer,library) },
        loadHistory = { peer -> controller.friendHistory(accountId,peer) },
        grantThumbnail = { peer,allowed -> controller.community.configureVillage(accountId,peer,allowed).visit },
        onOrder = { controller.saveFriendOrder(accountId,it) },
        onHouses = { controller.setShowFriendHouses(accountId,it) },
        onSharing = controller::sharing, onRemove = onRemove, refresh = controller::refreshFriends,
        invitations = { NativeFriendInvitations(controller, view) },
        privacy = { NativeFriendPrivacy(controller, view) },
    )
}

private enum class FriendsTab { ALL, FOCUS, INVITATIONS, SETTINGS }

/** Entry from a world marker opens this same card, without moving the camera
 * or asking the user to find the name again in a long list. */
@Composable internal fun NativeFriendDirectory(
    view: CloudView,
    loadThumbnail: suspend (String) -> com.blockcolc.presentation.SettlementHistory,
    loadHistory: suspend (String) -> JSONObject,
    grantThumbnail: suspend (String, Boolean) -> Boolean,
    now: Long,
    onOrder: (List<String>) -> Unit,
    onHouses: (Boolean) -> Unit,
    onSharing: (String, JSONObject?) -> Unit,
    onRemove: (String) -> Unit,
    refresh: () -> Unit,
    invitations: @Composable () -> Unit,
    privacy: @Composable () -> Unit,
) {
    val account = checkNotNull(view.account)
    val accountId = account.getString("id")
    val requested = LocalFriendTarget.current
    var selected by rememberSaveable(accountId, requested) { mutableStateOf(requested) }
    var tab by rememberSaveable(accountId) { mutableStateOf(FriendsTab.ALL) }
    val accepted = remember(view.friends, view.friendOrder) { view.orderedFriends() }
    val online = view.friendsError == null && view.error != "UNAUTHORIZED"
    // Retain at most 16 small bitmaps while switching tabs in this sheet.
    // A new account, a failed summary or a revoked grant drops the old image.
    val previews = remember(accountId) { android.util.LruCache<String, VillagePreview>(16) }
    val readers = remember(accepted, online) {
        if (!online) emptySet() else accepted.mapNotNull { row ->
            row.optString("id").takeIf {
                !row.optBoolean("readOnly") && row.optJSONObject("village")?.opt("canVisit") == true
            }
        }.toSet()
    }
    SideEffect { for (peer in previews.snapshot().keys) if (peer !in readers) previews.remove(peer) }
    val focusing = remember(accepted, now, online) {
        if (!online) emptyList() else accepted.filter { friendLiveStatus(it, now).focusing }
    }
    val incoming = view.friends.count { it.optString("status") == "pending" && it.optBoolean("incoming") }
    val friend = accepted.firstOrNull { it.optString("id") == selected }
    @Composable fun card(item: JSONObject, modifier: Modifier, dragging: Boolean, expanded: Boolean = false) {
        val peer = item.getString("id")
        val permit = item.optJSONObject("village")?.takeUnless { item.optBoolean("readOnly") }
            ?.let { com.blockcolc.preview.VillagePermit.read(it) }
        NativeFriendCard(
            friend=item,
            defaultSharing=account.optJSONObject("sharing") ?: JSONObject(),
            enabled=!view.busy && online,
            fetchHistory={loadHistory(peer)},
            changeSharing={onSharing(peer,it)},
            remove={onRemove(peer)},
            modifier=modifier, dragging=dragging, initiallyExpanded=expanded, online=online,
            thumbnail = if (online && permit?.canVisit == true) {
                { NativeVillageThumbnail(accountId,peer,previews,now) { loadThumbnail(peer) } }
            } else null,
            villageActions = { if (permit != null) NativeVillageAccess(accountId,peer,permit,online,grantThumbnail) },
        )
    }

    if (!online) {
        FormalTextAction(cloudText("刷新失败，重试","Refresh failed · Retry"), "reset", refresh)
    }
    if (friend != null) {
        key(accountId,selected) { card(friend, Modifier, false, expanded = true) }
        FormalTextAction(cloudText("全部好友","All friends"), "friends", { selected=null; tab=FriendsTab.ALL })
        return
    }
    val total = accepted.size
    val live = focusing.size
    val inviteLabel = if (incoming > 0) cloudText("邀请 $incoming","Invites $incoming") else cloudText("邀请","Invites")
    NativeSegments(listOf(
        FriendsTab.ALL to cloudText("全部 $total", "All $total"),
        FriendsTab.FOCUS to cloudText("专注中 $live","Focus $live"),
        FriendsTab.INVITATIONS to inviteLabel,
        FriendsTab.SETTINGS to cloudText("设置","Settings"),
    ), tab, { tab=it })
    Spacer(Modifier.height(8.dp))
    when(tab) {
        FriendsTab.SETTINGS -> {
            NativeSheetCard(padding=PaddingValues(horizontal=14.dp,vertical=4.dp),contentSpacing=0.dp){
                NativeToggle(cloudText("显示世界内好友","Show friends in world"),
                    value=view.showFriendHouses,
                    trailing={
                        NativeInfoAction(
                            cloudText("显示世界内好友","Show friends in world"),
                            cloudText("大世界显示好友小屋，单体显示伴学灯；仅影响本机展示，好友分享权限不变。","Shows friend cottages in settlements and gallery study lamps in single-building mode on this device only. Sharing permissions stay unchanged."),
                        )
                    },
                    onChange=onHouses)
            }
            NativeSection(cloudText("默认分享","Default sharing")) {
                NativeSheetCard(padding=PaddingValues(horizontal=14.dp,vertical=10.dp),contentSpacing=4.dp){
                    privacy()
                }
            }
        }
        FriendsTab.INVITATIONS -> invitations()
        FriendsTab.ALL -> {
            if(accepted.isEmpty()){
                NativeEmptyStatePlate(
                    motif=NativeEmptyMotif.FRIENDS_BRIDGE,
                    title=if(online)cloudText("还没有好友","No friends yet")else cloudText("好友暂不可用","Friends are unavailable"),
                    caption=if (online) cloudText("交换 18 位好友码后，可在这里看彼此的专注节奏。",
                        "Share an 18-character code to follow each other's focus pace.") else null,
                    compact=true,
                )
                NativeAction(cloudText("添加好友","Add friend"),{tab=FriendsTab.INVITATIONS},
                    Modifier.fillMaxWidth(),enabled=online,icon="plus")
            } else NativeOrderedFriendList(accountId,view,onOrder){ item,modifier,dragging ->
                card(item, modifier, dragging)
            }
        }
        FriendsTab.FOCUS -> {
            if(focusing.isEmpty()) NativeEmptyStatePlate(
                motif=NativeEmptyMotif.FRIENDS_BRIDGE,
                title=if(online)cloudText("此刻没人专注","No one is focusing right now")else cloudText("好友暂不可用","Friends are unavailable"),
                compact=true,
            )
            for(item in focusing) key(accountId,item.getString("id")) { card(item, Modifier, false) }
        }
    }
}

@Composable private fun NativeFriendInvitations(controller:NativeCloudController,view:CloudView){
    val account=checkNotNull(view.account)
    val accountId=account.getString("id")
    val pending=view.friends.filter{it.optString("status")=="pending"}
    val clipboard=LocalClipboardManager.current
    val context=androidx.compose.ui.platform.LocalContext.current
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    var invite by rememberSaveable(accountId){mutableStateOf("")}
    var pasteFailed by remember(accountId){mutableStateOf(false)}
    if(pending.isNotEmpty()){
        NativeSection(cloudText("好友申请","Friend requests")){
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                for(friend in pending){
                    val incoming=friend.optBoolean("incoming")
                    val colors=MaterialTheme.colorScheme
                    NativeSheetCard(
                        accentBorder=incoming,
                        padding=PaddingValues(horizontal=14.dp,vertical=12.dp),
                        contentSpacing=8.dp,
                    ){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Text(friend.optString("name"),Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Box(
                                Modifier
                                    .background((if(incoming)colors.primary else colors.onSurfaceVariant).copy(alpha=0.10f))
                                    .border(1.dp,(if(incoming)colors.primary else colors.outlineVariant).copy(alpha=0.45f))
                                    .padding(horizontal=7.dp,vertical=2.dp),
                            ){
                                Text(
                                    if(incoming)cloudText("收到邀请","Incoming")else cloudText("等待对方接受","Waiting for acceptance"),
                                    style=MaterialTheme.typography.labelSmall,
                                    color=if(incoming)colors.primary else colors.onSurfaceVariant,
                                )
                            }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            val id=friend.getString("id")
                            if(incoming)NativeAction(cloudText("接受邀请","Accept invite"),{controller.respond(id,"accept")},
                                Modifier.weight(1f),enabled=!view.busy)
                            NativeAction(if(incoming)cloudText("拒绝","Decline")else cloudText("撤回","Withdraw"),
                                {controller.respond(id,"remove")},Modifier.weight(1f),enabled=!view.busy,primary=false,icon="close")
                        }
                    }
                }
            }
        }
    }

    NativeSection(cloudText("添加好友","Add friend")){
        val colors=MaterialTheme.colorScheme
        val code=account.optString("friendCode")
        if(code.isNotBlank()){
            NativeSheetCard(
                modifier=Modifier.padding(bottom=10.dp),
                accentBorder=true,
                padding=PaddingValues(horizontal=14.dp,vertical=12.dp),
                contentSpacing=6.dp,
            ){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(cloudText("我的好友码","My friend code"),style=MaterialTheme.typography.labelSmall,color=colors.primary)
                        Text(groupedFriendCode(code),style=MaterialTheme.typography.titleMedium,color=colors.onBackground)
                    }
                    NativeCopyFriendCode(code)
                    NativeIconAction(cloudText("分享好友码","Share friend code"),"export",{shareFriendCode(context,code)})
                }
            }
        }
        val normalized=normalizeFriendCode(invite)
        val canSend=!view.busy&&!pasteFailed&&isFriendCode(normalized)
        fun send(){
            if(!canSend)return
            controller.invite(normalized)
            invite=""
            focus.clearFocus()
            keyboard?.hide()
        }
        NativeSheetCard(padding=PaddingValues(horizontal=14.dp,vertical=10.dp),contentSpacing=8.dp){
            FriendCodeField(cloudText("添加好友码","Add friend code"),invite,normalized.length,{if(it.length<=64){invite=it;pasteFailed=false}},{ send() }){
                val pasted=clipboard.getText()?.text?.let(::pastedFriendCode)
                pasteFailed=pasted==null
                if(pasted!=null)invite=pasted
            }
            if(pasteFailed)Text(cloudText("请复制一个完整的好友码。","Copy one complete friend code."),
                style=MaterialTheme.typography.bodySmall,color=colors.error)
            NativeAction(cloudText("发送邀请","Send invite"),{ send() },Modifier.fillMaxWidth(),enabled=canSend,primary=true,icon="plus")
        }
    }
}

@Composable internal fun NativeMinimalFriends(
    view: CloudView,
    visible: Boolean,
    fetchHistory: suspend (account: String, friend: String) -> JSONObject,
    refresh: () -> Unit,
) {
    val account=view.account?.optString("id")
    LaunchedEffect(account,visible){
        if(visible&&account!=null)while(true){
            refresh()
            delay(10_000)
        }
    }
    val unavailable = view.friendsError != null || view.error == "UNAUTHORIZED"
    val friends = remember(view.friends, view.friendOrder, unavailable) {
        if (unavailable) emptyList() else view.orderedFriends()
    }
    val divider=LocalContentColor.current.copy(alpha=.18f)
    Column(Modifier.fillMaxSize().testTag("minimal-friends")){
        NativeMinimalPanelLabel(cloudText("好友","Friends"),"friends")
        if(friends.isEmpty()){
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                NativeEmptyStatePlate(
                    motif=NativeEmptyMotif.FRIENDS_BRIDGE,
                    title=if(unavailable)cloudText("好友暂不可用","Friends are unavailable")else cloudText("还没有好友","No friends yet"),
                    compact=true, onGlass=true,
                )
                if(unavailable) FormalTextAction(cloudText("刷新失败，重试","Refresh failed · Retry"),"reset",refresh)
            }
        }else Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())){
            for ((index, friend) in friends.withIndex()) key(account, friend.getString("id")) {
                if (index > 0) HorizontalDivider(color = divider)
                NativeMinimalFriendRow(friend, account, visible, fetchHistory)
            }
        }
    }
}

/** Account-wire boundary. The glass page only gets an authorized, renderable
 * row for this snapshot, never a cloud record or a history request. */
internal class GlassFriends(
    val state: GlassFriendState,
    private val view: CloudView,
    private val fetchHistory: suspend (String, String) -> JSONObject,
) {
    val account = view.account?.takeIf { it.optBoolean("friendsEnabled") }?.optString("id")

    fun peer(id: String): JSONObject? {
        if (account.isNullOrBlank() || id.isBlank() || view.friendsError != null || view.error == "UNAUTHORIZED") return null
        return view.friends.firstOrNull {
            it.optString("id") == id && it.optString("status") == "accepted"
        }?.forMinimalFriend()
    }

    fun detail(id: String, showHeader: Boolean = true): (@Composable () -> Unit)? {
        if (account.isNullOrBlank() || id.isBlank() || view.friendsError != null || view.error == "UNAUTHORIZED") return null
        val peer = view.friends.firstOrNull {
            it.optString("id") == id && it.optString("status") == "accepted"
        } ?: return null
        val content: @Composable () -> Unit = {
            NativeMinimalFriendRow(peer, account, true, fetchHistory, detail = true, showHeader = showHeader)
        }
        return content
    }
}

/** Per-field grants are independent. An older payload can arrive alongside
 * a new policy; never infer a time/task grant from an illuminated window.
 * Legacy and external summaries without a policy are projected server-side. */
internal fun JSONObject.forMinimalFriend(): JSONObject {
    val grants = optJSONObject("visible") ?: return this
    val summary = JSONObject()
    fun take(vararg fields: String) {
        for (field in fields) if (has(field)) summary.put(field, get(field))
    }
    take("id", "name", "status", "readOnly", "visible")
    if (grants.optBoolean("status")) take("focusing", "state", "focusState", "source")
    if (grants.optBoolean("name")) take("currentName")
    if (grants.optBoolean("time")) take("startedAt", "endsAt", "waitingForEnd", "estimated", "updatedAt")
    if (grants.optBoolean("daily")) take("historyRevision", "todayActualFocusMs")
    if (grants.optBoolean("status") || grants.optBoolean("name") || grants.optBoolean("time")) {
        take("stale", "statusExpiresAt")
    }
    return summary
}

@Composable private fun NativeMinimalFriendRow(
    source: JSONObject,
    account: String?,
    visible: Boolean,
    fetchHistory: suspend (String, String) -> JSONObject,
    detail: Boolean = false,
    showHeader: Boolean = true,
) {
    val friend = remember(source) { source.forMinimalFriend() }
    val id = friend.getString("id")
    val revision = friend.opt("historyRevision") as? String
    val includesToday = revision != null && friend.has("todayActualFocusMs")
    var showToday by rememberSaveable { mutableStateOf(false) }
    var prefetchedToday by remember(revision) { mutableStateOf<Result<Long?>?>(null) }
    var retry by remember(revision) { mutableIntStateOf(0) }
    val request by rememberUpdatedState(fetchHistory)

    LaunchedEffect(visible, revision, includesToday, retry) {
        if (!visible || account == null || revision == null || includesToday || prefetchedToday?.isSuccess == true) return@LaunchedEffect
        prefetchedToday = null
        prefetchedToday = try {
            val response = request(account, id)
            Result.success(withContext(Dispatchers.Default) { parseFriendToday(response) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Result.failure(failed)
        }
    }
    val today = if (includesToday) Result.success(friend.optLong("todayActualFocusMs", -1L).takeIf { it >= 0L })
        else prefetchedToday

    val live = rememberFriendLiveStatus(friend)
    val status = friendStatus(friend, live)
    val period = friendPeriod(friend, live)
    val lines = if (status != null && period != null) 2 else 1
    val readOnly = friend.optBoolean("readOnly")
    val interaction = remember { MutableInteractionSource() }
    val action = if (showToday) cloudText("查看实时状态", "Show live status") else cloudText("查看今日专注", "Show today's focus")

    if (detail) {
        val type = MaterialTheme.typography
        val active = live.focusing
        val task = active && !(friend.opt("currentName") as? String).isNullOrBlank()
        val summary = when {
            task && status != null -> cloudText("专注中 · $status", "Focusing · $status")
            status != null -> status
            else -> cloudText("好友未共享专注状态", "Focus status isn't shared")
        }
        Column(Modifier.fillMaxWidth().padding(vertical = if (showHeader) 8.dp else 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showHeader) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (friend.villagePeer() != null) FriendHouse(id, active)
                    else PixelGlyph("friends", Modifier.size(20.dp), LocalContentColor.current)
                    Text(friend.optString("name"), style = type.titleLarge)
                }
                Text(summary, style = type.bodyLarge)
            } else if (task && status != null) {
                Text(summary, style = type.bodyMedium)
            }
            if (period != null) Text(period, style = type.bodyMedium)
            if (showHeader || period != null || (task && status != null)) {
                HorizontalDivider(color = LocalContentColor.current.copy(alpha = .18f))
            }
            Text(minimalFriendTodayLabel(revision, readOnly, today), style = type.bodyMedium)
            if (today?.isFailure == true && (today.exceptionOrNull() as? CloudFailure)?.code != "HISTORY_UNAVAILABLE") {
                FormalTextAction(cloudText("重试", "Retry"), "reset", { retry++ })
            }
        }
        return
    }
    val dotPalette = MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current)
    Row(
        Modifier.fillMaxWidth().clickable(
            interactionSource = interaction, indication = null, onClickLabel = action, role = Role.Button,
        ) {
            showToday = !showToday
            if (showToday && !includesToday && prefetchedToday?.isFailure == true) retry++
        }.nativePressMotion(interaction).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(7.dp).background(if (live.focusing) dotPalette.primary else dotPalette.onSurfaceVariant.copy(alpha = 0.45f)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(friend.optString("name"), style = MaterialTheme.typography.bodyMedium)
            val details: @Composable (Boolean) -> Unit = { total ->
                val detail = if (total) minimalFriendTodayLabel(revision, readOnly, today)
                    else listOfNotNull(status, period).joinToString("\n")
                        .ifEmpty { cloudText("好友未共享专注状态", "Focus status isn't shared") }
                Text(detail, style = MaterialTheme.typography.bodySmall, minLines = lines)
            }
            if (LocalNativeUi.current.reduceMotion) details(showToday)
            else AnimatedContent(
                targetState = showToday,
                modifier = Modifier.clipToBounds(),
                contentAlignment = Alignment.TopStart,
                transitionSpec = {
                    val direction = if (targetState) 1 else -1
                    (fadeIn(tween(210, delayMillis = 35)) +
                        slideInVertically(tween(245, easing = FastOutSlowInEasing)) { direction * it / 4 })
                        .togetherWith(fadeOut(tween(125)) +
                            slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -direction * it / 4 })
                },
                label = "friend-summary",
                content = { total -> details(total) },
            )
        }
    }
}

private fun parseFriendToday(data: JSONObject): Long? {
    val today = data.getString("today")
    val days = data.getJSONArray("days")
    for (index in 0 until days.length()) {
        val row = days.optJSONObject(index) ?: continue
        if (row.optString("date") == today) {
            row.optLong("actualFocusMs", -1L).takeIf { it >= 0L }?.let { return it }
        }
    }
    return 0L.takeIf { data.optBoolean("complete") }
}

@Composable private fun minimalFriendTodayLabel(revision: String?, readOnly: Boolean, today: Result<Long?>?): String {
    val duration = today?.getOrNull()
    val sharingRevoked = (today?.exceptionOrNull() as? CloudFailure)?.code == "HISTORY_UNAVAILABLE"
    return when {
        !readOnly && (revision == null || sharingRevoked) -> cloudText("好友未共享专注时长", "Focus time isn't shared")
        revision == null || today?.isFailure == true -> cloudText("今日时长暂不可用", "Today's focus time is unavailable")
        today == null -> cloudText("正在读取今日时长…", "Loading today's focus…")
        duration == null -> cloudText("今日时长暂无数据", "No focus time for today")
        else -> {
            val formatted = formatDuration(duration)
            cloudText("今日专注 · $formatted", "Today's focus · $formatted")
        }
    }
}

@Composable internal fun NativeFriendCard(
    friend:JSONObject,
    defaultSharing:JSONObject,
    enabled:Boolean,
    fetchHistory:suspend ()->JSONObject,
    changeSharing:(JSONObject?)->Unit,
    remove:()->Unit,
    modifier:Modifier=Modifier,
    dragging:Boolean=false,
    initiallyExpanded:Boolean=false,
    online:Boolean=true,
    thumbnail:(@Composable ()->Unit)?=null,
    villageActions:@Composable ()->Unit={},
){
    val name=friend.optString("name")
    val readOnly=friend.optBoolean("readOnly")
    val revision=if(online)friend.opt("historyRevision") as? String else null
    var expanded by rememberSaveable{mutableStateOf(initiallyExpanded)}
    var sharingOpen by rememberSaveable{mutableStateOf(false)}
    var history by remember{mutableStateOf<FriendCalendar?>(null)}
    var fetchedRevision by remember{mutableStateOf<String?>(null)}
    var error by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    val requestHistory by rememberUpdatedState(fetchHistory)
    LaunchedEffect(revision,expanded,retry){
        if(revision==null){history=null;fetchedRevision=null;error=false;return@LaunchedEffect}
        if(!expanded||fetchedRevision==revision)return@LaunchedEffect
        error=false
        try{
            val response=requestHistory()
            history=withContext(Dispatchers.Default){parseFriendCalendar(response)}
            fetchedRevision=revision
        }catch(cancelled:CancellationException){
            throw cancelled
        }catch(failed:Exception){
            if((failed as? CloudFailure)?.code in setOf("HISTORY_UNAVAILABLE","FRIEND_NOT_FOUND","UNAUTHORIZED"))history=null
            error=true
        }
    }

    val live=rememberFriendLiveStatus(friend)
    val colors=MaterialTheme.colorScheme
    val status=if(online)friendStatus(friend,live)else cloudText("等待同步","Waiting for sync")
    val time=if(online)friendPeriod(friend,live)else null
    val active=online && live.focusing
    val hasTask=active && !(friend.opt("currentName") as? String).isNullOrBlank()
    val today=if(revision==null)null else friend.optLong("todayActualFocusMs",-1).takeIf{it>=0}
    val largeType=androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    val summary=when {
        hasTask && largeType -> cloudText("专注中","Focusing") + "\n" + status
        hasTask -> cloudText("专注中 · $status","Focusing · $status")
        status!=null -> status
        else -> null
    }
    val duration=today?.takeUnless { expanded }?.let { val d=formatDuration(it);cloudText("今日 $d","Today $d") }
    val description=listOfNotNull(summary,time,duration).joinToString("\n").ifEmpty{null}
    val dark=colors.background.luminance()<.5f
    val cardBg=when{
        dragging->colors.surfaceVariant
        active->colors.primary.copy(alpha=if(dark)0.10f else 0.05f)
        else->if(dark)colors.surfaceContainer.copy(alpha=0.78f)else colors.background.copy(alpha=0.84f)
    }
    val cardBorder=when{
        dragging->colors.primary
        active->colors.primary.copy(alpha=0.48f)
        else->colors.outlineVariant
    }
    Box(modifier.fillMaxWidth().padding(bottom=10.dp)){
        Column(
            Modifier
                .fillMaxWidth()
                .background(cardBg)
                .border(1.dp,cardBorder)
                .drawWithContent{
                    drawContent()
                    if(active||dragging){
                        drawRect(colors.primary,Offset.Zero,Size(3.dp.toPx(),size.height))
                    }
                }
                .padding(horizontal=12.dp,vertical=2.dp),
        ){
            NativeDisclosure(name,description,expanded,{expanded=it},
                titleStyle=MaterialTheme.typography.titleMedium,
                descriptionStyle=MaterialTheme.typography.bodySmall.copy(color=if(active)colors.primary else colors.onSurfaceVariant),
                rowHeight=if(thumbnail==null)58.dp else if(largeType)68.dp else 82.dp,
                rowPadding=if(thumbnail==null)8.dp else 10.dp,indicatorSize=16.dp,
                trailing=thumbnail,
                leading={
                    val peer=friend.villagePeer()
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(if(active)colors.primary.copy(alpha=if(dark)0.18f else 0.10f)else colors.surfaceContainerLow)
                            .border(1.dp,if(active)colors.primary.copy(alpha=0.50f)else colors.outlineVariant),
                        contentAlignment=Alignment.Center,
                    ){
                        if(peer!=null) FriendHouse(peer,active)
                        else PixelGlyph("friends",Modifier.size(20.dp),colors.onSurfaceVariant)
                    }
                }){
                Column(Modifier.fillMaxWidth().padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(revision!=null){
                        NativeSeparator()
                        if(error){
                            NativeSheetCallout(cloudText("暂时无法读取专注统计","Focus history is unavailable"),icon="info",danger=true)
                            NativeAction(cloudText("重试","Retry"),{retry++},Modifier.fillMaxWidth(),primary=false,icon="reset")
                        }else{
                            val data=history
                            if(data==null)Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.Center){NativeBusy(Modifier.size(18.dp))}
                            else NativeFriendHistory(data)
                        }
                    }
                    if(readOnly){
                        NativeSheetCallout(cloudText("Mutsumi Focus · 公开只读数据","Mutsumi Focus · public, read-only"),icon="cloud")
                    } else {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(if(dark)colors.background.copy(alpha=0.35f)else colors.surfaceContainerLow.copy(alpha=0.7f))
                                .border(1.dp,colors.outlineVariant.copy(alpha=0.8f))
                                .padding(horizontal=10.dp),
                        ){
                            NativeDisclosure(cloudText("对该好友可见","Visible to this friend"),expanded=sharingOpen,
                                onExpandedChange={sharingOpen=it},rowHeight=44.dp){
                                villageActions()
                                CloudSharing(friend.optJSONObject("sharing")?:defaultSharing,enabled,onChange=changeSharing)
                                NativeAction(cloudText("使用默认设置","Use defaults"),{changeSharing(null)},Modifier.fillMaxWidth().padding(bottom=8.dp),enabled=enabled,primary=false)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        CompositionLocalProvider(LocalContentColor provides colors.error){
                            FormalTextAction(cloudText("移除好友","Remove friend"),"close",remove,enabled=enabled)
                        }
                    }
                }
            }
        }
    }
}

internal data class FriendLiveStatus(val stale: Boolean, val idle: Boolean, val focusing: Boolean, val estimatedMs: Long?)

private fun JSONObject.instant(key: String): Instant? =
    (opt(key) as? String)?.let { runCatching { Instant.parse(it) }.getOrNull() }

internal fun friendLiveStatus(friend: JSONObject, now: Long): FriendLiveStatus {
    val estimated = friend.optBoolean("estimated")
    val start = friend.instant("startedAt")?.toEpochMilli()
    val end = friend.instant("endsAt")?.toEpochMilli()
    val expiry = friend.instant("statusExpiresAt")?.toEpochMilli() ?: if (estimated) {
        end ?: friend.instant("updatedAt")?.toEpochMilli()?.let { it + 3 * 60 * 60_000L + 90_000 }
    } else null
    val rest = friend.optString("state") == "rest"
    val paused = friend.optString("focusState") == "paused"
    val idle = friend.opt("focusing") == false && !rest && !paused
    val stale = friend.optBoolean("stale") || (!idle && expiry != null && now >= expiry)
    val focusing = !stale && !rest && !paused && friend.optBoolean("focusing")
    val elapsed = if (focusing && estimated && start != null) (minOf(now, end ?: now) - start).coerceAtLeast(0) else null
    return FriendLiveStatus(stale, idle, focusing, elapsed)
}

@Composable internal fun rememberFriendLiveStatus(friend: JSONObject): FriendLiveStatus {
    fun now() = NativeCloudController.peek()?.focusNow() ?: System.currentTimeMillis()
    val ticks = !friend.optBoolean("stale") && (friend.optBoolean("estimated") || friend.has("statusExpiresAt"))
    var current by remember(friend) { mutableLongStateOf(now()) }
    LaunchedEffect(friend,ticks) {
        if (ticks) while (!friendLiveStatus(friend,current).stale) {
            delay(10_000)
            current = now()
        }
    }
    return friendLiveStatus(friend, current)
}

@Composable internal fun friendStatus(friend:JSONObject,live:FriendLiveStatus):String?{
    if(live.stale)return if(friend.optBoolean("readOnly"))cloudText("实时状态暂不可用","Live status unavailable")
        else cloudText("等待同步","Waiting for sync")
    val task=(friend.opt("currentName") as? String)?.takeIf{it.isNotBlank()}
    val status = when{
        friend.optString("state")=="rest"->listOfNotNull(task,cloudText("休息中","Resting")).distinct().joinToString(" · ")
        friend.optString("focusState")=="paused"->listOfNotNull(task,cloudText("已暂停","Paused")).joinToString(" · ")
        live.idle->cloudText("暂未专注","Not focusing")
        task!=null->task
        live.focusing->cloudText("专注中","Focusing")
        else->null
    }
    val source = friend.optJSONObject("source")
    return if (source?.optString("kind")=="integration")
        listOfNotNull(status,source.optString("name").takeIf(String::isNotBlank)).joinToString(" · ").ifBlank { null }
    else status
}

@Composable private fun friendPeriod(friend:JSONObject,live:FriendLiveStatus):String?{
    if (live.stale || live.idle) return null
    val start=friend.instant("startedAt")
    val end=friend.instant("endsAt")
    if(start==null&&end==null)return null
    if(live.estimatedMs!=null){
        val elapsed=formatDuration(live.estimatedMs)
        return cloudText("预计已持续 $elapsed","Estimated duration $elapsed")
    }
    val zone=ZoneId.systemDefault()
    val today=LocalDate.now(zone)
    val english=LocalNativeUi.current.language=="en"
    val datePattern=cloudText("M月d日 HH:mm","MMM d, HH:mm")
    val dateTime=remember(datePattern,english){
        DateTimeFormatter.ofPattern(datePattern,if(english)Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE)
    }
    val clock=remember{DateTimeFormatter.ofPattern("HH:mm",Locale.ROOT)}
    fun format(value:Instant):String{
        val local=value.atZone(zone)
        return if(local.toLocalDate()==today)clock.format(local)else dateTime.format(local)
    }
    if(start!=null&&end!=null)return "${format(start)} – ${format(end)}"
    if(start!=null&&friend.optBoolean("waitingForEnd"))return "${format(start)} · ${cloudText("等待用户结束","Waiting for manual finish")}"
    return if(start!=null)cloudText("${format(start)} 开始","Started ${format(start)}")
        else cloudText("${format(checkNotNull(end))} 结束","Ends ${format(checkNotNull(end))}")
}

private data class FriendCalendar(
    val today:LocalDate,
    val earliest:LocalDate?,
    val days:Map<LocalDate,Long>,
    val complete:Boolean,
    val total:Long,
    val hasMissing:Boolean,
) {
    val todayDuration: Long? get() = days[today] ?: 0L.takeIf { complete }
}

private fun parseFriendCalendar(data:JSONObject):FriendCalendar{
    val today=LocalDate.parse(data.getString("today"))
    val array=data.getJSONArray("days")
    val days=buildMap{
        for(i in 0 until array.length()){
            val row=array.optJSONObject(i)?:continue
            val date=runCatching{LocalDate.parse(row.optString("date"))}.getOrNull()?:continue
            val duration=row.optLong("actualFocusMs",-1)
            if(date<=today&&duration>=0)put(date,duration)
        }
    }
    val earliest=days.asSequence().filter{it.value>0}.map{it.key}.minOrNull()
    val complete=data.optBoolean("complete")
    val hasMissing=!complete&&earliest!=null&&ChronoUnit.DAYS.between(earliest,today)+1>days.count{it.key>=earliest}
    return FriendCalendar(today,earliest,days,complete,days.values.sum(),hasMissing)
}

@Composable private fun NativeFriendHistory(data:FriendCalendar){
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val context=LocalContext.current
    val english=LocalNativeUi.current.language=="en"
    val today=data.today
    val earliest=data.earliest
    var total by rememberSaveable{mutableStateOf(false)}
    var selectedText by rememberSaveable(today.toString(),earliest?.toString()){mutableStateOf(today.toString())}
    var band by remember(today.toString(),earliest?.toString()){mutableStateOf<Int?>(null)}
    val duration=if(total)data.total else data.todayDuration
    val options=listOf(false to cloudText("今日","Today"),true to cloudText("总计","Total"))
    val summary:@Composable ()->Unit={
        Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
            Text(if(total)cloudText("累计专注","Total focus")else cloudText("今日专注","Today's focus"),
                style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
            Text(duration?.let{formatDuration(it)}?:cloudText("暂不可用","Unavailable"),style=MaterialTheme.typography.titleMedium,color=colors.onBackground)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if(maxWidth<288.dp || LocalDensity.current.fontScale>=1.35f) {
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                summary()
                NativeSegments(options,total,{total=it})
            }
        } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Box(Modifier.weight(1f)){summary()}
            Box(Modifier.width(144.dp)){NativeSegments(options,total,{total=it})}
        }
    }
    if(earliest==null){
        Text(cloudText("暂无专注记录","No focus history"),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        return
    }
    val selectedDate=runCatching{LocalDate.parse(selectedText)}.getOrDefault(today).coerceIn(earliest,today)
    val dayFormat=remember(english){
        DateTimeFormatter.ofPattern(
            if(english)"MMM d · EEE" else "M月d日 · EEE",
            if(english)Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE,
        )
    }
    val selectedDuration=data.days[selectedDate] ?: 0L.takeIf{data.complete}
    val selectedDateLabel=selectedDate.format(dayFormat) + if(selectedDate==today) cloudText(" · 今天"," · Today") else ""
    val selectedDurationLabel=when{
        selectedDuration==null->cloudText("未提供数据","No shared data")
        selectedDuration==0L->cloudText("0 分钟","0 min")
        else->formatDuration(selectedDuration)
    }

    // One shared day already fits cleanly in the selected-day readout card.
    if (earliest == today) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(if(dark)colors.background.copy(alpha=0.35f)else colors.surfaceContainerLow.copy(alpha=0.75f))
                .border(1.dp,colors.outlineVariant)
                .padding(horizontal=10.dp,vertical=8.dp),
        ){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                Text(selectedDateLabel,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                Text(selectedDurationLabel,style=MaterialTheme.typography.labelLarge,color=if((selectedDuration?:0L)>0L)colors.primary else colors.onSurfaceVariant)
            }
        }
        return
    }

    val start=earliest.minusDays((earliest.dayOfWeek.value-1).toLong())
    val count=(ChronoUnit.DAYS.between(start,today)/7+1).toInt()
    val complete=data.complete
    val list=rememberLazyListState(initialFirstVisibleItemIndex=(count-1).coerceAtLeast(0))
    val scope=rememberCoroutineScope()
    val palette=nativeFocusHeatmapColors()
    val title=cloudText("专注热力图","Focus heatmap")
    val ink=colors.onSurface
    val muted=colors.onSurfaceVariant
    val todayMark=colors.primary

    fun selectDay(next:LocalDate,scrollIfNeeded:Boolean=false){
        val clamped=next.coerceIn(earliest,today)
        selectedText=clamped.toString()
        NativeTactileAudio.tick(context,1220f)
        if(scrollIfNeeded){
            val col=(ChronoUnit.DAYS.between(start,clamped)/7).toInt().coerceIn(0,count-1)
            scope.launch{ list.animateScrollToItem(col) }
        }
    }

    // Clickable day-inspection readout plate (aligned with main Statistics heatmap).
    Box(
        Modifier
            .fillMaxWidth()
            .background(if(dark)colors.background.copy(alpha=0.40f)else colors.surfaceContainerLow.copy(alpha=0.80f))
            .border(1.dp,colors.outlineVariant)
            .padding(horizontal=6.dp,vertical=4.dp),
    ){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            NativeIconAction(
                cloudText("前一天","Previous day"),
                "chevron",
                { selectDay(selectedDate.minusDays(1),scrollIfNeeded=true) },
                Modifier.graphicsLayer{rotationZ=90f},
                enabled=selectedDate>earliest,
            )
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(selectedDateLabel,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(
                    selectedDurationLabel,
                    style=MaterialTheme.typography.titleSmall,
                    color=if((selectedDuration?:0L)>0L)colors.primary else colors.onSurfaceVariant,
                    maxLines=1,
                )
            }
            NativeIconAction(
                cloudText("后一天","Next day"),
                "chevron",
                { selectDay(selectedDate.plusDays(1),scrollIfNeeded=true) },
                Modifier.graphicsLayer{rotationZ=-90f},
                enabled=selectedDate<today,
            )
            if(selectedDate!=today){
                FormalTextAction(cloudText("今天","Today"),"",{ selectDay(today,scrollIfNeeded=true) })
            }
        }
    }

    val textMeasurer=rememberTextMeasurer()
    val axisStyle=MaterialTheme.typography.labelSmall.copy(color=muted)
    val weekdayChars=remember(english){
        if(english)listOf("M","T","W","T","F","S","S") else listOf("一","二","三","四","五","六","日")
    }
    val cellSize=12.dp
    val cellPitch=15.dp
    val monthHeader=18.dp
    val gridHeight=monthHeader + cellPitch * 7

    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Column(
            Modifier.padding(top=monthHeader).height(cellPitch*7),
            verticalArrangement=Arrangement.SpaceBetween,
            horizontalAlignment=Alignment.End,
        ){
            for(row in 0..6){
                Box(Modifier.height(cellPitch),contentAlignment=Alignment.CenterEnd){
                    if(row==0||row==2||row==4||row==6){
                        Text(weekdayChars[row],style=MaterialTheme.typography.labelSmall,color=muted)
                    }
                }
            }
        }
        LazyRow(
            Modifier
                .weight(1f)
                .height(gridHeight)
                .semantics{
                    contentDescription=title
                    stateDescription="$selectedDateLabel · $selectedDurationLabel"
                },
            state=list,
            horizontalArrangement=Arrangement.spacedBy(0.dp),
        ){
            items(count){column->
                val colStart=start.plusDays(column*7L)
                val monthMark=remember(colStart,earliest,today,column){
                    val firstDayInCol=(0..6).map{colStart.plusDays(it.toLong())}.firstOrNull{it in earliest..today && it.dayOfMonth==1}
                    val nextColHasNewMonth=column==0 && (7..13).any{
                        val d=colStart.plusDays(it.toLong())
                        d in earliest..today && d.dayOfMonth==1
                    }
                    when{
                        firstDayInCol!=null->firstDayInCol.monthValue
                        column==0 && !nextColHasNewMonth->earliest.monthValue
                        else->null
                    }
                }
                val zhMonthSuffix=cloudText("月","")
                val monthLabel=monthMark?.let{m->
                    if(english)java.time.Month.of(m).getDisplayName(java.time.format.TextStyle.SHORT,Locale.ENGLISH)
                    else "$m$zhMonthSuffix"
                }
                Canvas(
                    Modifier
                        .size(cellPitch,gridHeight)
                        .pointerInput(column,start,earliest,today){
                            val headerPx=monthHeader.toPx()
                            val pitchPx=cellPitch.toPx()
                            detectTapGestures{offset->
                                if(offset.y<headerPx)return@detectTapGestures
                                val row=((offset.y-headerPx)/pitchPx).toInt()
                                if(row !in 0..6)return@detectTapGestures
                                val tapped=start.plusDays(column*7L+row)
                                if(tapped in earliest..today){
                                    selectDay(tapped)
                                }
                            }
                        },
                ){
                    val headerPx=monthHeader.toPx()
                    val pitchPx=cellPitch.toPx()
                    val side=cellSize.toPx()
                    val pad=(pitchPx-side)/2f
                    if(monthLabel!=null){
                        val measured=textMeasurer.measure(monthLabel,axisStyle,softWrap=false,maxLines=1)
                        drawText(measured,topLeft=Offset(pad,0f))
                    }
                    val selStroke=1.5.dp.toPx()
                    val selInset=1.2.dp.toPx()
                    val tickH=1.8.dp.toPx()
                    val tickW=4.dp.toPx()
                    for(row in 0..6){
                        val date=start.plusDays(column*7L+row)
                        if(date<earliest||date>today)continue
                        val dayDuration=data.days[date]
                        val origin=Offset(pad,headerPx+row*pitchPx+pad)
                        if(dayDuration!=null||complete){
                            val actual=heatmapBand(dayDuration?:0L)
                            val alpha=if(band==null||band==actual)1f else 0.18f
                            drawFocusHeatmapCell(palette,actual,origin,side,alpha)
                        }else{
                            val alpha=if(band==null)0.40f else 0.12f
                            drawRect(muted.copy(alpha=alpha),origin,Size(side,side),style=Stroke(0.75.dp.toPx()))
                        }
                        if(date==selectedDate){
                            val edge=side+selInset*2f
                            drawRect(ink,origin-Offset(selInset,selInset),Size(edge,edge),style=Stroke(selStroke))
                        }
                        if(date==today){
                            drawRect(todayMark,Offset(origin.x+(side-tickW)/2f,headerPx+(row+1)*pitchPx-tickH),Size(tickW,tickH))
                        }
                    }
                }
            }
        }
    }
    NativeFocusHeatmapLegend(palette,band,{value->band=if(band==value)null else value})
    Text(
        if(data.hasMissing)cloudText("点击日期查看当日时长 · 虚框日期未提供数据","Tap a day for its duration · Outlined days have no shared data")
        else cloudText("点击任意日期可查看当日专注时长 · $earliest – $today","Tap any day for its focus duration · $earliest – $today"),
        style=MaterialTheme.typography.bodySmall,
        color=colors.onSurfaceVariant,
    )
}

/** Square code entry with its own paste action and an 18-character count. */
@Composable private fun FriendCodeField(label:String,value:String,count:Int,onChange:(String)->Unit,onSend:()->Unit,onPaste:()->Unit){
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
            Text("$count / 18",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().border(1.dp,colors.outline).background(colors.surface),verticalAlignment=Alignment.CenterVertically){
            BasicTextField(value,onChange,Modifier.weight(1f).heightIn(min=44.dp).padding(horizontal=12.dp,vertical=10.dp).semantics{contentDescription=label},
                singleLine=true,textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),cursorBrush=SolidColor(colors.primary),
                keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Characters,keyboardType=KeyboardType.Ascii,imeAction=ImeAction.Send),
                keyboardActions=KeyboardActions(onSend={onSend()}),
                decorationBox={field->Box(contentAlignment=Alignment.CenterStart){
                    if(value.isEmpty())Text(cloudText("18 位好友码","18-character code"),style=MaterialTheme.typography.bodyLarge,color=colors.onSurfaceVariant)
                    field()
                }})
            FormalTextAction(cloudText("粘贴","Paste"),"paste",onPaste,Modifier.padding(end=8.dp))
        }
    }
}

private fun shareFriendCode(context:android.content.Context,code:String){
    val send=android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,code)
    val chooser=android.content.Intent.createChooser(send,null)
    if(context !is android.app.Activity)chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching{context.startActivity(chooser)}
}
