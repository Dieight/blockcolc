package com.blockcolc.preview.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.blueprints.NativeBlueprintItem
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.blueprints.SUPPLEMENTAL_BLUEPRINT_COLLECTIONS
import com.blockcolc.preview.blueprints.supplementalBlueprintCollection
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
    fun supplementalBlueprintsGroupIntoNineCollapsedCollectionsAndIncludeHakimiBuilds() {
        val catalog = BuiltinBlueprintCatalog.load()
        val supplemental = catalog.entries.filter { it.category == "supplemental" }
        assertEquals(58, supplemental.size)

        val counts = supplemental.groupingBy { supplementalBlueprintCollection(it.id) }.eachCount()
        assertEquals(
            mapOf(
                "bottle" to 6,
                "redrock" to 5,
                "snowline" to 5,
                "tidal" to 12,
                "woodland" to 5,
                "friends" to 16,
                "hakimi-catcafe" to 3,
                "hakimi-astral" to 3,
                "hakimi-bamboo" to 3,
            ),
            counts,
        )

        val library = NativeBlueprintLibrary(
            items = catalog.entries.map {
                NativeBlueprintItem(it.id, it.displayName, it.description, it.category, localized = true)
            },
        )
        val selectableSections = library.selectableSections()
        assertTrue(selectableSections.first { it.key == "native" }.defaultExpanded)
        for ((colKey, colLabel) in SUPPLEMENTAL_BLUEPRINT_COLLECTIONS) {
            val section = selectableSections.single { it.key == "supplemental/$colKey" }
            assertEquals(colLabel, section.label)
            assertFalse("Supplemental collection $colKey must be collapsed by default", section.defaultExpanded)
            assertEquals(counts[colKey], section.items.size)
        }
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
