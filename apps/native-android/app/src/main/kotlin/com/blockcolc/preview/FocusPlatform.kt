package com.blockcolc.preview

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import com.blockcolc.domain.DomainTime
import com.blockcolc.focus.DeadlineTicket
import com.blockcolc.focus.ReachedDeadline

/** Projection only. It never changes sessions or maintains a second timer. */
class FocusPlatform(private val context: Context,private val focusClock:()->Long=System::currentTimeMillis) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var previous: PendingIntent? = null
    private var shownTicket: DeadlineTicket? = null
    private val phaseAlarms by lazy { FocusPhaseAlarms(context) }
    internal fun phaseEnded(deadline: ReachedDeadline) {
        if (focusClock() - deadline.atMillis in 0..60_000L) phaseAlarms.deliver(deadline.phase)
    }
    private val colorOsDevice=listOf(Build.MANUFACTURER,Build.BRAND).any{it.lowercase() in setOf("oppo","oneplus","realme")}
    private fun english(state:PreviewSnapshot)=state.preferences.language=="en"
    private fun text(state:PreviewSnapshot,zh:String,en:String)=if(english(state))en else zh
    private fun surfaceKey(state:PreviewSnapshot)="${state.generation}:${state.planId}"
    internal fun compactFocusLabel(state:PreviewSnapshot):String?{
        val total=maxOf(1,state.rounds)
        val cur=minOf(state.round+1,total)
        val extended=state.extensionStartedAt!=null&&state.phase=="FOCUS"
        return when(state.phase){
            "FOCUS"->when{
                extended->text(state,"加时中","Extended")
                total>1->text(state,"专注 $cur/$total","Focus $cur/$total")
                else->text(state,"专注中","Focus")
            }
            "REST"->if(total>1)text(state,"休息 $cur/$total","Break $cur/$total")else text(state,"休息中","Break")
            "READY"->text(state,"等待中","Waiting")
            else->null
        }
    }
    private fun fluidPixelIcon(bg:Int,fg:Int,kind:String,size:Int=72):android.graphics.drawable.Icon{
        val bmp=android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
        val c=android.graphics.Canvas(bmp)
        val p=android.graphics.Paint().apply{isAntiAlias=false}
        if(bg!=0){p.color=bg;c.drawRect(0f,0f,size.toFloat(),size.toFloat(),p)}
        p.color=fg
        val u=size/12f
        fun px(x:Int,y:Int,w:Int=1,h:Int=1)=c.drawRect(x*u,y*u,(x+w)*u,(y+h)*u,p)
        when(kind){
            "house"->{
                px(5,2,2,1);px(4,3,4,1);px(3,4,6,1);px(2,5,8,1);px(3,6,6,4)
                p.color=if(bg!=0)bg else 0xFF0B0D0C.toInt()
                px(5,8,2,2)
            }
            "clock"->{
                px(4,2,4,1);px(2,3,2,1);px(8,3,2,1);px(2,4,1,4);px(9,4,1,4)
                px(2,8,2,1);px(8,8,2,1);px(4,9,4,1);px(5,4,1,3);px(6,6,2,1)
            }
            else->{ // 4-point pixel sparkle
                px(5,1,2,10);px(1,5,10,2);px(4,4,4,4)
            }
        }
        return android.graphics.drawable.Icon.createWithBitmap(bmp)
    }
    /** Builds an Android 16 (API 36) Notification.ProgressStyle tuned and verified
     * on ColorOS 16 Fluid Cloud: segmented multi-round track (no Point dots, which
     * ColorOS forces to system blue), custom pixel house tracker & star end icon. */
    private fun buildFluidProgressStyle(state:PreviewSnapshot,gold:Boolean,extended:Boolean):Notification.Style?{
        if(Build.VERSION.SDK_INT<36)return null
        val total=state.rounds.coerceIn(1,24)
        val completed=state.round.coerceIn(0,total)
        val restPhase=state.phase=="REST"
        val waitingPhase=state.phase=="READY"
        return runCatching{
            val psCls=Class.forName("android.app.Notification\$ProgressStyle")
            val segCls=Class.forName("android.app.Notification\$ProgressStyle\$Segment")
            val ps=psCls.getConstructor().newInstance()
            val addSeg=psCls.getMethod("addProgressSegment",segCls)
            val segCtor=segCls.getConstructor(Int::class.javaPrimitiveType)
            val segColor=segCls.getMethod("setColor",Int::class.javaPrimitiveType)
            val activeCol=if(gold)0xFFDFD0AA.toInt() else if(restPhase)0xFF8EAB99.toInt() else 0xFF6FCE96.toInt()
            val doneCol=if(gold)0xFFCBB88C.toInt() else 0xFF256244.toInt()
            val breakCol=0xFF535854.toInt()
            val todoCol=0xFF2B332E.toInt()
            val includeBreaks=total in 2..12
            val focusUnits=10
            val breakUnits=2
            var totalUnits=0
            for(i in 0 until total){
                val col=when{
                    extended||i<completed->doneCol
                    i==completed&&!restPhase&&!waitingPhase->activeCol
                    else->todoCol
                }
                val seg=segCtor.newInstance(focusUnits)
                segColor.invoke(seg,col)
                addSeg.invoke(ps,seg)
                totalUnits+=focusUnits
                if(includeBreaks&&i<total-1){
                    val bSeg=segCtor.newInstance(breakUnits)
                    val bCol=if(extended||i<completed-1||(i==completed-1&&!restPhase))doneCol else if(i==completed-1&&restPhase)activeCol else breakCol
                    segColor.invoke(bSeg,bCol)
                    addSeg.invoke(ps,bSeg)
                    totalUnits+=breakUnits
                }
            }
            val stride=focusUnits+if(includeBreaks)breakUnits else 0
            val progress=when{
                extended->totalUnits
                restPhase->(completed*focusUnits+((completed-1).coerceAtLeast(0)*if(includeBreaks)breakUnits else 0)+(if(includeBreaks)1 else 0)).coerceIn(1,totalUnits)
                waitingPhase->(completed*stride).coerceIn(0,totalUnits)
                else->(completed*stride+focusUnits/3).coerceIn(1,totalUnits)
            }
            psCls.getMethod("setProgress",Int::class.javaPrimitiveType).invoke(ps,progress)
            psCls.getMethod("setStyledByProgress",Boolean::class.javaPrimitiveType).invoke(ps,true)
            val trackerKind=if(restPhase)"clock" else "house"
            psCls.getMethod("setProgressTrackerIcon",android.graphics.drawable.Icon::class.java).invoke(ps,fluidPixelIcon(0,activeCol,trackerKind))
            psCls.getMethod("setProgressEndIcon",android.graphics.drawable.Icon::class.java).invoke(ps,fluidPixelIcon(0,if(gold)0xFFEADEC0.toInt() else 0xFF6FCE96.toInt(),"sparkle"))
            ps as Notification.Style
        }.getOrNull()
    }
    fun promotedAllowed():Boolean = Build.VERSION.SDK_INT>=36 && runCatching {
        notifications.javaClass.getMethod("canPostPromotedNotifications").invoke(notifications)==true
    }.getOrDefault(false)
    fun backgroundLimited()=context.getSystemService(ActivityManager::class.java).let{Build.VERSION.SDK_INT>=28&&it.isBackgroundRestricted}
    fun batteryExempt()=context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    fun settingsIntent(kind:String):Intent {
        val app=android.net.Uri.parse("package:${context.packageName}")
        val candidate=when(kind){
            "notifications"->if(Build.VERSION.SDK_INT>=26)Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName)else Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)
            "exact"->if(Build.VERSION.SDK_INT>=31)Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,app)else Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)
            "promotion"->if(Build.VERSION.SDK_INT>=36)Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName)else Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)
            // ColorOS/OriginOS vendor power controls are reached from app details.
            else->Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)
        }
        return candidate
    }
    private fun cancelLive(){
        for(item in notifications.activeNotifications){
            if(item.id!=LIVE||item.notification.extras.getString("blockcolc.focus.key")==null)continue
            if(item.tag!=null&&!OriginOsTimerSurface.ownsTag(item.tag,item.notification.extras.getString("blockcolc.focus.tag")?:""))continue
            OriginOsTimerSurface.end(notifications,item)
            notifications.cancel(item.tag,item.id)
        }
        notifications.cancel(LIVE)
    }
    fun exactAllowed() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun notificationAllowed() = (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && (Build.VERSION.SDK_INT < 24 || notifications.areNotificationsEnabled()) && (Build.VERSION.SDK_INT<26 || notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    fun capabilities() = "${if (exactAllowed()) "精确提醒可用" else "未授权精确提醒，后台可能延迟"} · ${if (notificationAllowed()) "通知可用" else "通知未开启"}"
    @android.annotation.SuppressLint("ObsoleteSdkInt") // Capability helpers also query app-op state; they are not SDK predicates.
    fun update(ticket: DeadlineTicket?, state: PreviewSnapshot,events:List<String> = emptyList()):String? {
        val types=events.mapNotNull{runCatching{org.json.JSONObject(it).getString("type")}.getOrNull()}
        if(ticket!=shownTicket){previous?.let(alarms::cancel);previous=null;cancelLive();shownTicket=ticket}
        if (ticket == null) {
            val waiting=state.phase=="READY"&&state.planId!=null&&state.round in 1 until state.rounds
            if(waiting&&colorOsDevice&&promotedAllowed()&&notificationAllowed()){
                context.stopService(Intent(context, FocusAlarmService::class.java))
                notifications.cancel(REMINDER)
                notifications.notify(LIVE,notification(state,null,waitingLive=true))
                return state.returnReminderKey
            }
            cancelLive();context.stopService(Intent(context, FocusAlarmService::class.java))
            val eligible=waiting&&state.planMode!=com.blockcolc.storage.PlanMode.ROUNDS&&state.preferences.returnToFocusReminders
            val complete=state.phase=="REPORT"&&"FocusCompleted" in types
            val returning=eligible&&state.returnReminderKey!=null
            val existing=notifications.activeNotifications.firstOrNull{it.id==REMINDER}
            if(!notificationAllowed()||(!eligible&&state.phase!="REPORT")||existing?.notification?.extras?.getString("blockcolc.focus.key")?.let{it!=surfaceKey(state)}==true)notifications.cancel(REMINDER)
            if(notificationAllowed()&&(complete||returning)){
                if(!returning||existing?.notification?.extras?.getString("blockcolc.return.key")!=state.returnReminderKey)
                    notifications.notify(REMINDER,notification(state,null))
            }
            val adopted=returning&&notifications.activeNotifications.any{it.id==REMINDER&&it.notification.extras.getString("blockcolc.return.key")==state.returnReminderKey}
            return if(state.returnReminderKey!=null&&(!state.preferences.returnToFocusReminders||adopted))state.returnReminderKey else null
        }
        notifications.cancel(REMINDER)
        val intent = Intent(context, FocusDeadlineReceiver::class.java).setAction("com.blockcolc.preview.DEADLINE")
            .setData(android.net.Uri.parse("blockcolc-preview://deadline/${com.blockcolc.domain.StrictJson.sha(ticket.json().toString())}"))
            .putExtra("ticket", ticket.json().toString())
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        previous = pending
        val at = android.os.SystemClock.elapsedRealtime() + (DomainTime.millis(ticket.end) - focusClock()).coerceAtLeast(0L)
        val alarmType = AlarmManager.ELAPSED_REALTIME_WAKEUP
        try {
            if (exactAllowed()) alarms.setExactAndAllowWhileIdle(alarmType, at, pending)
            else alarms.setAndAllowWhileIdle(alarmType, at, pending)
        } catch (_: SecurityException) { alarms.setAndAllowWhileIdle(alarmType, at, pending) }
        if (notificationAllowed()) {
            notifications.notify(liveTag(ticket),LIVE, notification(state, ticket))
            if (exactAllowed() && state.automaticAuthorized) {
                val service = Intent(context, FocusAlarmService::class.java).putExtra("ticket", ticket.json().toString())
                try { if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service) }
                catch (e: RuntimeException) { android.util.Log.i("BlockcolcP2", "FGS unavailable: ${e.javaClass.simpleName}; absolute alarm remains scheduled") }
            }else context.stopService(Intent(context,FocusAlarmService::class.java))
        } else context.stopService(Intent(context, FocusAlarmService::class.java))
        return null
    }
    private fun liveTag(ticket:DeadlineTicket)="blockcolc-focus:${com.blockcolc.domain.StrictJson.sha(ticket.json().toString())}"
    internal fun notification(state:PreviewSnapshot,ticket:DeadlineTicket?,waitingLive:Boolean=false,colorOs:Boolean=colorOsDevice):Notification {
        if (Build.VERSION.SDK_INT >= 26) notifications.createNotificationChannel(NotificationChannel(CHANNEL, "方块钟 · 专注与休息", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) })
        val intent = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION") val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
        val extended=state.extensionStartedAt?.takeIf{ticket!=null}
        val goalReached=state.workspace?.todayGoal?.isComplete==true
        val total=maxOf(1,state.rounds)
        val cur=minOf(state.round+1,total)
        val heading=if(extended!=null)text(state,"加时专注","Extended focus")else if(english(state))when(state.phase){"FOCUS"->"Focus · $cur/$total";"REST"->"Break";"READY"->"Ready for the next round";"REPORT"->"Focus completed";else->"blockcolc"}else state.heading
        val detailLabel=state.detail.takeIf{it.isNotBlank()}
        val live=ticket!=null||waitingLive
        // ColorOS 16 Fluid Cloud replaces contentText with the live ticking chronometer,
        // rendering subText as the 3rd line: surface the active task name instead of repeating "2/3".
        val subtext=when{
            live&&colorOs&&Build.VERSION.SDK_INT>=36&&detailLabel!=null->
                if(goalReached)"$detailLabel · ${text(state,"已达标","Goal met")}" else detailLabel
            extended!=null->text(state,"等待用户结束","Waiting for manual finish")
            else->"$cur/$total"
        }
        val accentColor=when{
            goalReached->0xFFCBB88C.toInt()
            state.phase=="REST"->0xFF557262.toInt()
            else->0xFF256244.toInt()
        }
        b.setSmallIcon(if(colorOs)R.drawable.ic_focus_coloros else R.drawable.ic_focus).setContentTitle(heading).setContentText(state.detail).setContentIntent(intent)
            .setColor(accentColor)
            .setCategory(if(live)"stopwatch" else Notification.CATEGORY_REMINDER)
            .setGroup("blockcolc-focus-audio").setSubText(subtext)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(live).setShowWhen(false)
        val promoted=live&&promotedAllowed()
        if(live&&colorOs&&Build.VERSION.SDK_INT>=36){
            compactFocusLabel(state)?.let{label->
                runCatching{Notification.Builder::class.java.getMethod("setShortCriticalText",String::class.java).invoke(b,label)}
            }
            if(promoted){
                runCatching{Notification.Builder::class.java.getMethod("setRequestPromotedOngoing",Boolean::class.javaPrimitiveType).invoke(b,true)}
            }
            val badgeBg=if(goalReached)0xFF221D13.toInt() else 0xFF141E19.toInt()
            val badgeFg=if(goalReached)0xFFDFD0AA.toInt() else if(state.phase=="REST")0xFF9FC1AD.toInt() else 0xFF6FCE96.toInt()
            val badgeKind=when{
                state.phase=="REST"->"clock"
                goalReached&&waitingLive->"sparkle"
                else->"house"
            }
            b.setLargeIcon(fluidPixelIcon(badgeBg,badgeFg,badgeKind))
            buildFluidProgressStyle(state,gold=goalReached,extended=extended!=null)?.let(b::setStyle)
            when{
                waitingLive->{
                    val nextIntent=PendingIntent.getBroadcast(context,21,Intent(context,FocusDeadlineReceiver::class.java).setAction(ACTION_LIVE_START_NEXT),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    b.addAction(Notification.Action.Builder(null,text(state,"开始下一轮","Start next"),nextIntent).build())
                }
                state.phase=="REST"&&ticket!=null->{
                    val skipIntent=PendingIntent.getBroadcast(context,22,Intent(context,FocusDeadlineReceiver::class.java).setAction(ACTION_LIVE_SKIP_REST),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    b.addAction(Notification.Action.Builder(null,text(state,"跳过休息","Skip break"),skipIntent).build())
                }
                state.phase=="FOCUS"&&ticket!=null->{
                    b.addAction(Notification.Action.Builder(null,text(state,"打开计时","Open timer"),intent).build())
                }
            }
        }
        val now=focusClock()
        val wallNow=System.currentTimeMillis()
        val remaining = ticket?.let { DomainTime.millis(it.end) - now } ?: 0
        if(extended!=null)b.setWhen(wallNow+DomainTime.millis(extended)-now).setShowWhen(true).setUsesChronometer(true)
        else if (remaining > 0 && ticket != null&&Build.VERSION.SDK_INT>=26) {
            b.setWhen(wallNow+remaining).setShowWhen(true).setUsesChronometer(true)
            b.setChronometerCountDown(true)
            // Even if an OEM delays/kills the receiver, the stale countdown is
            // removed at its deadline instead of counting below zero forever.
            b.setTimeoutAfter(remaining)
        }else if(ticket!=null)b.setContentText("${text(state,"本轮结束于","Round ended at")} ${java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(DomainTime.millis(ticket.end)))}")
        val extras=Bundle().apply {
            putString("blockcolc.focus.key",surfaceKey(state));state.returnReminderKey?.let{putString("blockcolc.return.key",it)}
            if(ticket!=null){putString("blockcolc.focus.ticket",ticket.json().toString());putString("blockcolc.focus.tag",liveTag(ticket))}
            if(live)putBoolean("android.requestPromotedOngoing",promotedAllowed())
            putBoolean("oplus_smallicon_use_app_icon",false)
        }
        if(ticket!=null){
            extras.putAll(OriginOsTimerSurface.extras(context,intent,heading,state.detail,subtext))
            if(extras.containsKey("notification.superx.scene")&&notifications.activeNotifications.any{
                it.id==LIVE&&it.notification.extras.getString("blockcolc.focus.ticket")==ticket.json().toString()&&it.notification.extras.containsKey("notification.superx.scene")
            })extras.putInt("notification.superx.operation",1)
        }
        b.addExtras(extras)
        return b.build()
    }
    fun serviceNotification(state:PreviewSnapshot):Notification {
        if(Build.VERSION.SDK_INT>=26)notifications.createNotificationChannel(NotificationChannel(SERVICE_CHANNEL,"方块钟 · 计划提醒服务",NotificationManager.IMPORTANCE_MIN).apply{setSound(null,null);enableVibration(false)})
        @Suppress("DEPRECATION") val b=if(Build.VERSION.SDK_INT>=26)Notification.Builder(context,SERVICE_CHANNEL)else Notification.Builder(context)
        val intent=PendingIntent.getActivity(context,1,Intent(context,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return b.setSmallIcon(R.drawable.ic_focus).setContentTitle(text(state,"方块钟 · 计划提醒","blockcolc · Plan reminders")).setContentText(text(state,"按保存的绝对时间交接，不依赖页面计时","Handoff follows saved absolute deadlines")).setContentIntent(intent).setShowWhen(false).setUsesChronometer(false).setOnlyAlertOnce(true).setOngoing(true).build()
    }
    companion object {
        const val SERVICE=2700;const val LIVE = 2701; const val REMINDER = 2702
        const val CHANNEL = "p2-focus";const val SERVICE_CHANNEL="p2-timer-service"
        const val ACTION_LIVE_START_NEXT="com.blockcolc.preview.LIVE_START_NEXT"
        const val ACTION_LIVE_SKIP_REST="com.blockcolc.preview.LIVE_SKIP_REST"
    }
}

class FocusDeadlineReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action==FocusPlatform.ACTION_LIVE_START_NEXT){
            val runtime=PreviewRuntime.get(context)
            if(runtime.latest.phase=="READY"&&runtime.latest.planId!=null&&!runtime.latest.busy){
                runtime.startPlan()
            }
            return
        }
        if(intent.action==FocusPlatform.ACTION_LIVE_SKIP_REST){
            val runtime=PreviewRuntime.get(context)
            if(runtime.latest.phase=="REST"&&runtime.latest.planId!=null&&!runtime.latest.busy){
                runtime.decideFocus(com.blockcolc.presentation.FocusDecision.EndRest,java.util.UUID.randomUUID().toString())
            }
            return
        }
        if(intent.action !in setOf("com.blockcolc.preview.DEADLINE",Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_TIME_CHANGED,Intent.ACTION_DATE_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_MY_PACKAGE_REPLACED,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))return
        val pending = goAsync()
        PreviewRuntime.get(context).receive(intent.getStringExtra("ticket")) {
            runCatching {
                if (com.blockcolc.preview.widget.BlockcolcWidgets.hasAnyPinned(context)) {
                    com.blockcolc.preview.widget.BlockcolcWidgets.updateAllNow(context)
                }
            }
            pending.finish()
        }
    }
}
class FocusAlarmService: Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val runtime = PreviewRuntime.get(this)
        val ticket = runCatching { intent?.getStringExtra("ticket")?.let { DeadlineTicket.parse(org.json.JSONObject(it)) } }.getOrNull()
        val current = runtime.latest
        if (current.ticket==null || current.error != null || !current.automaticAuthorized || !runtime.platform.exactAllowed() || !runtime.platform.notificationAllowed()) { stopSelfResult(startId); return START_NOT_STICKY }
        if(ticket!=current.ticket)return START_NOT_STICKY // A late start must not remove a newer phase's foreground notification.
        try {
            // Android may refuse timeout cancellation for an FGS notification.
            // Keep its mandatory notice static; the separate ordinary LIVE ID
            // owns the expiring countdown, as in the audited background adapter.
            val notification = runtime.platform.serviceNotification(current)
            if (Build.VERSION.SDK_INT >= 34) startForeground(FocusPlatform.SERVICE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            else startForeground(FocusPlatform.SERVICE, notification)
        } catch (error: RuntimeException) { android.util.Log.i("BlockcolcP2", "Alarm FGS denied: ${error.javaClass.simpleName}"); stopSelf() }
        return START_NOT_STICKY
    }
}
