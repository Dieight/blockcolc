package com.blockcolc.presentation

/** Colors are sRGB, as used by the Android UI compositor. The world may
 * contribute any pixel, including white snow or black unlit geometry. */
enum class ReadingAtmosphere { DAYLIGHT, SNOW, TWILIGHT, NIGHT, OVERCAST, STUDY }

data class ImmersiveInk(
    val body: Int,
    val secondary: Int,
    val accent: Int,
    val error: Int,
    val heatmap: List<Int>,
)

data class ImmersiveReadingMaterial(
    val dark: Boolean,
    val top: Int,
    val bottom: Int,
    val opacity: Float,
    val ink: ImmersiveInk,
) {
    companion object {
        private val lightInk = ImmersiveInk(
            0x12251d, 0x21382d, 0x063b26, 0x672024,
            listOf(0x365b47, 0x255039, 0x163c2b, 0x0c2e20),
        )
        private val darkInk = ImmersiveInk(
            0xf5f8ed, 0xd6e8dc, 0xbceecf, 0xffddd7,
            listOf(0xa5c1ad, 0xb4d6c1, 0xbce9c9, 0xd6f5df),
        )

        fun resolve(
            dark: Boolean,
            scene: ReadingAtmosphere,
            clarity: Int,
            reduceTransparency: Boolean,
        ): ImmersiveReadingMaterial {
            val faces = when (scene) {
                ReadingAtmosphere.DAYLIGHT -> if (dark) 0x152927 to 0x13221f else 0xeaf1e5 to 0xd6e6df
                ReadingAtmosphere.SNOW -> if (dark) 0x16252e to 0x101e27 else 0xe4eeef to 0xd3e2e3
                ReadingAtmosphere.TWILIGHT -> if (dark) 0x2b2826 to 0x1b2421 else 0xe9e1ce to 0xdcded1
                ReadingAtmosphere.NIGHT -> if (dark) 0x142327 to 0x101c21 else 0xcbd8ce to 0xc6d5ce
                ReadingAtmosphere.OVERCAST -> if (dark) 0x1b272c to 0x152024 else 0xdde7e6 to 0xd3dedc
                ReadingAtmosphere.STUDY -> if (dark) 0x2a2520 to 0x191d1b else 0xe6ddcb to 0xdcd9c9
            }
            // At maximum clarity the weaker edge still protects secondary ink
            // and data marks over the opposite extreme. The rim, deeper edge
            // and nested layers only add protection.
            val floor = if (dark) .73f else .79f
            val opacity = if (reduceTransparency) 1f else 1f - (1f - floor) * clarity.coerceIn(0, 100) / 100f
            return ImmersiveReadingMaterial(dark, faces.first, faces.second, opacity, if (dark) darkInk else lightInk)
        }
    }
}
