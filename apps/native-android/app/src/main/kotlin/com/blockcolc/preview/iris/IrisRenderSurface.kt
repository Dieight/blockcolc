package com.blockcolc.preview.iris

import android.content.*
import android.graphics.SurfaceTexture
import android.os.*
import android.view.*
import org.json.JSONObject
import java.util.UUID

/** The original live view stays visible during startup. Only a current MC chunk
 * receipt followed by a new SurfaceTexture buffer reveals the optional surface. */
@android.annotation.TargetApi(26)
internal class IrisRenderSurface(context: Context, private val touch: (MotionEvent) -> Boolean,
    private val status: (String?) -> Unit) : TextureView(context), TextureView.SurfaceTextureListener, ServiceConnection {
    private val app = context.applicationContext
    private val pack = IrisPack(app)
    private val handler = Handler(Looper.getMainLooper())
    private var remote: Messenger? = null
    private var renderPid = -1
    private var bound = false
    private var closed = false
    private var starting = true
    private var receipt: String? = null
    private var receiptSource: String? = null
    private var expectedSource: String? = null
    private var expectedRevision: String? = null
    private var presentationPending = false
    private var startupDeadline = 0L
    private var welcomeSince: Long? = null
    private var startupStage = 0
    private var latestBuffer=0L
    private val liveWatch:Runnable=object:Runnable {
        override fun run() {
            if(closed || alpha!=1f) return
            val remaining=6000L-(SystemClock.uptimeMillis()-latestBuffer)
            if(remaining<=0) fallback("Iris 画面停止更新 / Live frame stalled")
            else handler.postDelayed(this,remaining)
        }
    }
    private var surface: Surface? = null
    private val timeout = Runnable { fallback("Iris 等待渲染超时 / Renderer timed out") }
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (closed) return@Handler true
        when(msg.what) {
            10 -> {
                val done = msg.data.getLong("bytes"); val total = msg.data.getLong("total")
                status("Iris · $done / $total B")
                watchdog(20000)
            }
            13 -> {
                status("Iris · MC 26.2")
                startupDeadline = SystemClock.uptimeMillis() + 100_000L
                scheduleStartupTimeout(55_000L)
            }
            11 -> {
                val frame = runCatching { JSONObject(msg.data.getString("frame") ?: "") }.getOrNull()
                val rev = frame?.optString("revision")
                if (rev != null && rev.matches(Regex("[0-9a-f]{64}")) && !frame?.optString("shader").isNullOrBlank()) {
                    receipt = rev
                    receiptSource = frame?.optString("source")
                    presentIfCurrent()
                }
            }
            14 -> {
                receiptSource = null
                presentationPending = false
                alpha = 0f
                status("Iris · 更新世界 / Updating world")
                watchdog(30000)
            }
            12 -> fallback(msg.data.getString("error") ?: "Iris 渲染失败 / Renderer failed")
            15 -> {
                welcomeSince = SystemClock.uptimeMillis()
                handler.removeCallbacks(timeout)
                status(DEMO)
            }
            18 -> {
                val stage = msg.data.getInt("stage")
                if (starting && stage in (startupStage + 1)..4) {
                    startupStage = stage
                    if (welcomeSince == null) {
                        status(stageText(stage))
                        scheduleStartupTimeout(45_000L)
                    }
                }
            }
            16 -> if (msg.sendingUid==android.os.Process.myUid()) renderPid=msg.data.getInt("pid",-1)
            17 -> pack.prefs.edit().putString("graphics",msg.data.getString("device")?.take(220)).apply()
        }
        true
    })

    init { alpha=0f; surfaceTextureListener=this; isOpaque=false }

    override fun onTouchEvent(event: MotionEvent): Boolean = touch(event)

    fun expect(source: String?, revision:String?) {
        if (source==expectedSource && revision==expectedRevision) return
        expectedSource=source
        expectedRevision=revision
        presentationPending=false
        alpha=0f
        if (!closed && remote!=null && !starting) watchdog(30000)
        presentIfCurrent()
    }
    private fun presentIfCurrent() {
        if (closed || expectedSource==null || expectedSource!=receiptSource || expectedRevision==null || receipt!=expectedRevision) return
        presentationPending=true
        alpha=.001f
        invalidate()
        watchdog(5000)
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (closed || bound) return
        activeSurface=this
        val owner = pack.prefs.getString("attemptOwner",null)
        if (owner != null && owner != processToken) { fallback("上次光影启动中断 / Previous renderer startup was interrupted"); return }
        if (!pack.prefs.edit().putString("attemptOwner",processToken).commit()) { fallback("无法保存启动状态"); return }
        surface = Surface(texture)
        status("Iris · 启动 / Starting")
        try {
            val intent=Intent().setClassName(app.packageName,"com.blockcolc.iris.android.IrisRenderService")
            bound=app.bindService(intent,this,Context.BIND_AUTO_CREATE)
            if (!bound) fallback("无法连接已安装的 Iris 运行时 / Could not bind runtime")
            else watchdog(15000)
        } catch(e: Exception) { fallback(e.message ?: "Iris runtime connection failed") }
    }
    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (closed) return
        remote=Messenger(service)
        val start=Message.obtain(null,1,width,height)
        start.replyTo=inbox
        start.data=Bundle().apply {
            putParcelable("surface",surface)
            for (option in IrisStartupOption.values()) {
                if (pack.prefs.getBoolean(option.wireKey, false)) putBoolean(option.wireKey, true)
            }
        }
        try { remote?.send(start) } catch(e: RemoteException) { fallback("Iris runtime connection lost") }
    }
    override fun onServiceDisconnected(name: ComponentName) { if (!closed) fallback("Iris 渲染进程退出 / Renderer exited") }
    override fun onBindingDied(name: ComponentName) { if (!closed) fallback("Iris 渲染连接已断开 / Renderer disconnected") }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture,width: Int,height: Int) {
        try { remote?.send(Message.obtain(null,3,width,height)) } catch(e:RemoteException) { fallback("Iris runtime connection lost") }
    }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        latestBuffer=SystemClock.uptimeMillis()
        if (!presentationPending || closed) return
        val firstPresentation = starting
        presentationPending=false
        starting=false
        alpha=1f
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(liveWatch)
        handler.postDelayed(liveWatch,6000)
        pack.prefs.edit().remove("attemptOwner").apply()
        android.os.Trace.beginSection("iris-world-presented")
        try { android.util.Log.i("BlockcolcIris","Presented live MC surface revision="+receipt+" elapsedNanos="+SystemClock.elapsedRealtimeNanos()) }
        finally { android.os.Trace.endSection() }
        status(null)
        if (firstPresentation) {
            try { remote?.send(Message.obtain(null,4)) } catch (_: RemoteException) {}
        }
    }
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { close(); return true }

    private fun stageText(stage: Int) = when (stage) {
        1 -> "Iris · 初始化客户端 / Initializing client"
        2 -> "Iris · 打开世界 / Opening world"
        3 -> "Iris · 同步聚落 / Synchronizing town"
        4 -> "Iris · 准备光影画面 / Preparing shader frame"
        else -> "Iris · MC 26.2"
    }

    private fun scheduleStartupTimeout(stageLimit: Long) {
        val remaining = startupDeadline - SystemClock.uptimeMillis()
        watchdog(minOf(stageLimit, remaining.coerceAtLeast(0L)))
    }

    private fun watchdog(timeoutMs: Long) {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout,timeoutMs)
    }
    private fun fallback(reason: String) {
        if (closed) return
        val record=pack.prefs.edit().putBoolean("enabled",false).putString("error",reason.take(320)).remove("attemptOwner")
        if("Iris GL 4.3" in reason) record.remove("graphics")
        record.commit()
        status(reason.take(320))
        android.widget.Toast.makeText(context,reason.take(320),android.widget.Toast.LENGTH_LONG).show()
        close()
    }
    fun close() {
        if (closed) return
        closed=true
        alpha=0f
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(liveWatch)
        try { remote?.send(Message.obtain(null,2)) } catch(_: RemoteException) {}
        if (bound) { app.unbindService(this); bound=false }
        remote=null
        val pid=renderPid
        if (pid>1 && pid!=android.os.Process.myPid()) handler.postDelayed({
            val manager=app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val stillRunning=manager.runningAppProcesses.orEmpty().any { it.pid==pid &&
                it.uid==android.os.Process.myUid() && it.processName==app.packageName+":iris_render" }
            if (activeSurface===this) {
                if (stillRunning) android.os.Process.killProcess(pid)
                activeSurface=null
            }
        },1000)
        else if (activeSurface===this) activeSurface=null
        surface?.release(); surface=null
        if (starting && pack.prefs.getString("attemptOwner",null)==processToken) {
            pack.prefs.edit().remove("attemptOwner").apply()
        }
    }

    fun acceptDemo() {
        val since = welcomeSince ?: return
        if (closed) return
        java.io.File(pack.root,"game/bridge/demo-accept").writeText("ack")
        startupDeadline += SystemClock.uptimeMillis() - since
        welcomeSince = null
        status(stageText(startupStage))
        scheduleStartupTimeout(45_000L)
    }
    companion object {
        const val DEMO = "Minecraft Demo Mode"
        private val processToken=UUID.randomUUID().toString()
        private var activeSurface: IrisRenderSurface? = null
    }
}
