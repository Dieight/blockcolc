package com.blockcolc.storage

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.StrictJson
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudWorkspaceTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun state(name:String)=DomainDocument.fromJson(JSONObject(javaClass.getResource("/state-oracle.json")!!.readText()).getJSONObject("states").getJSONObject(name))
    @Test fun roundTripPreservesFactsAndDeduplicatesBlueprints(){
        for(name in listOf("empty","resource","notes","active","allocation","birthday-reward","habit-monument")){
            val original=state(name);val cloud=CloudWorkspace.split(original)
            assertEquals(original.sha256,CloudWorkspace.join(cloud.entries){cloud.assets.getValue(it)}.sha256)
            val seen=mutableSetOf<String>()
            val joined=CloudWorkspace.joinWithAssetProgress(cloud.entries){key,done,count->
                assertEquals(cloud.assets.size,count)
                assertEquals(seen.size,done)
                assertTrue(seen.add(key))
                cloud.assets.getValue(key)
            }
            assertEquals(cloud.assets.keys,seen)
            assertEquals(original.sha256,joined.sha256)
            assertTrue(cloud.entries.values.none{it.contains("\$nativeAsset")})
            assertTrue(cloud.assets.all{StrictJson.sha(it.value)==it.key})
        }
    }
    @Test fun deltaKeepsUnknownRemoteAdditionsAndExpressesDeletes(){
        val baseline=mapOf("quickNotes/a" to StrictJson.sha("old"),"quickNotes/b" to StrictJson.sha("gone"))
        val changes=CloudWorkspace.changes(mapOf("quickNotes/a" to "new"),baseline).associateBy{it.getString("key")}
        assertEquals(2,changes.size);assertEquals(StrictJson.sha("old"),changes.getValue("quickNotes/a").getString("before"));assertTrue(changes.getValue("quickNotes/b").isNull("canonical"))
    }
    @Test fun adoptionAndBaselineRollBackTogetherAfterInjectedFailure(){
        JdbcStateDatabase(temporary.root.toPath().resolve("state.db")).use{db->
            var fail=false;val store=NativeStateStore(db){if(fail&&it=="before-commit")throw IllegalStateException("disk failure")}
            val initial=store.initialize(state("empty"));val domain=state("notes")
            val baseline=CloudBaseline("account","epoch",1,CloudWorkspace.split(domain).hashes)
            fail=true
            assertThrows(IllegalStateException::class.java){store.adoptCloud(initial.token,"cloud-failed",domain,RecoveryContext(),baseline)}
            assertEquals(initial.domain.sha256,store.load()!!.domain.sha256);assertNull(store.cloudBaseline("account"))
            fail=false;store.adoptCloud(initial.token,"cloud-success",domain,RecoveryContext(),baseline)
            assertEquals(domain.sha256,store.load()!!.domain.sha256);assertEquals(baseline,store.cloudBaseline("account"))
        }
    }
    @Test fun alteredAssetCannotBeAdopted(){val cloud=CloudWorkspace.split(state("resource"));assertTrue(cloud.assets.isNotEmpty())
        assertThrows(IllegalArgumentException::class.java){CloudWorkspace.join(cloud.entries){"{}"}}
    }
    @Test fun cloudReplacementValidatesGrantAgainstNextGeneration(){
        val path=temporary.root.toPath().resolve("replace-gen.db")
        val domain=state("active")
        val active=domain.json().getJSONObject("activeFocusSession")
        val plan=SavedPlan(
            id="plan-replace",
            projectId=active.getString("projectId"),
            subtaskId=if(active.isNull("subtaskId"))null else active.getString("subtaskId"),
            mode=if(active.optBoolean("deferredSettlement"))PlanMode.MINIMAL else PlanMode.ROUNDS,
            totalRounds=2,
            completedSessionIds=emptyList(),
            phase=PlanPhase.FOCUS,
            focusDurationMs=active.getLong("plannedDurationMs"),
            restDurationMs=300000L,
            currentSessionId=active.getString("id"),
            phaseEndsAt=active.getString("endsAt"),
            hasStarted=true,
        )
        val baseline=CloudBaseline("account","epoch-2",2,CloudWorkspace.split(domain).hashes)
        JdbcStateDatabase(path).use{db->
            val store=NativeStateStore(db)
            val initial=store.initialize(state("empty"))
            val staleRecovery=RecoveryContext(plan=plan,automatic=ContinuationGrant("grant-stale",initial.token.replacementGeneration,null))
            assertThrows(com.blockcolc.domain.StateInputException::class.java){
                store.adoptCloud(initial.token,"cloud-replace-stale",domain,staleRecovery,baseline,replacement=true)
            }
            val nextGen=initial.token.replacementGeneration+1
            val validRecovery=RecoveryContext(plan=plan,automatic=ContinuationGrant("grant-next",nextGen,null))
            val receipt=store.adoptCloud(initial.token,"cloud-replace-ok",domain,validRecovery,baseline,replacement=true)
            assertEquals(nextGen,receipt.token.replacementGeneration)
        }
        // Cold reopen must validate cleanly without StorageCorruption.
        JdbcStateDatabase(path, create = false).use{db->
            val reloaded=NativeStateStore(db).load()!!
            assertEquals(1L,reloaded.token.replacementGeneration)
            assertEquals(1L,reloaded.recovery.automatic?.replacementGeneration)
        }
    }
    @Test fun strictValidationRejectsMalformedRowsAndPlan(){
        val cloud=CloudWorkspace.split(state("notes"))
        val noteKey=cloud.entries.keys.first{it.startsWith("quickNotes/")}
        val badRowExtra=JSONObject(cloud.entries.getValue(noteKey)).put("extra",1).toString()
        assertThrows(Exception::class.java){CloudWorkspace.join(cloud.entries+(noteKey to badRowExtra)){cloud.assets.getValue(it)}}
        val badRowOrdinal=JSONObject(cloud.entries.getValue(noteKey)).put("ordinal",-1).toString()
        assertThrows(Exception::class.java){CloudWorkspace.join(cloud.entries+(noteKey to badRowOrdinal)){cloud.assets.getValue(it)}}
        val badRowFloat=JSONObject(cloud.entries.getValue(noteKey)).put("ordinal",1.5).toString()
        assertThrows(Exception::class.java){CloudWorkspace.join(cloud.entries+(noteKey to badRowFloat)){cloud.assets.getValue(it)}}
        val empty=state("empty")
        assertThrows(Exception::class.java){CloudWorkspace.recovery(mapOf("@plan" to "{not-json"),empty)}
        assertThrows(Exception::class.java){CloudWorkspace.recovery(mapOf("@plan" to """{"plan":null,"extra":true}"""),empty)}
        assertThrows(Exception::class.java){CloudWorkspace.recovery(mapOf("@plan" to """{"automaticEnabled":true}"""),empty)}
        assertThrows(Exception::class.java){CloudWorkspace.recovery(mapOf("@plan" to """{"plan":null,"automaticEnabled":"yes"}"""),empty)}
    }
}

