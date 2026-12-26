package com.blockcolc.preview.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLayoutAndCollectionsTest {

    @Test
    fun classifiesAllOfficialResponsiveViewports() {
        val compactSmall = NativeWindowLayout.from(360.dp, 800.dp, railVisible = false)
        assertEquals(NativeWindowClass.COMPACT, compactSmall.windowClass)
        assertFalse(compactSmall.useNavRail)
        assertFalse(compactSmall.useWideTimer)
        assertFalse(compactSmall.useTwoPaneContent)
        assertFalse(compactSmall.useMasterDetailSettings)
        assertEquals(Dp.Unspecified, compactSmall.sheetMaxWidth)

        val phonePortrait = NativeWindowLayout.from(412.dp, 915.dp, railVisible = false)
        assertEquals(NativeWindowClass.COMPACT, phonePortrait.windowClass)
        assertFalse(phonePortrait.useNavRail)
        assertFalse(phonePortrait.useWideTimer)

        val phoneLandscape = NativeWindowLayout.from(915.dp, 412.dp, railVisible = true)
        assertEquals(NativeWindowClass.PHONE_LANDSCAPE, phoneLandscape.windowClass)
        assertTrue(phoneLandscape.useNavRail)
        assertEquals(72.dp, phoneLandscape.navRailWidth)
        assertEquals(843.dp, phoneLandscape.contentWidth)
        assertTrue(phoneLandscape.useWideTimer)
        assertTrue(phoneLandscape.useTwoPaneContent)
        assertTrue(phoneLandscape.useMasterDetailSettings)
        assertEquals(560.dp, phoneLandscape.sheetMaxWidth)

        // Portrait tablet uses left rail + centered single-column content and top-bottom Timer instead of cramped vertical strips
        val tabletPortrait = NativeWindowLayout.from(768.dp, 1024.dp, railVisible = true)
        assertEquals(NativeWindowClass.TABLET_PORTRAIT, tabletPortrait.windowClass)
        assertTrue(tabletPortrait.useNavRail)
        assertEquals(80.dp, tabletPortrait.navRailWidth)
        assertEquals(688.dp, tabletPortrait.contentWidth)
        assertFalse(tabletPortrait.useWideTimer)
        assertFalse(tabletPortrait.useTwoPaneContent)
        assertFalse(tabletPortrait.useMasterDetailSettings)
        assertEquals(640.dp, tabletPortrait.maxSingleColumnWidth)
        assertEquals(560.dp, tabletPortrait.sheetMaxWidth)

        val tabletLandscape = NativeWindowLayout.from(1280.dp, 800.dp, railVisible = true)
        assertEquals(NativeWindowClass.TABLET_LANDSCAPE, tabletLandscape.windowClass)
        assertTrue(tabletLandscape.useNavRail)
        assertEquals(80.dp, tabletLandscape.navRailWidth)
        assertEquals(1200.dp, tabletLandscape.contentWidth)
        assertTrue(tabletLandscape.useWideTimer)
        assertTrue(tabletLandscape.useTwoPaneContent)
        assertTrue(tabletLandscape.useMasterDetailSettings)
        // Right workbench panel stays capped at <= 420dp so the 3D world expands naturally
        val worldW = NativeWindowLayout.wideWorldWidth(tabletLandscape.contentWidth, 0.dp, 0.dp)
        assertEquals(780.dp, worldW)
        assertEquals(420.dp, tabletLandscape.contentWidth - worldW)
    }

    @Test
    fun timerDividerSpendsOnlySurplusPhoneHeightOnTheWorld() {
        val compact = NativeWindowClass.COMPACT
        val density = androidx.compose.ui.unit.Density(2.5f)
        // Available timer area excludes the bottom bar. Keep small phones unchanged.
        assertEquals(700, density.normalTimerWorldHeight(1400, false, compact))
        assertEquals(875, density.normalTimerWorldHeight(1751, false, compact))
        // Tall phone: the controls need no more than 352dp at the regular font size.
        assertEquals(1300, density.normalTimerWorldHeight(2180, false, compact))
        // Large font returns room to controls, rather than borrowing more from them.
        assertEquals(1090, androidx.compose.ui.unit.Density(2.5f, 2f).normalTimerWorldHeight(2180, false, compact))
        // Short large-type phone: allow controls more than half the height while preserving the scene.
        assertEquals(560, androidx.compose.ui.unit.Density(2.5f, 2f).normalTimerWorldHeight(1400, false, compact))
        assertTrue(compactTimerWorkbench(338.dp, 2f))
        assertFalse(compactTimerWorkbench(352.dp, 1f))
        // A portrait tablet keeps the existing split and landscape spans the complete height.
        assertEquals(1090, density.normalTimerWorldHeight(2181, false, NativeWindowClass.TABLET_PORTRAIT))
        assertEquals(980, density.normalTimerWorldHeight(980, true, NativeWindowClass.PHONE_LANDSCAPE))
    }

    @Test
    fun supplementalBlueprintsGroupIntoFortyCollapsedCollectionsIncludingTravellersAtlas() {
        val catalog = BuiltinBlueprintCatalog.load()
        val library = NativeBlueprintLibrary(items = catalog.entries.map {
            NativeBlueprintItem(it.id, it.displayName, it.description, it.category, localized = true)
        })
        val sections = library.selectableSections()
        assertEquals(listOf("native", "user"), sections.map { it.key })
        val originals = sections.first()
        assertEquals("原生蓝图", originals.label)
        assertTrue(originals.defaultExpanded)
        assertEquals(215, originals.items.size)
        assertEquals(originals.items.map { it.id }.sorted(), originals.collections.flatMap { it.items }.map { it.id }.sorted())
        val expectedCollections = linkedMapOf(
            "native/founding" to 7,
            "native/bottle" to 6,
            "native/redrock" to 5,
            "native/snowline" to 5,
            "native/tidal" to 12,
            "native/woodland" to 5,
            "native/friends" to 16,
            "native/hakimi-catcafe" to 3,
            "native/hakimi-astral" to 3,
            "native/hakimi-bamboo" to 3,
        )
        for (key in listOf(
            "huizhou", "vermilion", "lotus", "cobalt", "silk", "sunhigh", "marble", "whale", "tulip", "hazel",
            "iris", "brass", "express", "metro", "sunset", "concrete", "whitesail", "starclub", "mycelium", "baroque",
            "elftree", "crystal", "skycraft", "abyss", "lunar", "origami", "stationery", "fairground", "seashell", "neonport",
        )) {
            expectedCollections["native/atlas-$key"] = 5
        }
        assertEquals(expectedCollections, originals.collections.associate { it.key to it.items.size })
        assertEquals(45, library.librarySections().single { it.key == "daily" }.items.size)
        assertTrue(originals.collections.none { it.defaultExpanded })
        val founding = originals.collections.single { it.key == "native/founding" }
        assertEquals("村史第一卷", founding.label)
        assertTrue(founding.items.any { it.id == "builtin-small-workshop" })
        assertEquals(1, founding.items.count { it.id == BuiltinBlueprintCatalog.QUESTION_MARK_ID })
        assertEquals(setOf("村口驿站", "桥头杂货铺", "石墩粮仓"),
            founding.items.filter { it.id.startsWith("builtin-local-founding-") }.map { it.displayName }.toSet())
        val defaultId = NativeBlueprintLibrary.DEFAULT_PROJECT_BLUEPRINT_ID
        assertEquals("微缩瓶景·樱落庭灯", originals.collections.single { it.key == "native/bottle" }.items.single { it.id == defaultId }.displayName)
        assertEquals(listOf("native", "user", "daily", "holiday", "birthday"), library.librarySections().map { it.key })
        assertFalse(library.librarySections().first().defaultExpanded)
    }

    @Test
    fun christmasTreeBlueprintIsCleanedAndGrounded() {
        val catalog = BuiltinBlueprintCatalog.load()
        val entry = catalog.find("builtin-local-dieight-christmas-tree")!!
        assertEquals(541, entry.voxelCount)
        assertEquals(0L, entry.bounds.minY)
        assertEquals(18L, entry.bounds.maxY)
        val voxels = catalog.content(entry.id).json().getJSONArray("voxels")
        val forbidden = setOf(
            "minecraft:grass_block",
            "minecraft:dirt",
            "minecraft:brick_wall",
            "minecraft:pink_petals",
            "minecraft:cherry_sign",
            "minecraft:cherry_wall_sign",
            "minecraft:cherry_stairs",
            "minecraft:stripped_cherry_log",
            "minecraft:cherry_trapdoor",
        )
        var y0Campfires = 0
        var y0Lanterns = 0
        var y0Chests = 0
        var y0Trunk = 0
        for (i in 0 until voxels.length()) {
            val v = voxels.getJSONObject(i)
            val blockId = v.getString("sourceBlockId")
            assertFalse("Unexpected residual block $blockId", blockId in forbidden)
            if (v.getInt("y") == 0) {
                when (blockId) {
                    "minecraft:campfire" -> y0Campfires++
                    "minecraft:lantern" -> y0Lanterns++
                    "minecraft:chest" -> y0Chests++
                    "minecraft:spruce_log" -> y0Trunk++
                }
            }
        }
        assertEquals(1, y0Trunk)
        assertEquals(4, y0Campfires)
        assertEquals(4, y0Lanterns)
        assertEquals(3, y0Chests)
    }
}
