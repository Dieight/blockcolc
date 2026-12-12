package com.blockcolc.world

import java.time.LocalDate
import kotlin.math.abs

enum class NativeSeason(val label: String) {
    AUTO("随日期"), SPRING("春"), SUMMER("夏"), AUTUMN("秋"), WINTER("冬")
}

/** Three-week crossfades straddle Mar/Jun/Sep/Dec. Calendar effects never change the
 * weather provider, reward dates, layout seed, original block colours or cache keys. */
data class SeasonalPalette(
    val spring: Float, val summer: Float, val autumn: Float, val winter: Float,
    val freshwater: Boolean = false
) {
    init { require(listOf(spring, summer, autumn, winter).all { it in 0f..1f }) }

    fun firstChannel(water: Boolean) = if (!water) spring else if (freshwater) -2f else -1f

    fun skylight(rgb: List<Float>): List<Float> = listOf(
        rgb[0] * (1f + .055f * autumn - .065f * winter),
        rgb[1] * (1f + .025f * spring - .015f * autumn),
        rgb[2] * (1f + .055f * winter - .09f * autumn - .02f * summer)
    ).map { it.coerceIn(0f, 1f) }

    companion object {
        val NONE = SeasonalPalette(0f, 0f, 0f, 0f)
        fun at(date: LocalDate, latitude: Double?, override: NativeSeason, valley: Boolean): SeasonalPalette {
            val weights = FloatArray(4)
            if (override != NativeSeason.AUTO) weights[override.ordinal - 1] = 1f
            else {
                val month = date.monthValue
                val next = (month / 3 + if ((latitude ?: 1.0) < 0) 1 else 3) % 4
                val t = when (month % 3) {
                    0 -> .5f + (date.dayOfMonth - 1) / 24f
                    2 -> (date.dayOfMonth - date.lengthOfMonth() + 12) / 24f
                    else -> 1f
                }.coerceIn(0f, 1f)
                val quarter = if (month % 3 == 2) (next + 1) % 4 else next
                val amount = t * t * (3f - 2f * t)
                weights[quarter] = amount
                weights[(quarter + 3) % 4] = 1f - amount
                // Keep the equator lush in winter without requesting another GPS fix.
                val scale = latitude?.let { (.25 + abs(it) / 45.0).coerceAtMost(1.0).toFloat() } ?: 1f
                weights[1] += (weights[2] + weights[3]) * (1 - scale)
                weights[2] *= scale
                weights[3] *= scale
            }
            return SeasonalPalette(weights[0], weights[1], weights[2], weights[3], valley)
        }
    }
}
