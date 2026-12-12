package com.blockcolc.storage

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.StrictJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SnapshotBlockBatchTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun document():DomainDocument {
        val root=JSONObject(javaClass.getResource("/state-oracle.json")!!.readText()).getJSONObject("states").getJSONObject("notes")
        root.put("quickNotes",JSONArray().also{rows->repeat(100){i->rows.put(JSONObject().put("id","note-$i")
            .put("text","便签 $i 😀").put("completed",false).put("createdAt","2026-10-01T00:00:00.000Z"))}})
        return DomainDocument.fromJson(root)
    }
    @Test fun manySmallBlocksUseBoundedBatchQueriesAndPreserveTheCompleteDocument(){
        JdbcStateDatabase(temporary.root.toPath().resolve("batch.db")).use{db->
            val doc=document();val prepared=SnapshotStore.prepare(doc)
            db.transaction{sql->SnapshotStore.save(sql,"batch","daily","2026-10-23T08:00:00.000Z","2026-10-23",0,"daily-merged",null,prepared)}
            var batches=0;var pointReads=0
            val restored=db.transaction{sql->SnapshotStore.read(object:SqlSession by sql {
                override fun largeTextRows(text:String,args:List<Any?>):List<List<String>>{
                    if(text.contains("FROM backup_blocks")){
                        if(text.contains("sha IN")){batches++;assertTrue(args.size<=64)}else pointReads++
                    }
                    return sql.largeTextRows(text,args)
                }
            },"batch")}
            assertEquals(doc.canonical,restored.canonical);assertEquals(doc.sha256,restored.sha256)
            assertTrue("The fixture must contain many independent blocks",prepared.blocks.size>100)
            assertTrue("Small records must not open one cursor each",batches in 2..3);assertEquals(0,pointReads)
        }
    }
    @Test fun listingAndDailyCaptureWithTwoRollbacksNeverFetchAllArchiveBodies(){
        JdbcStateDatabase(temporary.root.toPath().resolve("list.db")).use{db->
            var batches=0;var largeReads=0
            val bounded=object:SqlDatabase by db {
                override fun <T> transaction(block:(SqlSession)->T):T=db.transaction{sql->
                    block(object:SqlSession by sql {
                        override fun largeTextRows(text:String,args:List<Any?>):List<List<String>>{
                            if("FROM backup_blocks" !in text)return sql.largeTextRows(text,args)
                            assertTrue("Archive bodies must be addressed by key",args.isNotEmpty()&&args.size<=64)
                            val rows=sql.largeTextRows(text,args)
                            if("sha IN" in text){
                                batches++;assertTrue(rows.size<=64)
                                assertTrue(rows.all{StrictJson.utf8Size(it[1])<=32768})
                            }else{
                                assertEquals(1,args.size);assertEquals(1,rows.size)
                                if(StrictJson.utf8Size(rows.single()[0])>32768)largeReads++
                            }
                            return rows
                        }
                    })
                }
            }
            fun variant(key:String)=document().json().also{
                it.getJSONObject("worldSettings").put("worldSeed",key+"界".repeat(12_000))
            }.let(DomainDocument::fromJson)
            val store=NativeStateStore(bounded);val token=store.initialize(variant("current")).token
            val first=variant("first")
            for((id,domain) in listOf("one" to first,"two" to variant("second"))){
                db.transaction{SnapshotStore.save(it,id,"rollback","2026-10-21T00:00:00.000Z",null,0,"before-import","source",SnapshotStore.prepare(domain))}
            }
            assertTrue(store.captureDaily(token,"2026-10-23T08:00:00.000Z").changed)
            assertEquals(listOf("daily:2026-10-23","two","one"),store.backupRoots().map{it.id})
            assertFalse(store.captureDaily(token,"2026-10-23T09:00:00.000Z").changed)
            assertTrue(batches>0);assertTrue(largeReads>0)
            store.restore(token,"restore-one","one","2026-10-23T10:00:00.000Z")
            assertEquals(first.canonical,store.load()!!.domain.canonical)
        }
    }
    @Test fun batchReadsStillRejectCorruptSizesBodiesAndExtraReferences(){
        for(kind in listOf("size","body","extra-link")){
            JdbcStateDatabase(temporary.root.toPath().resolve("$kind.db")).use{db->
                val doc=document();val prepared=SnapshotStore.prepare(doc)
                db.transaction{sql->
                    SnapshotStore.save(sql,"batch","daily","2026-10-23T08:00:00.000Z","2026-10-23",0,"daily-merged",null,prepared)
                    when(kind){
                        "size"->sql.execute("UPDATE backup_blocks SET bytes=bytes+1 WHERE sha=(SELECT sha FROM backup_blocks LIMIT 1)")
                        "body"->sql.execute("UPDATE backup_blocks SET canonical='null' WHERE sha=(SELECT sha FROM backup_blocks LIMIT 1)")
                        else->{val body="\"extra\"";val sha=StrictJson.sha(body)
                            sql.execute("INSERT INTO backup_blocks(sha,canonical,bytes) VALUES(?,?,?)",listOf(sha,body,body.length))
                            sql.execute("INSERT INTO backup_links(root_id,sha) VALUES(?,?)",listOf("batch",sha))}
                    }
                }
                assertThrows(kind,StorageCorruption::class.java){db.transaction{SnapshotStore.read(it,"batch")}}
            }
        }
    }
}
