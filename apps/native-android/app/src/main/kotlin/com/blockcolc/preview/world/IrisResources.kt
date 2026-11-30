package com.blockcolc.preview.world

import com.blockcolc.world.NativeResourceWorldAssets
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Reuse the validated, ordered native resource stack. Only pack data reaches
 * Minecraft. A locally imported client JAR never becomes a mod or classpath entry. */
internal fun irisResourcePacks(game: File, resources: NativeResourceWorldAssets?, cancelled: ()->Boolean): JSONArray {
    val selected=JSONArray()
    val layers=resources?.stack?.layers ?: return selected
    val dir=File(game,"resourcepacks")
    check(dir.isDirectory || dir.mkdirs())
    for (layer in layers) {
        if (cancelled()) throw CancellationException()
        val name="blockcolc-"+layer.archiveSha256+".zip"
        val dest=File(dir,name)
        val archive=layer.archive
        if (!dest.isFile || !runCatching { ZipFile(dest).use { it.getEntry("pack.mcmeta")!=null && it.size()>1 } }.getOrDefault(false)) {
            val tmp=File.createTempFile(".resources-",".part",dir)
            try {
                FileOutputStream(tmp).use { file ->
                    val zip=ZipOutputStream(file.buffered())
                    try {
                        zip.putNextEntry(ZipEntry("pack.mcmeta"))
                        zip.write("""{"pack":{"description":"Blockcolc local resource layer","min_format":[88,0],"max_format":[88,0],"pack_format":88}}""".toByteArray())
                        zip.closeEntry()
                        for (path in archive.paths) {
                            if (cancelled()) throw CancellationException()
                            if (!path.startsWith("assets/")) continue
                            zip.putNextEntry(ZipEntry(path))
                            zip.write(archive.read(path,cancelled))
                            zip.closeEntry()
                        }
                        zip.finish(); zip.flush(); file.fd.sync()
                    } finally { zip.close() }
                }
                android.system.Os.rename(tmp.path,dest.path)
            } finally { tmp.delete() }
        }
        selected.put("file/"+name)
    }
    return selected
}
