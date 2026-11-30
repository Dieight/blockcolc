package com.blockcolc.preview.world

import android.content.SharedPreferences
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.blockcolc.preview.iris.*
import java.io.File

@Composable
internal fun IrisWorldLayer(owner: NativeWorldHostOwner, active: Boolean, identity: WorldRequestIdentity?) {
    val context=LocalContext.current.applicationContext
    if (!active || Build.VERSION.SDK_INT<26 || context.applicationInfo.splitNames?.contains(IrisPack.SPLIT)!=true) return
    val pack=remember(context) { IrisPack(context) }
    var enabled by remember(pack) { mutableStateOf(pack.enabled) }
    DisposableEffect(pack,owner) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
            if (key=="enabled" || key==null) {
                enabled=pack.enabled
                if(!enabled) owner.releaseIris()
            }
        }
        pack.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { pack.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    if (!enabled) return
    val power=remember(context) { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var interactive by remember(power) { mutableStateOf(power.isInteractive) }
    DisposableEffect(context) {
        val receiver=object: BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) { interactive=power.isInteractive }
        }
        val filter=IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        if (Build.VERSION.SDK_INT>=33) context.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(receiver,filter)
        onDispose { context.unregisterReceiver(receiver) }
    }
    if (!interactive) return
    LaunchedEffect(owner,identity) { identity?.let(owner::requestIris) }
    var message by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf<IrisRenderSurface?>(null) }
    val source=identity?.let { it.irisSource()+owner.irisRoomTag }
    val frames=owner.irisFrames ?: return
    val published by frames.collectAsState()
    val revision=published?.takeIf { it.first==source }?.second
    DisposableEffect(owner,source) {
        val camera=source?.let { runCatching { IrisCamera(File(pack.root,"game/bridge/camera.bin"),it) }.getOrNull() }
        owner.observeIrisCamera(camera?.let { it::publish })
        onDispose { owner.observeIrisCamera(null) }
    }
    DisposableEffect(owner) { onDispose { view?.close() } }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory={ ctx -> IrisRenderSurface(ctx,owner::irisTouch) { message=it }.also { view=it } },
            modifier=Modifier.fillMaxSize(),update={ surface->surface.expect(source,revision) })
        message?.let { Surface(modifier=Modifier.align(Alignment.BottomCenter).padding(8.dp),
            shape=MaterialTheme.shapes.small) {
            if (it==IrisRenderSurface.DEMO) TextButton(onClick={view?.acceptDemo()}) { Text("Minecraft Demo Mode · 继续 / Continue") }
            else Text(it,Modifier.padding(6.dp),style=MaterialTheme.typography.labelSmall)
        } }
    }
}
