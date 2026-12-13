package com.blockcolc.preview

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.cloud.CloudSessionStorage
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.DomainTime
import com.blockcolc.storage.BackupCodec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Optional TLS fixture, never the default service. See tools/start-mock-duration.mjs. */
class DurationConstructionLoopbackTest {
    @Test fun sameRevisionRefreshAndEpochReplacement() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mockDuration")=="true")
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        val inst=InstrumentationRegistry.getInstrumentation()
        val context=inst.targetContext
        val transport=CloudTransport(inst.context,"https://127.0.0.1:17822")
        val runtime=PreviewRuntime.get(context)
        val db=runtime.testDatabase(true,prepareAssets=false).get(30,TimeUnit.SECONDS)
        val directory=File(context.noBackupFilesDir,"cloud-test-"+UUID.randomUUID())
        var isolated:NativeCloudController?=null
        var prefs=false
        var cloud=false
        try {
            runtime.testClientPreferences(true).get(30,TimeUnit.SECONDS);prefs=true
            runtime.testCloud(true).get(30,TimeUnit.SECONDS);cloud=true
            val client=NativeCloudController.isolated(context,runtime,transport,directory)
            isolated=client
            fun await(step:String,condition:()->Boolean) {
                val until=SystemClock.elapsedRealtime()+30000L
                while(!condition() && SystemClock.elapsedRealtime()<until) {
                    assertNull(step,client.snapshot().error)
                    SystemClock.sleep(50)
                }
                assertTrue(step,condition())
            }
            runtime.create("Unchanged project",false)
            await("workspace") { runtime.latest.projects.size==1 && !runtime.latest.busy }
            client.start()
            await("startup") { client.snapshot().ready }
            client.login("dur_"+UUID.randomUUID().toString().take(8),UUID.randomUUID().toString(),true)
            await("initial owner read") { !client.snapshot().busy && client.snapshot().duration?.snapshot?.revision==0L }
            val account=client.snapshot().account!!.getString("id")
            val initial=runtime.cloudCapture(account).get(10,TimeUnit.SECONDS)
            val head=checkNotNull(initial.baseline)
            assertNull(client.snapshot().duration!!.snapshot.display)
            client.refresh()
            await("manual refresh without a workspace delta") { !client.snapshot().busy && client.snapshot().duration?.snapshot?.revision==1L }
            val binding=checkNotNull(client.snapshot().duration)
            val after=runtime.cloudCapture(account).get(10,TimeUnit.SECONDS)
            assertEquals(head,after.baseline)
            assertEquals(initial.domain.sha256,after.domain.sha256)
            val display=checkNotNull(binding.visibleFor(account,runtime.committedWorld!!.identity.database,runtime.latest.generation))
            assertEquals(1000L,display.balances.single().remainderMs)
            assertEquals("builtin-small-workshop",display.buildings.single().blueprintId)
            // An ordinary local backup import changes the local generation but not the cloud epoch.
            val now=System.currentTimeMillis()
            val oldGeneration=runtime.latest.generation
            runtime.testOperation { coordinator ->
                coordinator.importBackup("import-same-epoch",BackupCodec.read(BackupCodec.write(after.domain,DomainTime.format(now))),now)
            }.get(30,TimeUnit.SECONDS)
            assertNotEquals(oldGeneration,runtime.latest.generation)
            assertNull(binding.visibleFor(account,runtime.committedWorld!!.identity.database,runtime.latest.generation))
            client.changed() // isolated controller, not the application singleton
            await("local generation rebound after non-profile sync") {
                client.snapshot().duration?.visibleFor(account,runtime.committedWorld?.identity?.database,runtime.latest.generation)
                    ?.buildings?.singleOrNull()?.blueprintId == "builtin-small-workshop"
            }
            val token=CloudSessionStorage(context,directory).read()!!.token
            val remote=transport.request("/v1/workspace",token=token)
            assertEquals(head.revision,remote.getLong("revision"))
            transport.request("/v1/workspace/replace","POST",token,JSONObject().put("revision",head.revision)
                .put("entries",remote.getJSONObject("entries")).put("requestId",UUID.randomUUID().toString()).toString())
            client.refresh()
            await("epoch replacement") {
                val snapshot=client.snapshot().duration?.snapshot
                !client.snapshot().busy && snapshot!=null && snapshot.epoch!=head.epoch && snapshot.revision==0L
            }
            assertNull(client.snapshot().duration!!.snapshot.display)
            assertEquals(initial.domain.sha256,runtime.testRead().get(10,TimeUnit.SECONDS).domain.sha256)
            client.logout()
            await("logout") { client.snapshot().account==null }
            assertNull(client.snapshot().duration)
        } finally {
            isolated?.testClose()
            if(cloud) runtime.testCloud(false).get(30,TimeUnit.SECONDS)
            if(prefs) runtime.testClientPreferences(false).get(30,TimeUnit.SECONDS)
            runtime.testDatabase(false,prepareAssets=false).get(30,TimeUnit.SECONDS)
            context.deleteDatabase(db)
            File(context.filesDir,"presentation-$db").takeIf { it.isDirectory }?.deleteRecursively()
            if(directory.isDirectory && directory.parentFile==context.noBackupFilesDir) directory.deleteRecursively()
            if(android.os.Build.VERSION.SDK_INT>=24) for(key in listOf("cloud-execution-isolated","cloud-device-isolated",
                "cloud-resource-choice-isolated","native-ui-$db")) context.deleteSharedPreferences(key)
        }
    }
}
