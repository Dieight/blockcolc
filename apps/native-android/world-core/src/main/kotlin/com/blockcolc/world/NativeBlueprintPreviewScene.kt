package com.blockcolc.world

import com.blockcolc.world.generation.*
import com.blockcolc.world.resource.*
import java.util.concurrent.CancellationException
import kotlin.math.*

/** Isolated complete-building scene shared by creation and the catalogue,
 * presented on the Single-Building architectural maquette plinth under calm
 * studio lighting matching the app's gallery canvas. It takes only source
 * values: no domain project, repository, actor, terrain cache, animals or
 * permanent world identity can be read or changed by a preview. */
/** Specimen-bottle & shallow-relief diorama blueprints read best straight-on
 * near eye level, while remaining freely rotatable across 0°..64° pitch. */
fun isFrontalDioramaBlueprint(id:String?):Boolean =
    id==BuiltinBlueprintCatalog.QUESTION_MARK_ID || id?.startsWith("builtin-local-bottle-")==true

class NativeBlueprintPreviewScene(private val rasterizer:NativeSignRasterizer?=null) {
    private val materials=NativeOriginalMaterials()
    private val originals=NativeOriginalPackets(materials)
    private val compiler=OriginalStructureCompiler()
    private val entities=NativeStaticBlockEntities(rasterizer)
    private val clouds=NativeCloudCompiler()
    fun prepare(
        blueprint:BlueprintSnapshot,
        dark:Boolean,
        aspect:Double,
        resources:NativeResourceWorldAssets?=null,
        cancelled:()->Boolean={false},
        completion:Int=10000,
        revision:Long=0,
        showOutline:Boolean=false,
    ):NativeGeneratedScene {
        fun check(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Preview preparation cancelled")}
        check()
        val b=blueprint.bounds
        val width=(b.maxX-b.minX+1).toDouble()
        val depth=(b.maxZ-b.minZ+1).toDouble()
        val height=(b.maxY-b.minY+1).toDouble()
        val frontal=isFrontalDioramaBlueprint(blueprint.id)
        val clampedCompletion=completion.coerceIn(0,10000)
        val recipe=BuildingPreparation.prepare(blueprint,"blueprint-preview",clampedCompletion,10000,cancelled)
        val origin=BlockPoint(b.minX.toDouble(),b.minY.toDouble(),b.minZ.toDouble())
        val padMargin=if(frontal)1 else 2
        val hx=(ceil(width/2.0).toInt()+padMargin).coerceIn(if(frontal)3 else 4,34)
        val hz=(ceil(depth/2.0).toInt()+padMargin).coerceIn(if(frontal)2 else 4,34)
        val cx=(b.minX+b.maxX)/2.0
        val cz=(b.minZ+b.maxZ)/2.0
        val placement=NativeStructurePlacement(BlockPoint(0.0,-b.minY.toDouble(),0.0),0.0,Position2(-cx,-cz))

        val padWidth=(hx*2+1).toDouble()
        val padDepth=(hz*2+1).toDouble()
        val sceneWidth=max(padWidth,width)
        val sceneDepth=max(padDepth,depth)
        val target=BlockPoint(0.0,if(frontal)max(1.2,height*0.48) else max(1.2,height*0.42),0.0)
        val halfY=max(target.y+2.5,height-target.y)
        val framing=if(frontal)max(SourceCamera.MIN_FRAMING_RADIUS,max(sceneWidth*0.54,(height+2.0)*0.52))
            else max(5.5,sqrt((sceneWidth/2.0).pow(2)+(sceneDepth/2.0).pow(2)+halfY.pow(2)))
        val fov=if(frontal)28.0 else 36.0
        val fit=framing/sin(min(fov*PI/180,2*atan(tan(fov*PI/360)*max(.1,aspect)))/2)*1.04
        val pitch=if(frontal)3.0*PI/180 else 34*PI/180
        val azimuth=if(frontal)PI/2 else PI/4
        val extent=max(sceneWidth,sceneDepth)*1.4
        val camera=NativeSceneCamera(
            target,
            BlockPoint(fit*cos(pitch)*cos(azimuth),target.y+fit*sin(pitch),fit*cos(pitch)*sin(azimuth)),
            fit,
            fov,
            SourceCamera(framing,listOf(listOf(-extent,-6.0,-extent),listOf(extent,height+10.0,extent)),max(120.0,fit+framing*2.5),.9,.98,1.02,1.0),
            aspect,
            preview=true,
            defaultPitch=if(frontal)3.0*PI/180 else 38*PI/180,
            defaultAzimuth=azimuth,
            minPitch=0.0,
        )

        // Studio maquette lighting: matches the app's gallery paper/obsidian
        // canvas seamlessly while preserving local Light/Dark theme isolation.
        fun rgb(hex:Int)=LinearRgb.fromSrgb(hex).let{listOf(it.red,it.green,it.blue)}
        val clearHex=if(dark)0x0B0D0C else 0xF6F5F1
        val rawDir=listOf(-0.52,-0.74,-0.42);val dirLen=sqrt(rawDir.sumOf{it*it})
        val keyDir=rawDir.map{(it/dirLen).toFloat()}
        val keyRgb=rgb(if(dark)0xE8EEF2 else 0xFFF7EA)
        val hemiSky=rgb(if(dark)0xA4B8CC else 0xFAF8F2)
        val hemiGround=rgb(if(dark)0x2B332F else 0xCFCBC1)
        val lights=listOf(
            SourceLight("DirectionalLight",keyRgb,if(dark)1.62f else 1.88f,keyDir,listOf(0f,0f,0f),true,listOf(0f,0f,0f),0f,0.012f),
            SourceLight("HemisphereLight",hemiSky,if(dark)1.32f else 1.24f,listOf(0f,1f,0f),listOf(0f,0f,0f),false,hemiGround,0f,0f),
        )
        val lighting=SourceLighting(
            exposure=if(dark)1.28f else 1.18f,
            clearColor=rgb(clearHex),
            lights=lights,
            shadowsEnabled=true,
            pending=emptyList(),
            fog=null,
        )
        val quality=NativeLightingQuality.BALANCED
        val state=NativeSurfaceState(
            SurfaceEffects(keyDir.map{-it},keyRgb,rgb(quality.coolColor),quality.faceContrast,0f),
            NightField.NONE,
            if(dark)0.22f else 0f,
            quality.ambientOcclusion,
            1f,
            1f,
        )

        val plinthVoxels=buildMaquettePlinth(hx,hz,dark)
        val plinthOrigin=BlockPoint(0.0,0.0,0.0)
        val plinthPose=NativeStructurePlacement(BlockPoint(0.0,0.0,0.0))
        val plinthRecipe=BuildingPreparation.staticStructure(plinthVoxels,"preview-plinth:${hx}x${hz}:$dark",cancelled=cancelled)
        val root=NativePacketBuilder("world")
        originals.append(root,compiler.compile(plinthRecipe,plinthOrigin,cancelled),plinthPose,state,cancelled=cancelled)

        val owner="building:blueprint-preview"
        val builder=NativePacketBuilder(owner)
        if((!showOutline||clampedCompletion>0)&&recipe.intact.isNotEmpty()){
            val plan=entities.prepare(listOf(NativeBlockEntityRequest(owner,recipe.intact)),cancelled).getValue(owner)
            if(resources!=null){
                val external=NativeResourceStructureCompiler(resources.stack,resources.textures,resources.palette)
                try{
                    val adopted=external.compile(recipe,origin,cancelled,plan.replacedIndices)
                    NativeResourcePackets(resources.textures).append(builder,owner,adopted,placement,state,cancelled=cancelled)
                    val fallback=compiler.compile(recipe,origin,cancelled,adopted.acceptedMembers+plan.replacedIndices)
                    originals.append(builder,fallback,placement,state,cancelled=cancelled)
                }finally{external.clear()}
            }else originals.append(builder,compiler.compile(recipe,origin,cancelled,plan.replacedIndices),placement,state,cancelled=cancelled)
            entities.append(builder,plan,origin,placement,cancelled)
        }
        if(showOutline&&clampedCompletion<10000){
            appendBlueprintOutline(builder,width,height,depth,dark)
        }

        val clearWeather=NativeWeather("2026-01-01",NativeWeatherKind.CLEAR,false,1,0,0.0,0,0,0.0,0.0)
        val cloud=clouds.prepare(
            NativeCloudContext(NativeCloudView(padWidth*2.0,padDepth*2.0,padWidth*3.0,padDepth*3.0,padWidth*2.0,padDepth*2.0,preview=true),0.0,0.0,max(14.0,height+8.0)),
            clearWeather,
            0.0,
            cancelled,
        )
        check()
        return NativeGeneratedScene(
            listOf(root.build(cancelled),builder.build(cancelled),cloud.source),
            lighting,
            SourcePost.NONE.copy(direct=true,samples=4),
            camera,
            0,
            revision,
            state,
            LinearRgb.fromSrgb(0xFFFFFF),
            null,
            null,
        )
    }

    /** Crisp 12-edge architectural blueprint wireframe cage shown before completion in interactive demos. */
    private fun appendBlueprintOutline(builder:NativePacketBuilder,width:Double,height:Double,depth:Double,dark:Boolean){
        val t=0.14
        val hx=width/2.0+0.12;val hz=depth/2.0+0.12
        val y0=0.04;val y1=height+0.08
        val bars=ArrayList<DoubleArray>(12)
        fun bar(x:Double,y:Double,z:Double,sx:Double,sy:Double,sz:Double){
            bars+=doubleArrayOf(sx,0.0,0.0,0.0, 0.0,sy,0.0,0.0, 0.0,0.0,sz,0.0, x,y,z,1.0)
        }
        // 4 vertical corner posts
        for(sx in listOf(-hx,hx))for(sz in listOf(-hz,hz))bar(sx,(y0+y1)/2.0,sz,t,y1-y0,t)
        // 4 bottom & 4 top horizontal rails
        for(y in listOf(y0,y1)){
            for(sz in listOf(-hz,hz))bar(0.0,y,sz,hx*2.0+t,t,t)
            for(sx in listOf(-hx,hx))bar(sx,y,0.0,t,t,hz*2.0+t)
        }
        val data=FloatArray(bars.size*16)
        bars.forEachIndexed{i,m->repeat(16){data[i*16+it]=m[it].toFloat()}}
        val ink=LinearRgb.fromSrgb(if(dark)0x6FCE96 else 0x256244)
        val mat=NativeRenderMaterial(
            color=ink,
            emission=ink,
            emissionStrength=if(dark)0.9f else 0.35f,
            opacity=if(dark)0.52f else 0.42f,
            transparent=true,
            depthWrite=false,
            fog=false,
        )
        builder.add(CuboidGeometry.create(),mat,java.nio.FloatBuffer.wrap(data),castShadow=false,receiveShadow=false,priority=5)
    }
    private fun buildMaquettePlinth(hx:Int,hz:Int,dark:Boolean):List<RenderVoxel> {
        val out=ArrayList<RenderVoxel>()
        var order=0
        val topBlock=if(dark)"minecraft:deepslate_tiles" else "minecraft:quartz_block"
        val rimBlock=if(dark)"minecraft:polished_deepslate" else "minecraft:smooth_quartz"
        val baseBlock=if(dark)"minecraft:blackstone" else "minecraft:polished_andesite"
        for(x in -hx..hx)for(z in -hz..hz){
            val edge=abs(x)==hx||abs(z)==hz
            out+=RenderVoxel(x.toDouble(),-1.0,z.toDouble(),"stone",order++,if(edge)rimBlock else topBlock)
        }
        val bx=(hx-1).coerceAtLeast(2);val bz=(hz-1).coerceAtLeast(2)
        for(x in -bx..bx)for(z in -bz..bz){
            out+=RenderVoxel(x.toDouble(),-2.0,z.toDouble(),"stone",order++,baseBlock)
        }
        return out
    }
    fun clear(){compiler.clear();materials.clear();entities.clear();clouds.clear()}
    companion object {
        /** Include the exact weighted variants used by this source, while a
         * preview atlas decodes only its referenced textures, not an entire pack. */
        fun textureIds(blueprint:BlueprintSnapshot,stack:ResourcePackStack,cancelled:()->Boolean={false}):Set<String> {
            val resolver=stack.resolver();val seen=hashSetOf<Triple<String,Map<String,String>,ResourceBlockPosition?>>()
            val ids=linkedSetOf<String>()
            for((i,v)in BuildingPreparation.pistonDisplay(blueprint.voxels,cancelled).voxels.withIndex()){
                if(i%128==0&&(cancelled()||Thread.currentThread().isInterrupted))throw CancellationException("Preview atlas cancelled")
                val id=v.sourceBlockId?:continue;val state=stack.blocks.state(id)
                val weighted=state?.let{it.variants.any{part->part.choices.size>1}||it.multipart?.any{part->part.apply.size>1}==true}?:false
                val position=if(weighted)ResourceBlockPosition(v.x,v.y,v.z)else null
                if(!seen.add(Triple(id,v.sourceBlockState.orEmpty(),position)))continue
                when(val geometry=resolver.geometry(id,v.sourceBlockState.orEmpty(),position,cancelled)){
                    is ResourceBlockGeometry->geometry.elements.forEach{e->ids+=e.faces.values.map{it.texture}.filter{it in stack.textures}}
                    is ResourceBlockTextures->ids+=geometry.faces.values.filter{it in stack.textures}
                    else->Unit
                }
            };return ids
        }
    }
}
