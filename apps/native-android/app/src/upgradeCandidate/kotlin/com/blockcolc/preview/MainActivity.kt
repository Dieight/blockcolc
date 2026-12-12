package com.blockcolc.preview

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.blockcolc.preview.migration.LegacyUpgradeInstaller
import com.blockcolc.preview.migration.LegacyUpgradeFailure
import com.blockcolc.preview.ui.NativePalette
import com.blockcolc.preview.ui.prepareNativeMainWindow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var runtime by mutableStateOf<PreviewRuntime?>(null)
    @Volatile private var launchFailed = false
    @Volatile private var composedStage = 0
    private var splashGate: ViewTreeObserver.OnPreDrawListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prepareNativeMainWindow(window)
        BlockcolcWidgetRouter.routeFrom(intent)
        val createdAtMs = SystemClock.uptimeMillis()
        val contentView = findViewById<View>(android.R.id.content)
        val gate = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val elapsed = SystemClock.uptimeMillis() - createdAtMs
                // Hold the system fullscreen splash briefly until Compose has ACTUALLY composed
                // the stable ready or loading tree (not merely after the actor updates latest).
                val stage = composedStage
                val release = launchFailed ||
                    elapsed >= 900L ||
                    stage >= 2 ||
                    (stage >= 1 && elapsed >= 280L)
                if (release) {
                    if (contentView.viewTreeObserver.isAlive) contentView.viewTreeObserver.removeOnPreDrawListener(this)
                    splashGate = null
                }
                return release
            }
        }
        splashGate = gate
        contentView.viewTreeObserver.addOnPreDrawListener(gate)
        setContent {
            var retry by remember { mutableIntStateOf(0) }
            var failed by remember { mutableStateOf(false) }
            var showSlowLabel by remember { mutableStateOf(false) }
            LaunchedEffect(retry) {
                launchFailed = false
                try {
                    LegacyUpgradeInstaller.prepare(applicationContext)
                    val opened = PreviewRuntime.get(applicationContext)
                    runtime = opened
                    opened.start()
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) opened.foreground(true)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    val stage = (error as? LegacyUpgradeFailure)?.stage ?: "open-workspace"
                    android.util.Log.w("BlockcolcUpgrade", "Workspace preparation failed ($stage)")
                    launchFailed = true
                    failed = true
                }
            }
            LaunchedEffect(runtime, failed) {
                if (runtime == null && !failed) {
                    delay(850L)
                    showSlowLabel = true
                } else showSlowLabel = false
            }
            val opened = runtime
            if (opened != null) NativeApp(opened, onStartupStageComposed = { composedStage = maxOf(composedStage, it) }) else {
                val zh = Locale.getDefault().language == "zh"
                val scheme = if (isSystemInDarkTheme()) NativePalette.dark else NativePalette.light
                MaterialTheme(colorScheme = scheme) {
                    Surface(Modifier.fillMaxSize(), color = scheme.background) {
                        if (failed || showSlowLabel) {
                            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (failed) {
                                    if (zh) "工作区暂时无法打开，原有记录仍保留。" else "Could not open the workspace. Your previous records are preserved."
                                } else {
                                    if (zh) "正在打开工作区…" else "Opening workspace…"
                                })
                                if (failed) Button(onClick = { failed = false; launchFailed = false; retry++ }) { Text(if (zh) "重试" else "Retry") }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        splashGate?.let { gate ->
            val vto = findViewById<View>(android.R.id.content)?.viewTreeObserver
            if (vto != null && vto.isAlive) vto.removeOnPreDrawListener(gate)
            splashGate = null
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        BlockcolcWidgetRouter.routeFrom(intent)
    }

    override fun onResume() {
        super.onResume()
        runtime?.foreground(true)
    }

    override fun onStop() {
        runtime?.activityStopped(this)
        super.onStop()
    }
}
