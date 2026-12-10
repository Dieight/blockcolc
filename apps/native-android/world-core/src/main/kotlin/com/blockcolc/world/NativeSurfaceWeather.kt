package com.blockcolc.world

/** Weather treatment in the world material, independent of geometry and
 * particle density. Values describe a thin visible cover, not snow blocks. */
data class NativeSurfaceWeather(val snow: Float = 0f, val wet: Float = 0f) {
    init { require(snow.isFinite() && snow in 0f..1f && wet.isFinite() && wet in 0f..1f) }

    companion object {
        val DRY = NativeSurfaceWeather()

        fun from(weather: NativeWeather): NativeSurfaceWeather = when (weather.kind) {
            NativeWeatherKind.SNOW -> NativeSurfaceWeather(snow = when {
                weather.precipitationIntensity < .08 -> .32f
                weather.precipitationIntensity < .28 -> .58f
                weather.precipitationIntensity < .60 -> .80f
                else -> .97f
            })
            NativeWeatherKind.RAIN -> NativeSurfaceWeather(wet = if (weather.thunderstorm) .92f
                else (.20 + .54 * weather.visualPrecipitationIntensity).toFloat())
            else -> DRY
        }
    }
}
