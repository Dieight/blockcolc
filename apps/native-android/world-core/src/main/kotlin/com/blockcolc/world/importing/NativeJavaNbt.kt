package com.blockcolc.world.importing

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.CancellationException

data class NativeNbtLimits(val depth:Int=64,val tags:Int=1_000_000,val collectionLength:Int=2_097_152,
    val stringBytes:Int=65_535,val retainedBytes:Long=256L*1024*1024) {
    init {require(depth>0&&tags>0&&collectionLength>0&&stringBytes>0&&retainedBytes>0)}
}

internal class NativeNbtBudgetException(message:String):IllegalArgumentException(message)

/** One big-endian Java NBT document. Primitive arrays stay primitive, and
 * numeric tag kinds survive for the piston pose contract. No JavaScript engine,
 * reflection, class loading, or executable payload comes from an import. */
internal class NativeJavaNbt(input:InputStream,private val limits:NativeNbtLimits,private val cancelled:()->Boolean) {
    private val data=DataInputStream(input)
    private var tags=0
    private var retained=0L
    private val decoder=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    private fun check(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Blueprint import cancelled")}
    private fun charge(bytes:Long){if(bytes<0||retained>limits.retainedBytes-bytes)throw NativeNbtBudgetException("NBT retained collection budget exceeded");retained+=bytes;check()}
    private fun tag(){if(++tags>limits.tags)throw NativeNbtBudgetException("NBT tag limit exceeded");if(tags%128==0)check()}
    fun root():Map<String,Any> {
        check();require(data.readUnsignedByte()==10){"NBT root must be a compound"};tag();string()
        val result=compound(0);require(data.read()==-1){"Trailing bytes after NBT root"};check();return result
    }
    private fun string():String {
        val n=data.readUnsignedShort();if(n>limits.stringBytes)throw NativeNbtBudgetException("NBT string budget exceeded");charge(n*3L+40)
        val bytes = ByteArray(n); data.readFully(bytes)
        // writeUTF uses C0 80 for NUL and three bytes per UTF-16 surrogate.
        // Decode everything else strictly, retaining ordinary UTF-8 compatibility.
        var text: StringBuilder? = null
        var start = 0
        var i = 0
        while (i < n) {
            val a = bytes[i].toInt() and 255
            val unit = when {
                a == 0xc0 && i + 1 < n && bytes[i + 1] == 0x80.toByte() -> 0
                a == 0xed && i + 2 < n && (bytes[i + 1].toInt() and 255) in 0xa0..0xbf &&
                    (bytes[i + 2].toInt() and 0xc0) == 0x80 ->
                    0xd000 or ((bytes[i + 1].toInt() and 0x3f) shl 6) or (bytes[i + 2].toInt() and 0x3f)
                else -> { i++; continue }
            }
            val out = text ?: StringBuilder(n).also { text = it }
            if (start < i) out.append(decoder.decode(ByteBuffer.wrap(bytes, start, i - start)))
            out.append(unit.toChar())
            i += if (unit == 0) 2 else 3
            start = i
        }
        val tail = decoder.decode(ByteBuffer.wrap(bytes, start, n - start))
        return text?.append(tail)?.toString() ?: tail.toString()
    }
    private fun length(maximum:Int=limits.collectionLength):Int=data.readInt().also{
        if(it<0)throw IllegalArgumentException("Negative NBT collection length")
        if(it>maximum)throw NativeNbtBudgetException("NBT collection length exceeded")
    }
    private fun compound(depth:Int):Map<String,Any> {
        charge(64);val values=linkedMapOf<String,Any>()
        while(true){val type=data.readUnsignedByte();if(type==0)return values
            require(type in 1..12);tag();val name=string();require(!values.containsKey(name)){"Duplicate NBT compound tag"}
            charge(64);values[name]=payload(type,depth+1)
        }
    }
    private fun payload(type:Int,depth:Int):Any {
        if(depth>limits.depth)throw NativeNbtBudgetException("NBT nesting depth exceeded")
        return when(type){
            1->data.readByte();2->data.readShort();3->data.readInt();4->data.readLong();5->data.readFloat();6->data.readDouble()
            7->{val n=length();charge(n.toLong());ByteArray(n).also{data.readFully(it)}}
            8->string()
            9->{val item=data.readUnsignedByte();val n=length();require(item in 1..12||(item==0&&n==0)){"Invalid NBT list item kind"}
                if(n>limits.tags-tags)throw NativeNbtBudgetException("NBT tag limit exceeded")
                charge(n*8L+32);List(n){tag();payload(item,depth+1)}}
            10->compound(depth)
            11->{val n=length();charge(n*4L);IntArray(n){if(it%4096==0)check();data.readInt()}}
            12->{val n=length();charge(n*8L);LongArray(n){if(it%4096==0)check();data.readLong()}}
            else->error("Invalid NBT payload kind")
        }
    }
}
