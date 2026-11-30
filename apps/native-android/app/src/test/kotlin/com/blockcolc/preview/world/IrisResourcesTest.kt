package com.blockcolc.preview.world

import com.blockcolc.world.resource.NativeResourceArchive
import com.blockcolc.world.resource.ResourcePackAssets
import com.blockcolc.world.resource.ResourcePackStack
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IrisResourcesTest {
    @get:Rule val temp = TemporaryFolder()
    private val texture = "assets/minecraft/textures/block/stone.png"
    private fun digest(input: ByteArray) = MessageDigest.getInstance("SHA-256").digest(input)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun archive(swatch: String): NativeResourceArchive {
        val png = Base64.getDecoder().decode(swatch)
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val metadata = """{"pack":{"description":"Authored fixture","pack_format":88}}"""
            for ((name,data) in listOf("pack.mcmeta" to metadata.toByteArray(),texture to png)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return NativeResourceArchive.from(output.toByteArray())
    }

    @Test fun layersPreserveInputOrderAndRebuildDamagedExports() {
        val game = temp.newFolder("game")
        // Two original solid 16 × 16 RGB swatches.
        val blue = "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAIklEQVR4nGM0KFjAQApgIkk1w6gG4gATkergYFQDMYBkDQAFXAFgxXqd0QAAAABJRU5ErkJggg=="
        val brown = "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAIklEQVR4nGOc4KDAQApgIkk1w6gG4gATkergYFQDMYBkDQARzQEQrEXGwAAAAABJRU5ErkJggg=="
        archive(blue).use { first ->
            archive(brown).use { second ->
                val base = ResourcePackStack.of(ResourcePackAssets.prepare(first))
                val layers = ResourcePackStack.layer(base,ResourcePackAssets.prepare(second))
                val selected = irisResourcePacks(game,layers) { false }
                assertEquals(2,selected.length())
                val expected = JSONArray()
                for ((i,source) in listOf(first,second).withIndex()) {
                    val id = selected.getString(i)
                    val file = File(game,"resourcepacks/" + id.removePrefix("file/"))
                    assertEquals("file/blockcolc-" + digest(file.readBytes()) + ".zip",id)
                    java.util.zip.ZipFile(file).use { zip ->
                        val png = zip.getInputStream(zip.getEntry(texture)).use { it.readBytes() }
                        assertArrayEquals(source.read(texture),png)
                        expected.put(JSONObject().put("id",id).put("textureSha256",digest(png)))
                    }
                    file.writeBytes(ByteArray(32))
                }
                assertEquals(selected.toString(),irisResourcePacks(game,layers) { false }.toString())
                assertEquals(selected.getString(0),irisResourcePacks(game,base) { false }.getString(0))
                assertEquals(0,irisResourcePacks(game,null) { false }.length())
                System.getenv("BLOCKCOLC_IRIS_FIXTURES")?.takeIf { it.isNotBlank() }?.let { root ->
                    val destination = File(root,"resource-stack")
                    check(File(game,"resourcepacks").copyRecursively(destination))
                    File(destination,"expected.json").writeText(expected.toString())
                }
            }
        }
    }
}
