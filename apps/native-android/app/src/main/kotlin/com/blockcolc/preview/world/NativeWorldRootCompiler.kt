package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException
import kotlin.math.*

/** Static terrain/scenery owns its material and geometry caches. It never
 * shares a mutable compiler with building/entity preparation. */
internal class NativeWorldRootCompiler {
    private val materials=NativeOriginalMaterials()
    private val originals=NativeOriginalPackets(materials)
    private val compiler=OriginalStructureCompiler()
    private val identity=FloatBuffer.wrap(FloatArray(16){BlockTransform.IDENTITY[it].toFloat()}).asReadOnlyBuffer()
    private var resourceAssets:NativeResourceWorldAssets?=null
    private var resourceCompiler:NativeResourceStructureCompiler?=null
    private var resourcePackets:NativeResourcePackets?=null
    private fun check(cancelled:()->Boolean){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Static world packing superseded")}
    fun prepare(world:WorldTerrainPlan,state:NativeSurfaceState,assets:NativeResourceWorldAssets?,retainManifest:Boolean,
        compactTerrain:Boolean,cancelled:()->Boolean):NativePacketSource {
        if(resourceAssets!==assets){
            resourceCompiler?.clear();resourceAssets=assets
            resourceCompiler=assets?.let{NativeResourceStructureCompiler(it.stack,it.textures,it.palette,specials=it.specials)}
            resourcePackets=assets?.let{NativeResourcePackets(it.textures)}
        }
        return build(world,state,retainManifest,compactTerrain,cancelled)
    }
    private fun build(world:WorldTerrainPlan,state:NativeSurfaceState,retainManifest:Boolean,
        compactTerrain:Boolean,cancelled:()->Boolean):NativePacketSource {
        val target=NativePacketBuilder("world",retainManifest=retainManifest);val coast=world.input.spatial.environment==WorldEnvironment.COAST
        val chunks=NativePlanarGeometry.terrainChunks(world.terrain,cancelled,compactOpaqueTops=compactTerrain,
            compactFlatOcean=resourceAssets==null&&world.input.spatial.environment==WorldEnvironment.OCEAN,
            mergeCliffs=compactTerrain)
        for(chunk in chunks){check(cancelled)
            val surface=resourceAssets?.terrain?.material(chunk.material,state,chunk.side)
                ?:materials.terrain(chunk.material,state,coast,world.input.spatial.environment!=WorldEnvironment.FLOATING,chunk.side)
            target.add(chunk.geometry,surface,identity,
                castShadow=chunk.material!=TerrainMaterial.WATER||world.input.spatial.environment==WorldEnvironment.FLOATING,receiveShadow=true)
        }
        appendStyledRoads(target, world, state, cancelled)
        fun worldVoxels(object_:SceneryObject,voxels:List<RenderVoxel>)=voxels.map{it.copy(x=it.x+object_.x,y=it.y+object_.y,z=it.z+object_.z)}
        fun append(voxels:List<RenderVoxel>,id:String,lod:SceneryLod?=null,neighbors:List<RenderVoxel> = voxels,shared:StaticStructurePreparation?=null,cubeContacts:Boolean=false){
            if(voxels.isEmpty())return;check(cancelled)
            val recipe=shared?.prepare(voxels,"${world.sceneryKey}:$id",cancelled)?:BuildingPreparation.staticStructure(voxels,"${world.sceneryKey}:$id",neighbors,cancelled)
            // External models decide membership before original fallback.
            val mesh=if(resourceCompiler==null)compiler.compile(recipe,cancelled=cancelled)else null
            appendStructure(target,"world",recipe,mesh,NativeStructurePlacement(BlockPoint(0.0,0.0,0.0)),state,lod=lod,cubeContacts=cubeContacts,cancelled=cancelled)
        }
        val scenery=world.scenery.objects
        // Compact spatial batches retain every tree and its real voxel shadow,
        // while avoiding one draw set per individual decorative tree.
        // The generation-local translated tree list/index can be retired
        // before landmark preparation, including on unoptimized Android ART.
        fun appendTrees(){
            val trees=scenery.filter{it.role==SceneryRole.TREE}.flatMap{worldVoxels(it,it.blocks.voxels)}
            val chunk=if(compactTerrain)256 else 64
            val treeGroups=trees.groupBy{floor(it.x/chunk).toLong() to floor(it.z/chunk).toLong()}
            val treeField=if(trees.isEmpty())null else StaticStructurePreparation(trees,cancelled)
            for((index,group)in treeGroups.values.withIndex()){append(group,"trees:$index",shared=treeField,cubeContacts=compactTerrain)}
        }
        appendTrees()
        val gardens=scenery.filter{it.role==SceneryRole.GARDEN&&it.blocks.voxels.size==it.blocks.distantVoxels.size}
        append(gardens.flatMap{worldVoxels(it,it.blocks.voxels)},"gardens")
        val landmarks=scenery.filter{it.role!=SceneryRole.TREE&&it.role!=SceneryRole.GARDEN}
        append(landmarks.flatMap{worldVoxels(it,it.blocks.distantVoxels)},"landmark-silhouettes")
        for(object_ in scenery)if(object_.role!=SceneryRole.TREE&&object_ !in gardens){
            val lod=SceneryLod(object_.id,"full",Point3(object_.x.toFloat(),(object_.y+3).toFloat(),object_.z.toFloat()),max(object_.width,object_.depth).toFloat())
            val detail=if(object_.role==SceneryRole.GARDEN)object_.blocks.voxels else object_.blocks.detail()
            append(worldVoxels(object_,detail),object_.id,lod,worldVoxels(object_,object_.blocks.voxels))
        }
        check(cancelled);return target.build(cancelled)
    }
    private fun appendStyledRoads(
        target:NativePacketBuilder,
        world:WorldTerrainPlan,
        state:NativeSurfaceState,
        cancelled:()->Boolean,
    ) {
        val network=world.input.spatial.roadNetwork
        val style=network.style
        val cells=world.input.spatial.roads
        if(cells.isEmpty())return
        val surfaces=world.surfaces
        val hasWaterBridge=cells.any { surfaces.sample(it.x.toDouble(),it.z.toDouble())?.water==true }
        val hasTerrainEdits=world.input.spatial.terrainEdits.isNotEmpty()
        if(!hasWaterBridge && !hasTerrainEdits && network.lamps.isEmpty()) {
            NativePlanarGeometry.roads(world.input.spatial.roadGeometry,cancelled)?.let {
                target.add(it,materials.path(state,style),identity,castShadow=false)
            }
            return
        }
        val cellSet=cells.toHashSet()
        val dryCoords=ArrayList<Double>(cells.size*12)
        val dryIndices=ArrayList<Int>(cells.size*6)
        val deckBoxes=ArrayList<BlockTransform>()
        val trimBoxes=ArrayList<BlockTransform>()
        val stepBoxes=ArrayList<BlockTransform>()
        val lampPosts=ArrayList<BlockTransform>()
        val lampGlobes=ArrayList<BlockTransform>()
        val dryHeights=HashMap<RoadCell,Double>(cells.size)

        fun boxMatrix(x:Double,y:Double,z:Double,w:Double,h:Double,d:Double)=BlockTransform.fromElements(doubleArrayOf(
            w,0.0,0.0,0.0, 0.0,h,0.0,0.0, 0.0,0.0,d,0.0, x,y,z,1.0,
        ))
        for((idx,cell) in cells.withIndex()) {
            if(idx%128==0)check(cancelled)
            val s=surfaces.sample(cell.x.toDouble(),cell.z.toDouble())
            if(s!=null && s.water) {
                val deckY=s.supportY+0.68
                deckBoxes+=boxMatrix(cell.x.toDouble(),deckY,cell.z.toDouble(),1.0,0.16,1.0)
                // Side rails along water-facing bridge edges
                if(RoadCell(cell.x-1,cell.z) !in cellSet) trimBoxes+=boxMatrix(cell.x-0.44,deckY+0.26,cell.z.toDouble(),0.12,0.38,1.0)
                if(RoadCell(cell.x+1,cell.z) !in cellSet) trimBoxes+=boxMatrix(cell.x+0.44,deckY+0.26,cell.z.toDouble(),0.12,0.38,1.0)
                if(RoadCell(cell.x,cell.z-1) !in cellSet) trimBoxes+=boxMatrix(cell.x.toDouble(),deckY+0.26,cell.z-0.44,1.0,0.38,0.12)
                if(RoadCell(cell.x,cell.z+1) !in cellSet) trimBoxes+=boxMatrix(cell.x.toDouble(),deckY+0.26,cell.z+0.44,1.0,0.38,0.12)
                // Support piers every 3 cells along the span
                if((cell.x+cell.z).mod(3)==0) {
                    trimBoxes+=boxMatrix(cell.x.toDouble(),deckY-1.15,cell.z.toDouble(),0.28,2.2,0.28)
                }
            } else {
                val y=(s?.supportY ?: SettlementSupport.groundHeightAt(
                    cell.x.toDouble(),cell.z.toDouble(),world.input.spatial.environment,
                    world.input.spatial.village.placements,world.input.spatial.village.pads
                )) + 0.045
                dryHeights[cell]=y
                val v=dryCoords.size/3
                val x=cell.x.toDouble();val z=cell.z.toDouble()
                dryCoords+=x-0.49;dryCoords+=y;dryCoords+=z-0.49
                dryCoords+=x-0.49;dryCoords+=y;dryCoords+=z+0.49
                dryCoords+=x+0.49;dryCoords+=y;dryCoords+=z+0.49
                dryCoords+=x+0.49;dryCoords+=y;dryCoords+=z-0.49
                dryIndices+=v;dryIndices+=v+1;dryIndices+=v+2
                dryIndices+=v;dryIndices+=v+2;dryIndices+=v+3
            }
        }
        // Stepped risers between neighboring dry road cells with height differences
        for((cell,y) in dryHeights) {
            val lowestNeighbor=listOf(
                RoadCell(cell.x-1,cell.z),RoadCell(cell.x+1,cell.z),
                RoadCell(cell.x,cell.z-1),RoadCell(cell.x,cell.z+1),
            ).mapNotNull { dryHeights[it] }.minOrNull() ?: continue
            val drop=y-lowestNeighbor
            if(drop in 0.25..4.0) {
                stepBoxes+=boxMatrix(cell.x.toDouble(),y-drop/2.0-0.02,cell.z.toDouble(),0.98,drop,0.98)
            }
        }
        if(dryCoords.isNotEmpty()) {
            val coordsArr=DoubleArray(dryCoords.size){dryCoords[it]}
            val indicesArr=IntArray(dryIndices.size){dryIndices[it]}
            val customGeo=SettlementSupport.customRoads(coordsArr,indicesArr,dryHeights.size)
            NativePlanarGeometry.roads(customGeo,cancelled)?.let {
                target.add(it,materials.path(state,style),identity,castShadow=false)
            }
        }
        // Main-avenue streetlamps (warm night-aware lanterns)
        for(lamp in network.lamps) {
            val s=surfaces.sample(lamp.x.toDouble(),lamp.z.toDouble()) ?: continue
            if(s.water) continue
            val baseY=s.supportY
            lampPosts+=boxMatrix(lamp.x.toDouble(),baseY+1.25,lamp.z.toDouble(),0.22,2.5,0.22)
            lampPosts+=boxMatrix(lamp.x.toDouble(),baseY+2.58,lamp.z.toDouble(),0.48,0.14,0.48)
            lampGlobes+=boxMatrix(lamp.x.toDouble(),baseY+2.36,lamp.z.toDouble(),0.36,0.36,0.36)
        }
        val cube=CuboidGeometry.create()
        fun emitBoxes(list:List<BlockTransform>,mat:NativeRenderMaterial,castShadow:Boolean) {
            if(list.isEmpty())return
            val buf=FloatArray(list.size*16)
            list.forEachIndexed { i,m -> repeat(16){ buf[i*16+it]=m[it].toFloat() } }
            target.add(cube,mat,FloatBuffer.wrap(buf),castShadow=castShadow,receiveShadow=true)
        }
        val deckColor=if(style=="slate") 0x6f7a84 else 0x9f7448
        val trimColor=if(style=="slate") 0x4b535b else 0x65452b
        val stepColor=when(style){"boardwalk"->0x7d5938;"dirt"->0x72593f;"slate"->0x4f5962;else->0x7d715c}
        emitBoxes(deckBoxes,NativeRenderMaterial(color=LinearRgb.fromSrgb(deckColor),roughness=.86f),castShadow=true)
        emitBoxes(trimBoxes,NativeRenderMaterial(color=LinearRgb.fromSrgb(trimColor),roughness=.9f),castShadow=true)
        emitBoxes(stepBoxes,NativeRenderMaterial(color=LinearRgb.fromSrgb(stepColor),roughness=.92f),castShadow=false)
        emitBoxes(lampPosts,NativeRenderMaterial(color=LinearRgb.fromSrgb(0x3a3e42),roughness=.75f,metalness=.25f),castShadow=true)
        if(lampGlobes.isNotEmpty()) {
            val warm=LinearRgb.fromSrgb(0xffd27a)
            val lampMat=NativeRenderMaterial(
                color=warm,
                emission=warm,
                emissionStrength=max(0.25f,state.nightFactor*2.4f),
                environment=NativeMaterialBinding(null,2.4f),
            )
            emitBoxes(lampGlobes,lampMat,castShadow=false)
        }
    }

    private fun appendStructure(target:NativePacketBuilder,owner:String,recipe:BuildingInputRecipe,original:OriginalStructure?,placement:NativeStructurePlacement,
        state:NativeSurfaceState,weathering:Double=0.0,excluded:Set<Int> = emptySet(),lod:SceneryLod?=null,origin:BlockPoint=original?.origin?:BlockPoint(0.0,0.0,0.0),cubeContacts:Boolean=false,cancelled:()->Boolean){
        val pack=resourceCompiler
        val contacts = recipe.intact.takeIf { cubeContacts }
        if(pack==null){originals.append(target,original?:compiler.compile(recipe,origin,cancelled),placement,state,weathering,lod,excluded,cancelled,cubeContacts=contacts,memberVoxels=recipe.intact);return}
        val resource=try{
            pack.compile(recipe,origin,cancelled,excluded,cullOccludedCubes=cubeContacts)
        } catch(error:IllegalArgumentException) {
            val msg=error.message.orEmpty()
            if(!msg.contains("budget",ignoreCase=true)&&!msg.contains("exceeds",ignoreCase=true))throw error
            originals.append(target,original?:compiler.compile(recipe,origin,cancelled),placement,state,weathering,lod,excluded,cancelled,cubeContacts=contacts,memberVoxels=recipe.intact)
            return
        }
        // Static entity bodies still use their explicit renderer route. Model
        // replacement must not erase an overlay's metadata or duplicate a body.
        val reserved=excluded
        check(resource.acceptedMembers.none{it in reserved})
        resourcePackets!!.append(target,owner,resource,placement,state,weathering,lod,cancelled)
        val fallback=compiler.compile(recipe,origin,cancelled,NativeSourceIndices.unionView(resource.acceptedMembers,excluded),resource.fluids?.plan?.acceptedFree.orEmpty(),resource.fluids?.plan?.acceptedWaterlogged.orEmpty())
        originals.append(target,fallback,placement,state,weathering,lod,cancelled=cancelled,cubeContacts=contacts,memberVoxels=recipe.intact)
    }
    fun clear(){compiler.clear();materials.clear();resourceCompiler?.clear();resourceCompiler=null;resourcePackets=null;resourceAssets=null}
}
