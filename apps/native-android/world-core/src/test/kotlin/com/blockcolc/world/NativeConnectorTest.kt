package com.blockcolc.world

import com.blockcolc.world.generation.*
import com.blockcolc.world.resource.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class NativeConnectorTest {
    private fun v(name:String,x:Int=0,y:Int=0,z:Int=0,state:Map<String,String>?=null)=
        RenderVoxel(x.toDouble(),y.toDouble(),z.toDouble(),"wood",0,"minecraft:$name",state)
    private val none=mapOf("north" to "false","east" to "false","south" to "false","west" to "false","waterlogged" to "false")
    @Test fun missingStatesUseOnlyCompatibleSourceNeighborsWithoutOverridingSuppliedStates() {
        fun state(neighbor:RenderVoxel)=BuildingPreparation.pistonDisplay(listOf(v("oak_fence"),neighbor)).voxels[0].sourceBlockState
        assertEquals(none,state(v("spruce_fence",y=1)))
        assertEquals(none,state(v("nether_brick_fence",x=1)))
        assertEquals(none,state(v("spruce_fence",x=1,state=none)))
        assertEquals(none,state(v("oak_fence_gate",x=1,state=mapOf("facing" to "east"))))
        assertEquals(none,state(v("unknown_planks",x=1)))
        assertEquals(none+("north" to "true"),state(v("spruce_planks",z= -1)))
        assertEquals(none+("east" to "true"),state(v("spruce_fence",x=1)))
        assertEquals(none+("east" to "true"),state(v("oak_fence_gate",x=1,state=mapOf("facing" to "north"))))
        val declared=v("glass_pane",z= -1,state=none)
        val src=listOf(v("glass_pane"),v("iron_bars",x= -1),v("stone_brick_wall",x=1,state=mapOf("west" to "low")),declared)
        val out=BuildingPreparation.pistonDisplay(src).voxels
        assertEquals(none+("west" to "true")+("east" to "true"),out[0].sourceBlockState)
        assertEquals(none+("east" to "true"),out[1].sourceBlockState);assertSame(declared,out[3]);assertNull(src[0].sourceBlockState)
    }
    @Test fun realGalleryAndBuildingInputsKeepFencePillarsAndConnectionsWithoutEditingTheCatalog() {
        val catalog=BuiltinBlueprintCatalog.load()
        val porch=BlueprintSnapshot.read(catalog.content("builtin-local-founding-post-house").json())
        val grain=BlueprintSnapshot.read(catalog.content("builtin-local-founding-granary").json())
        val shapes=OriginalBlockShapes()
        for((bp,expected) in listOf(porch to none, grain to (none+("south" to "true")))){
            val source=bp.voxels.first{it.sourceBlockId=="minecraft:spruce_fence" && it.sourceBlockState==null}
            val actual=BuildingPreparation.prepare(bp,"plot",source.buildOrder,10000).intact.single{it.x==source.x && it.y==source.y && it.z==source.z}
            assertEquals(expected,actual.sourceBlockState);assertNull(source.sourceBlockState)
            val shape=shapes.plan(actual)
            assertEquals(OriginalShapeFamily.FENCE,shape.family);assertEquals(-.5,shape.boxes[0].min.y,0.0);assertEquals(.5,shape.boxes[0].max.y,0.0)
            assertEquals(.25,shape.boxes[0].max.x-shape.boxes[0].min.x,0.0)
            if(bp===grain)assertEquals(listOf(6/16.0-.5 to 9/16.0-.5,12/16.0-.5 to 15/16.0-.5),shape.boxes.filter{it.max.z==.5}.map{it.min.y to it.max.y})
        }
    }
    @Test fun galleryAtlasAndPackMesherSeeTheSameInferredSouthArmOnTheGranary() {
        val rows=JSONObject(javaClass.getResource("/native-resource-geometry-oracle.json")!!.readText()).getJSONArray("cases")
        val input=Base64.getDecoder().decode((0 until rows.length()).map{rows.getJSONObject(it)}.first{it.getString("name")=="simple"}.getString("zip"))
        val buffer=ByteArrayOutputStream()
        ZipInputStream(input.inputStream()).use { src->ZipOutputStream(buffer).use { dst->
            while(true){val entry=src.nextEntry?:break;val bytes=src.readBytes()
                if(entry.name=="assets/minecraft/blockstates/test.json"){
                    val variants=JSONObject(String(bytes)).getJSONObject("variants");val model=variants.getJSONObject(variants.keys().next()).getString("model")
                    dst.putNextEntry(ZipEntry("assets/minecraft/blockstates/spruce_fence.json"))
                    dst.write(JSONObject().put("variants",JSONObject().put("south=true",JSONObject().put("model",model))).toString().toByteArray())
                }else {dst.putNextEntry(ZipEntry(entry.name));dst.write(bytes)};dst.closeEntry()
            }
        }}
        val bp=BlueprintSnapshot.read(BuiltinBlueprintCatalog.load().content("builtin-local-founding-granary").json())
        NativeResourceArchive.from(buffer.toByteArray()).use { archive->
            val stack=ResourcePackStack.of(ResourcePackAssets.prepare(archive))
            val ids=NativeBlueprintPreviewScene.textureIds(bp,stack)
            assertTrue("south=true variant contributes its texture to the preview",ids.isNotEmpty())
            val assets=NativeResourceWorldAssets.prepare(stack,ids)
            val compiler=NativeResourceStructureCompiler(stack,assets.textures,assets.palette)
            try {
                val recipe=BuildingPreparation.prepare(bp,"gallery",10000,10000)
                val fence=recipe.intact.indices.filter{recipe.intact[it].sourceBlockId=="minecraft:spruce_fence"}
                assertEquals(2,fence.size);assertTrue(compiler.compile(recipe).acceptedMembers.containsAll(fence))
            }finally{compiler.clear()}
        }
    }
}
