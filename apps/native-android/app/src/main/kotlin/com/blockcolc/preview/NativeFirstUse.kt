package com.blockcolc.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeAction
import com.blockcolc.preview.ui.NativeCloudPanels
import com.blockcolc.preview.ui.NativeProjectEditor
import com.blockcolc.preview.ui.NativeSheet
import com.blockcolc.preview.ui.NativeSystemBars
import com.blockcolc.preview.ui.ProjectEditor

/** First use is a complete route before a project or restored workspace
 * exists. There is no world, timer or background tab behind its dialogs. */
@Composable internal fun NativeFirstUse(
    s: WorkspaceUiState,
    runtime: PreviewRuntime,
    onImport: () -> Unit,
    onInteractive: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val cloudContext = LocalContext.current
    val cloud = remember(runtime) { NativeCloudController.get(cloudContext, runtime) }
    var cloudView by remember(cloud) { mutableStateOf(cloud.snapshot()) }
    var accountOpen by remember { mutableStateOf(false) }
    DisposableEffect(cloud) {
        val remove = cloud.subscribe { cloudView = it }
        onDispose { remove() }
    }
    LaunchedEffect(cloud) { cloud.start() }
    val pendingWidgetPage = BlockcolcWidgetRouter.pendingPage
    LaunchedEffect(pendingWidgetPage) {
        if (pendingWidgetPage != null) BlockcolcWidgetRouter.pendingPage = null
    }
    var editor by remember { mutableStateOf<ProjectEditor?>(null) }
    NativeSystemBars(false)
    SideEffect { onInteractive() }
    LaunchedEffect(Unit) { NativeStartupTrace.point("workspace-interactive") }
    Surface(Modifier.fillMaxSize().testTag("workspace-ready"), color = MaterialTheme.colorScheme.background) {
        if (editor != null) Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            NativeProjectEditor(editor, s, runtime) { editor = null }
        }
    }
    val choices = editor == null && s.importSummary == null && s.backupImportIssue == null && !accountOpen
    NativeSheet(true.takeIf { choices }, { ui.text("开始建造你的世界") }, {}, dismissible = false, initiallyExpanded = true) {
        Text(ui.text("首次使用可以创建任务。有旧记录时，选本地备份或登录原有账户。"), style = MaterialTheme.typography.bodyMedium)
        NativeAction(ui.text("创建大型任务"), { editor = ProjectEditor() }, Modifier.fillMaxWidth(), enabled = !s.busy, icon = "plus")
        Text(ui.text("大型任务按小任务推进，习惯任务按专注轮次建造。"), style = MaterialTheme.typography.bodySmall)
        NativeAction(ui.text("创建习惯任务"), { editor = ProjectEditor(initialHabit = true) }, Modifier.fillMaxWidth(), enabled = !s.busy, primary = false, icon = "repeat")
        NativeAction(ui.text("恢复备份"), onImport, Modifier.fillMaxWidth(), pending = s.busy, primary = false, icon = "import")
        NativeAction(if (ui.language == "en") "Sign in & restore cloud" else "登录账户并恢复云端", { accountOpen = true }, Modifier.fillMaxWidth(), primary = false, icon = "cloud")
        s.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    NativeBackupConfirmation(s, runtime::confirmImport, onImport)
    NativeCloudPanels(cloud, cloudView, accountOpen, false, { accountOpen = false }, {})
}
