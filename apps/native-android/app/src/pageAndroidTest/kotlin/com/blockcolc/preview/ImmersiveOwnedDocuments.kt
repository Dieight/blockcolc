package com.blockcolc.preview

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Only create and subsequently remove our own new Downloads row. The application
 * must obtain and read that document through the actual Android system picker. */
internal object ImmersiveOwnedDocuments {
    fun withDownload(ctx: Context, extension: String, mime: String, data: ByteArray, select: (String) -> Unit) {
        check(ctx.packageName == "com.blockcolc.preview.pages" && Build.VERSION.SDK_INT >= 29)
        val filename = "BCW" + java.util.UUID.randomUUID().toString().take(6) + "." + extension
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(data) }
            check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null) == 1)
            select(filename)
        } finally {
            check(resolver.delete(uri, null, null) == 1)
        }
    }

    /** Local, silent 3-second single-channel PCM fixture. */
    fun wav(): ByteArray {
        val n = 16000 * 3 * 2
        val bytes = ByteBuffer.allocate(44+n).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(n+36).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(n)
        return bytes.array()
    }

    fun pack(): ByteArray {
        val file = ByteArrayOutputStream()
        ZipOutputStream(file).use { zip ->
            zip.putNextEntry(ZipEntry("pack.mcmeta"))
            zip.write("""{"pack":{"pack_format":65,"description":"BCW synthetic turquoise stone"}}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/minecraft/textures/block/stone.png"))
            val color = Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
            try {
                color.eraseColor(0xff3e918b.toInt())
                check(color.compress(Bitmap.CompressFormat.PNG,100,zip))
            } finally { color.recycle() }
            zip.closeEntry()
        }
        return file.toByteArray()
    }

    fun blueprint(): ByteArray {
        val file = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(file)).use { out ->
            fun tag(kind: Int,key: String) { out.writeByte(kind); out.writeUTF(key) }
            fun int(key: String, value: Int) { tag(3,key); out.writeInt(value) }
            fun text(key: String,value: String) { tag(8,key); out.writeUTF(value) }
            fun end() = out.writeByte(0)
            fun xyz(key: String,x: Int,y: Int,z: Int) {
                tag(10,key); int("x",x); int("y",y); int("z",z); end()
            }
            tag(10,""); int("Version",6); int("MinecraftDataVersion",4671)
            tag(10,"Metadata"); text("Name","BCW Cube"); text("Author","BCW"); end()
            tag(10,"Regions"); tag(10,"sample")
            xyz("Position",0,0,0); xyz("Size",-2,2,2)
            tag(9,"BlockStatePalette"); out.writeByte(10); out.writeInt(3)
            for (id in listOf("air","stone","glass")) { text("Name","minecraft:"+id); end() }
            tag(12,"BlockStates"); out.writeInt(1); out.writeLong(0x6995L)
            end(); end(); end()
        }
        return file.toByteArray()
    }
}
