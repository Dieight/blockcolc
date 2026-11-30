package com.blockcolc.preview.world

import com.blockcolc.world.LinearRgb
import com.blockcolc.world.NativeStudyPart
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

private val woolColors = mapOf(
    "white" to 0xe9ecec, "orange" to 0xf07613, "magenta" to 0xbd44b3, "light_blue" to 0x3aafd9,
    "yellow" to 0xf8c527, "lime" to 0x70b919, "pink" to 0xed8dac, "gray" to 0x3e4447,
    "light_gray" to 0x8e8e86, "cyan" to 0x158991, "purple" to 0x792aac, "blue" to 0x35399d,
    "brown" to 0x724728, "green" to 0x546d1b, "red" to 0xa12722, "black" to 0x141519
).mapValues { LinearRgb.fromSrgb(it.value) }

/** Room items only rotate in quarter turns, so each transformed cube remains axis-aligned.
 * The displays use real resource-pack block models for the native miniature dimensions. */
internal fun irisFurnishings(parts: List<NativeStudyPart>): JSONArray {
    val result = JSONArray()
    for (part in parts) {
        val m = part.transform
        fun extent(axis: Int) = abs(m[axis]) + abs(m[4+axis]) + abs(m[8+axis])
        val w = extent(0)
        val h = extent(1)
        val d = extent(2)
        val block = part.block ?: woolColors.minBy { (_, rgb) ->
            (0..2).sumOf { axis ->
                val delta = (rgb[axis] - part.color[axis]).toDouble()
                delta * delta
            }
        }.key.let { "minecraft:${it}_wool" }
        result.put(JSONObject().put("block",block)
            .put("x",m[12]+.5-w/2).put("y",m[13]+.5-h/2).put("z",m[14]+.5-d/2)
            .put("width",w).put("height",h).put("depth",d))
    }
    return result
}
