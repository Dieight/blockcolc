package com.blockcolc.preview.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.blockcolc.preview.iris.IrisGameImport
import com.blockcolc.preview.iris.IrisPack
import com.blockcolc.world.iris.IrisShaderLibrary
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException

internal enum class IrisFileKind { PACK, GAME, SHADER }
internal val LocalIrisImports = staticCompositionLocalOf<IrisFileImports> { error("Missing workspace file picker") }

internal class IrisFileImports {
    lateinit var choose: (IrisFileKind) -> Unit
    var job by mutableStateOf<Job?>(null)
    var progress by mutableStateOf<Pair<Long,Long>?>(null)
    var error by mutableStateOf<String?>(null)
    var revision by mutableIntStateOf(0)

    suspend fun read(context: Context, kind: IrisFileKind, uri: Uri) = withContext(Dispatchers.IO) {
        if(android.os.Build.VERSION.SDK_INT<26) throw IOException("Iris needs Android 8 or later")
        val pack = IrisPack(context)
        val resolver = context.contentResolver
        val operation = coroutineContext.job
        val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open selected document")
        stream.use { input ->
            when (kind) {
                IrisFileKind.PACK -> {
                    val length = resolver.openAssetFileDescriptor(uri,"r")?.use { it.length }?.takeIf { it > 0 }
                    pack.stage(input,length,null) { operation.ensureActive() }
                    Unit
                }
                IrisFileKind.GAME -> {
                    val recipe = context.assets.open("blockcolc-iris/game-lock.json").bufferedReader().use { it.readText() }
                    IrisGameImport.install(File(pack.root,"imports"),recipe,input) { done,total ->
                        operation.ensureActive()
                        progress = done to total
                    }
                }
                IrisFileKind.SHADER -> {
                    val name = resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "Shader.zip"
                    val library = IrisShaderLibrary(File(pack.root,"game"))
                    try { library.install(input,name) }
                    catch (e:IOException) {
                        if (pack.enabled) pack.prefs.edit().putBoolean("enabled",false)
                            .putString("error","光影包无法读取 / Invalid shader pack").commit()
                        throw e
                    }
                    Unit
                }
            }
        }
    }
}

/** DocumentsUI can stop and recreate the settings subtree. Register once alongside
 * backup and resource import, so completing a picker never depends on its drawer. */
@Composable internal fun rememberIrisFileImports(): IrisFileImports {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val imports = remember { IrisFileImports() }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pending?.let(IrisFileKind::valueOf)
        pending = null
        if (uri != null && kind != null && imports.job == null) {
            val job = scope.launch(start=CoroutineStart.LAZY) {
                try { imports.read(context,kind,uri); imports.revision++ }
                catch (e:CancellationException) { throw e }
                catch (e:Exception) { imports.error = e.localizedMessage ?: e.javaClass.simpleName }
                finally { imports.progress=null; imports.job=null }
            }
            imports.job=job
            job.start()
        }
    }
    SideEffect {
        imports.choose = { kind ->
            if (imports.job == null && pending == null) {
                pending=kind.name
                imports.error=null
                picker.launch(if(kind==IrisFileKind.PACK) arrayOf("application/vnd.android.package-archive","application/octet-stream","application/zip")
                    else arrayOf("application/zip","application/octet-stream","application/x-zip-compressed"))
            }
        }
    }
    return imports
}
