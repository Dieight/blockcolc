package com.blockcolc.preview.iris

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import kotlin.math.*

/** One writer on the world render thread. Shared pages carry the latest camera
 * independently of the expensive immutable block revision. */
internal class IrisCamera(file:File,source:String) {
    private val identity=java.security.MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
    private val memory = run {
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        RandomAccessFile(file,"rw").use { out ->
            out.setLength(88)
            out.channel.map(FileChannel.MapMode.READ_WRITE,0,88)
        }
    }
    fun publish(eye: DoubleArray, target: DoubleArray) {
        val dx = target[0]-eye[0]; val dy = target[1]-eye[1]; val dz = target[2]-eye[2]
        val seq = System.nanoTime().coerceAtLeast(1)
        memory.putLong(8,0L)
        memory.putInt(0,0x42435632)
        for(i in identity.indices) memory.put(56+i,identity[i])
        memory.putDouble(16,eye[0]+.5); memory.putDouble(24,eye[1]-1.62+.5); memory.putDouble(32,eye[2]+.5)
        memory.putFloat(40,Math.toDegrees(atan2(-dx,dz)).toFloat())
        memory.putFloat(44,Math.toDegrees(atan2(-dy,hypot(dx,dz))).toFloat())
        memory.putLong(48,seq)
        memory.putLong(8,seq)
    }
}
