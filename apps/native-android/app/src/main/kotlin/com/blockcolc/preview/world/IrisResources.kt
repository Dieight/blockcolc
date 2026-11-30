package com.blockcolc.preview.world

import com.blockcolc.world.NativeResourceWorldAssets
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Reuse the validated, ordered native resource stack. Only pack data reaches
 * Minecraft. A locally imported client JAR never becomes a mod or classpath entry. */
@android.annotation.TargetApi(26)
internal fun irisResourcePacks(game: File, resources: NativeResourceWorldAssets?, cancelled: ()->Boolean): JSONArray {
    val selected=JSONArray()
    val layers=resources?.stack?.layers ?: return selected
    val dir=File(game,"resourcepacks")
    check(dir.isDirectory || dir.mkdirs())
    val mappings=File(game,"bridge/resource-hashes")
    check(mappings.isDirectory || mappings.mkdirs())
    for (layer in layers) {
        if (cancelled()) throw CancellationException()
        val pointer=File(mappings,layer.archiveSha256)
        val cached=pointer.takeIf { it.isFile && it.length()==64L }?.readText()
            ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        val verified=cached?.let { hash ->
            val file=File(dir,"blockcolc-$hash.zip")
            if (!file.isFile) false else {
                val digest=MessageDigest.getInstance("SHA-256")
                DigestInputStream(file.inputStream(),digest).use { input ->
                    val buffer=ByteArray(128*1024)
                    while(input.read(buffer)>=0) if(cancelled()) throw CancellationException()
                }
                com.blockcolc.updates.UpdatePolicy.hex(digest.digest())==hash
            }
        }==true
        val archive=layer.archive
        val hash=if(verified) checkNotNull(cached) else {
            val tmp=File.createTempFile(".resources-",".part",dir)
            val digest=MessageDigest.getInstance("SHA-256")
            try {
                FileOutputStream(tmp).use { file ->
                    val zip=ZipOutputStream(DigestOutputStream(file.buffered(),digest))
                    try {
                        zip.putNextEntry(ZipEntry("pack.mcmeta").apply { time=315532800000L })
                        zip.write("""{"pack":{"description":"Blockcolc local resource layer","min_format":[88,0],"max_format":[88,0],"pack_format":88}}""".toByteArray())
                        zip.closeEntry()
                        for (path in archive.paths.sorted()) {
                            if (cancelled()) throw CancellationException()
                            if (!path.startsWith("assets/")) continue
                            zip.putNextEntry(ZipEntry(path).apply { time=315532800000L })
                            zip.write(archive.read(path,cancelled))
                            zip.closeEntry()
                        }
                        zip.finish(); zip.flush(); file.fd.sync()
                    } finally { zip.close() }
                }
                val value=com.blockcolc.updates.UpdatePolicy.hex(digest.digest())
                val dest=File(dir,"blockcolc-$value.zip")
                Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                val receipt=File.createTempFile(".hash-",".part",mappings)
                try {
                    FileOutputStream(receipt).use { it.write(value.toByteArray(Charsets.US_ASCII)); it.fd.sync() }
                    Files.move(receipt.toPath(),pointer.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                } finally { receipt.delete() }
                value
            } finally { tmp.delete() }
        }
        selected.put("file/blockcolc-$hash.zip")
    }
    return selected
}
