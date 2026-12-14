package com.blockcolc.preview

import android.util.AtomicFile
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Content-addressed cloud asset disk cache and chunked upload helper. */
internal class CloudAssetCache(
    private val assetsDir: File,
    private val transport: CloudTransport,
    private val progress: CloudSyncTracker,
    private val token: () -> String,
    private val api: (path: String, method: String, body: JSONObject?) -> JSONObject,
) {
    fun download(key: String, completed: Int, total: Int): String {
        require(key.matches(HASH_PATTERN))
        val transfer = progress.readAsset(completed, total)
        check(assetsDir.isDirectory || assetsDir.mkdirs())
        val file = File(assetsDir, key)
        if (file.isFile) {
            val text = file.readText()
            if (StrictJson.sha(text) == key) return text
            file.delete()
        }
        val text = transport.text("/v1/assets/$key", token = token(), transfer = transfer)
        check(StrictJson.sha(text) == key) { "CLOUD_ASSET_DIGEST" }
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            stream.writer(Charsets.UTF_8).apply {
                write(text)
                flush()
            }
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
        return text
    }

    fun upload(values: Map<String, String>) {
        var ready = 0
        for (chunk in values.keys.chunked(512)) {
            progress.stage(SyncStage.CHECKING_ASSETS)
            val missing = api("assets/status", "POST", JSONObject().put("keys", JSONArray(chunk))).getJSONArray("missing")
            ready += chunk.size - missing.length()
            for (i in 0 until missing.length()) {
                val key = missing.getString(i)
                val body = values.getValue(key)
                transport.request("/v1/assets/$key", "PUT", token(), body,
                    transfer = progress.uploadAsset(ready, values.size, body))
                ready++
            }
        }
    }

    companion object {
        private val HASH_PATTERN = Regex("[a-f0-9]{64}")

        fun requiredAssets(changes: List<JSONObject>): Set<String> = changes.mapNotNull { change ->
            val slot = when (change.getString("key").substringBefore('/')) {
                "projects", "habitBuildings" -> "importedBlueprint"
                "buildingBlueprintResources", "decorationBlueprintResources" -> "blueprint"
                else -> null
            }
            if (slot == null || change.isNull("canonical")) null else {
                JSONObject(change.getString("canonical")).optJSONObject("value")
                    ?.optJSONObject(slot)?.optString("\$asset")?.takeIf { it.isNotEmpty() }
            }
        }.toSet()
    }
}
