package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import java.util.Collections
import java.util.TimeZone
import java.util.concurrent.CancellationException
import kotlin.math.*

enum class WorldDisplayNarrative(val wire:String) {
    SETTLEMENT("settlement"),SINGLE("single");
    companion object { fun fromWire(value:String)=if(value=="single")SINGLE else SETTLEMENT }
}

enum class SingleBuildingBackdrop(val wire:String) {
    MAQUETTE("maquette"),SKY("sky");
    companion object { fun fromWire(value:String)=if(value=="sky")SKY else MAQUETTE }
}

data class WorldRenderOptions(val time:Long,val zone:String=TimeZone.getDefault().id,val quality:NativeLightingQuality=NativeLightingQuality.HIGH,
    val aspect:Double=.75,val weather:NativeWeatherOverride?=null,val coordinates:NativeCoordinates?=null,val worldColor:SourceWorldColor=SourceWorldColor(),val atmosphere:NativeAtmosphereFacts?=null,
    val outlines:NativeOutlineVisibility=NativeOutlineVisibility.CURRENT,val resources:NativeResourceWorldAssets?=null,
    val narrative:WorldDisplayNarrative=WorldDisplayNarrative.SETTLEMENT,val singleBackdrop:SingleBuildingBackdrop=SingleBuildingBackdrop.MAQUETTE,
    val singleOwnerId:String?=null,val darkSurface:Boolean=false,val retainSurfaces:Boolean=false) {
    init {require(aspect.isFinite()&&aspect in .1..10.0&&zone in TimeZone.getAvailableIDs())}
}
class NativeWorldFrame(val identity:WorldRequestIdentity,val scene:NativeGeneratedScene,val environment:NativeEnvironmentSample,val spatialKey:String,
    val terrainKey:String,val sceneryKey:String,val pendingBlockEntities:Int,val environmentContext:NativeEnvironmentContext,
    val cloudContext:NativeCloudContext,val clouds:NativeCloudPrepared,val precipitationContext:NativePrecipitationContext,val precipitation:NativePrecipitationPrepared,
    val neighbourhood:Neighbourhood=Neighbourhood.EMPTY,val soundField:SettlementSoundField=SettlementSoundField.EMPTY,
    val plannerSurfaces:TerrainSurfaceTable?=null)

/** Generation-thread adapter. Root geometry survives title/note/progress-only
 * changes; every business building/reward keeps an independently replaceable
 * owner. CPU preparation never opens an engine or reads business storage. */
class NativeWorldPacketCompiler internal constructor(signRasterizer:NativeSignRasterizer?,private val allocator:NativePacketAllocator?,parallel:Boolean,
    private val staticWorldCache:AndroidStaticWorldCache?,private val paperWorldCache:AndroidStaticWorldCache?=null,
    private val compactGeometry:Boolean=true):AutoCloseable {
    constructor(signRasterizer:NativeSignRasterizer?=null,allocator:NativePacketAllocator?=null,parallel:Boolean=false):
        this(signRasterizer,allocator,parallel,null)
    private val preparation=WorldPacketPreparation(allocator,parallel)
    private var rootCompiler:NativeWorldRootCompiler?=null
    private val materials=NativeOriginalMaterials();private val originals=NativeOriginalPackets(materials);private val compiler=OriginalStructureCompiler()
    private val construction=NativeConstructionDetails(materials)
    private val constructionFeedback=NativeConstructionFeedback()
    private val picking=NativeWorldPickCompiler()
    private val entities=NativeStaticBlockEntities(signRasterizer)
    private val clouds=NativeCloudCompiler()
    private val precipitation=NativePrecipitationCompiler()
    private val sky=NativeSkyCompiler()
    private val lightning=NativeLightningCompiler()
    private val animals=WorldAnimalPreparation()
    private var resourceAssets:NativeResourceWorldAssets?=null
    private var resourceCompiler:NativeResourceStructureCompiler?=null
    private var resourcePackets:NativeResourcePackets?=null
    private var ground:Pair<String,NativePrecipitationGround>?=null
    private data class RootKey(val spatial:String,val terrain:String,val scenery:String,val state:NativeSurfaceState,val paper:Boolean)
    private var root:Pair<RootKey,NativePacketSource>?=null
    private var singlePlinth:Pair<String,NativePacketSource>?=null
    private var singleGround:Pair<String,NativePrecipitationGround>?=null
    // Preparation caches may evict/recreate an identical structure after a
    // cancelled or failed candidate. Reuse by its complete immutable input and
    // rebase origin, not the temporary geometry container's object identity.
    private data class OwnerKey(val structureKey:String,val origin:BlockPoint,val placement:NativeStructurePlacement,val weathering:Double,val state:NativeSurfaceState,val foundation:List<RenderVoxel> = emptyList(),val outline:Boolean=false,val entities:NativeStaticEntityPlan?=null,val paper:Boolean=false)
    private val owners=LinkedHashMap<String,Pair<OwnerKey,NativePacketSource>>()
    private fun placement(position:Position3,rotation:Double,offset:Position2)=NativeStructurePlacement(BlockPoint(position.x,position.y,position.z),rotation,offset)
    private val preparedResources=HashMap<String,NativeResourceStructure>()
    private val resourceFallbackOwners=HashSet<String>()
    private fun isResourceBudgetOverflow(error:IllegalArgumentException):Boolean {
        val msg=error.message?:return false
        return msg.contains("budget",ignoreCase=true)||msg.contains("exceeds",ignoreCase=true)
    }
    private fun isSceneBudgetOverflow(error:IllegalArgumentException):Boolean {
        val msg=error.message?:return false
        return msg=="Native instance budget"||msg=="Native geometry budget"||msg=="Native texture budget"||
            msg=="Native scene payload budget"||msg=="Native scene packet budget"||msg=="Native owner packet budget"
    }
    private fun entityRequest(owner:String,recipe:BuildingInputRecipe,geometry:OriginalStructure,cancelled:()->Boolean):NativeBlockEntityRequest {
        val resource=resourceCompiler?.let{pack->
            try{pack.compile(recipe,geometry.origin,cancelled,cullOccludedCubes=compactGeometry)}
            catch(error:IllegalArgumentException){
                if(!isResourceBudgetOverflow(error))throw error
                resourceFallbackOwners+=owner
                null
            }
        }
        if(resource!=null)preparedResources[owner]=resource
        val indices=geometry.blockEntityIndices()
        // The structure compiler already found metadata while routing blocks.
        // Restore original source order for world-wide admission, without
        // walking every ordinary voxel again on each presentation request.
        val metadata=List(indices.remaining()){indices.get()}.sorted()
        return NativeBlockEntityRequest(owner,recipe.intact,fallbackIndices=metadata.filter{it !in resource?.acceptedMembers.orEmpty()}.toSet(),metadataIndices=metadata)
    }
    private fun check(cancelled:()->Boolean){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Generated world packing superseded")}
    fun prepare(request:WorldRequestIdentity,world:WorldTerrainPlan,options:WorldRenderOptions,cancelled:()->Boolean={false}):NativeWorldFrame =
        try {
            preparation.batch(cancelled,enabled=options.resources==null){batch->prepare(request,world,options,batch)}.also {
                check(cancelled); constructionFeedback.finish()
            }
        } catch (error: Throwable) {
            constructionFeedback.discard()
            throw error
        }
    private fun prepare(request:WorldRequestIdentity,world:WorldTerrainPlan,options:WorldRenderOptions,batch:WorldPacketPreparation.Batch):NativeWorldFrame {
        val cancelled=batch::cancelled
        check(cancelled)
        val paper=options.quality==NativeLightingQuality.PAPER
        // Scratch for entity membership in this preparation, not another
        // resource cache. Retiring it before the next root is important when
        // restoring originals while the old textured GPU world stays visible.
        preparedResources.clear()
        resourceFallbackOwners.clear()
        if(resourceAssets!==options.resources){
            resourceCompiler?.clear();resourceAssets=options.resources
            resourceCompiler=options.resources?.let{NativeResourceStructureCompiler(it.stack,it.textures,it.palette,specials=it.specials)}
            resourcePackets=options.resources?.let{NativeResourcePackets(it.textures)}
            rootCompiler?.clear();rootCompiler=null
            root=null;singlePlinth=null;owners.clear()
        }
        if(options.narrative==WorldDisplayNarrative.SINGLE){
            return prepareSingleBuilding(request,world,options,cancelled)
        }
        val camera=camera(world,options.aspect,paper);val t=world.terrain;val b=t.bounds
        val half=maxOf(abs(b.minX),abs(b.maxX),abs(b.minZ),abs(b.maxZ));val core=camera.volume.framingRadius
        val localDateStr=options.atmosphere?.weather?.localDate?:NativeEnvironment.localDate(options.time,TimeZone.getTimeZone(options.zone))
        val winterAurora=winterAuroraBoost(localDateStr,options.coordinates?.latitude,options.atmosphere?.inputs?.season?:NativeSeason.AUTO,world.input.spatial.environment==WorldEnvironment.VALLEY)
        val environmentContext=NativeEnvironmentContext(options.zone,options.quality,core,half,camera.fittedDistance*.45,
            world.input.spatial.environment==WorldEnvironment.OCEAN,options.coordinates,options.weather,
            NativeSkyOptions(world.input.spatial.environment==WorldEnvironment.FLOATING,world.input.spatial.environment==WorldEnvironment.COAST,
                world.input.spatial.environment==WorldEnvironment.VALLEY,auroraBoost=winterAurora),options.atmosphere?.inputs?.timeMinutes,options.atmosphere?.inputs?.season?:NativeSeason.AUTO)
        val sample=options.atmosphere?.let(environmentContext::project)?:environmentContext.sample(options.time)
        // AO is baked into instance rows. Sun, night, water reflection and
        // weather tint are uniforms and must not invalidate these CPU packets.
        val materialState=NativeSurfaceState(ambientOcclusion=options.quality.ambientOcclusion)
        val key=RootKey(world.input.spatial.key,world.cacheKey,world.sceneryKey,materialState,paper)
        val cachedRoot=root?.takeIf{it.first==key}?.second
        val cache=if(paper)paperWorldCache else staticWorldCache?.takeIf{options.resources==null}
        // Keep the fast pipeline's original cells. Higher tiers remove interior
        // geometry only: adjacent top/side boundaries retain their segments.
        val compactTerrain=compactGeometry&&!paper&&options.quality!=NativeLightingQuality.LOW
        val diskKey=cache?.key(world,materialState.ambientOcclusion,compactTerrain)
        val rootTask=batch.submit{com.blockcolc.preview.NativeStartupTrace.measure("packets-root",benchmark=true){
            val reused=cachedRoot?:diskKey?.let{cache?.read(it,cancelled)?.also{
                com.blockcolc.preview.NativeStartupTrace.point(if(paper)"paper-packets-cache-hit" else "root-packets-cache-hit")
            }}
            if(reused!=null)reused to false else if(paper){
                rootCompiler?.clear();rootCompiler=null
                val target=NativePacketBuilder("world",retainManifest=diskKey!=null)
                PaperWorldMesh.appendRoot(target,world,allocator,cancelled)
                target.build(cancelled) to (diskKey!=null)
            } else {
                val compiler=rootCompiler?:NativeWorldRootCompiler().also{rootCompiler=it}
                compiler.prepare(world,materialState,options.resources,diskKey!=null,compactTerrain,cancelled) to (diskKey!=null)
            }
        }}
        val animalTask=batch.submit{com.blockcolc.preview.NativeStartupTrace.measure("packets-animals",benchmark=true){animals.prepare(world,paper,cancelled)}}
        val cachedGround=ground?.takeIf{it.first==world.cacheKey}?.second
        val groundTask=batch.submit{com.blockcolc.preview.NativeStartupTrace.measure("packets-rain-ground",benchmark=true){cachedGround?:NativePrecipitationGround.prepare(world.surfaces,cancelled)}}
        val harbourTask=batch.submit {
            com.blockcolc.preview.NativeStartupTrace.measure("packets-harbour",benchmark=true) {
                Neighbourhood.locate(world,paper,cancelled)
            }
        }
        val inputs=ArrayList<NativePacketSource>()
        val entityPlans=if(paper)emptyMap() else com.blockcolc.preview.NativeStartupTrace.measure("packets-entities"){entities.prepare(world.input.buildings.map{entityRequest("building:${it.fact.id}",it.recipe,it.originalGeometry,cancelled)}+
            world.rewards.map{entityRequest("reward:${it.source.fact.rewardId}",it.source.recipe,it.source.originalGeometry,cancelled)},cancelled)}
        val feedback=constructionFeedback.prepare(request,"settlement:${world.input.spatial.environment}:$paper",
            world.input.buildings.map{b->val p=b.placement;b to placement(p.worldPosition,p.rotationY,p.blueprintOffset)},cancelled=cancelled)
        val animatedOwners=ArrayList<NativePacketSource>()
        val adopted=LinkedHashMap<String,Pair<OwnerKey,NativePacketSource>>();var pendingEntities=0
        com.blockcolc.preview.NativeStartupTrace.measure("packets-buildings"){
        for(building in world.input.buildings){check(cancelled);val owner="building:${building.fact.id}"
            val pose=placement(building.placement.worldPosition,building.placement.rotationY,building.placement.blueprintOffset)
            val show=options.outlines.shows(building.fact.active,building.fact.completion)
            val entityPlan=entityPlans[owner]
            val input=OwnerKey(building.recipe.key,building.origin,pose,building.recipe.weathering,materialState,outline=show,entities=entityPlan,paper=paper)
            val wave=feedback?.forBuilding(building)
            val source=owners[owner]?.takeIf{wave==null&&it.first==input}?.second?:NativePacketBuilder(owner,constructionWaveForMember=wave).also{target->
                if(paper)PaperWorldMesh.appendOwner(target,building.recipe.intact,emptyList(),building.origin,pose,building.recipe.weathering,allocator,cancelled)
                else {
                    val plan=checkNotNull(entityPlan)
                    appendStructure(target,owner,building.recipe,building.originalGeometry,pose,materialState,building.recipe.weathering,plan.replacedIndices,cancelled=cancelled)
                    entities.append(target,plan,building.origin,pose,cancelled)
                    construction.appendVines(target,building.recipe.vines,building.origin,pose,materialState,cancelled)
                }
                construction.appendOutline(target,building.blueprint,building.fact.completion,show,building.origin,pose,cancelled,paper=paper)
            }.build(cancelled)
            pendingEntities+=entityPlan?.pendingBlocks?:0;adopted[owner]=input to source;inputs+=source
            if(wave!=null)animatedOwners+=source
        }
        }
        com.blockcolc.preview.NativeStartupTrace.measure("packets-rewards"){
        for(reward in world.rewards){check(cancelled);val owner="reward:${reward.source.fact.rewardId}";val p=reward.support.placement
            val pose=placement(p.worldPosition,p.rotationY,p.blueprintOffset);val entityPlan=entityPlans[owner];val origin=reward.source.origin
            val input=OwnerKey(reward.source.recipe.key,origin,pose,0.0,materialState,reward.support.foundation,entities=entityPlan,paper=paper)
            val source=owners[owner]?.takeIf{it.first==input}?.second?:NativePacketBuilder(owner).also{target->
                if(paper)PaperWorldMesh.appendOwner(target,reward.source.recipe.intact,reward.support.foundation,origin,pose,0.0,allocator,cancelled)
                else {
                    val plan=checkNotNull(entityPlan)
                    appendStructure(target,owner,reward.source.recipe,reward.source.originalGeometry,pose,materialState,excluded=plan.replacedIndices,cancelled=cancelled)
                    entities.append(target,plan,origin,pose,cancelled)
                    if(reward.support.foundation.isNotEmpty()){
                        val recipe=BuildingPreparation.staticStructure(reward.support.foundation,"${world.cacheKey}:$owner:foundation",cancelled=cancelled)
                        val mesh=if(resourceCompiler==null)compiler.compile(recipe,origin,cancelled)else null
                        appendStructure(target,owner,recipe,mesh,pose,materialState,origin=origin,cancelled=cancelled)
                    }
                }
            }.build(cancelled)
            pendingEntities+=entityPlan?.pendingBlocks?:0;adopted[owner]=input to source;inputs+=source
        }
        }
        val (rootSource,storeRoot)=rootTask();inputs.add(0,rootSource)
        val animal=animalTask()
        val cloudContext=cloudContext(world)
        val cloud=com.blockcolc.preview.NativeStartupTrace.measure("packets-clouds"){clouds.prepare(cloudContext,sample.weather,options.quality.cloudDensity,cancelled,paper)};inputs+=cloud.source
        val ground=groundTask()
        val harbour=harbourTask()
        val roofs=world.input.buildings.map{building->
            val p=building.placement
            NativePrecipitationShelter(building.recipe.key,building.recipe.intact,placement(p.worldPosition,p.rotationY,p.blueprintOffset))
        }+world.rewards.map{reward->
            val p=reward.support.placement
            NativePrecipitationShelter(reward.source.recipe.key,reward.source.recipe.intact,placement(p.worldPosition,p.rotationY,p.blueprintOffset))
        }
        val visible=camera.volume.visibility
        // Aspect-invariant portrait reference distance so rotating the screen never invalidates precipitation packets.
        val portraitFitted=core/sin(atan(tan(camera.fov*PI/360.0)*0.45))*1.04
        val maxFlatEyeY=camera.target.y+portraitFitted*0.90*sin(camera.minPitch)
        val maxOrbitEyeY=camera.target.y+portraitFitted*0.60*sin(camera.defaultPitch)
        val valleySpan=max(40.0,ceil((max(maxFlatEyeY,maxOrbitEyeY)-ground.minY+32.0)/10.0)*10.0).coerceAtMost(240.0)
        val precipitationContext=NativePrecipitationContext(
            listOf(visible[0][0],visible[1][0],visible[0][2],visible[1][2]),listOf(cloudContext.view.contentWidth,cloudContext.view.contentDepth),ground,shelters=roofs,verticalSpan=valleySpan)
        val rain=com.blockcolc.preview.NativeStartupTrace.measure("packets-rain"){precipitation.prepare(precipitationContext,sample.weather,options.quality.cloudDensity,cloud.randomTail,cancelled,paper)};inputs+=rain.source
        if(!paper)inputs+=sky.prepare(world.input.spatial.environment==WorldEnvironment.FLOATING,cancelled)
        val stormContext=NativeStormContext(camera.target,cloudContext.view.contentWidth,cloudContext.view.contentDepth,cloudContext.baseY)
        inputs+=lightning.prepare(stormContext,cancelled)
        animal?.let{inputs+=it.second}
        val targets=world.input.buildings.map{b->val p=b.placement;NativeOrbitTarget(b.fact.id,BlockPoint(p.worldPosition.x,p.worldPosition.y,p.worldPosition.z),p.footprint.width.toDouble(),p.footprint.depth.toDouble(),(b.blueprint.bounds.maxY-b.blueprint.bounds.minY+1).toDouble())}+
            world.rewards.map{r->val p=r.support.placement;NativeOrbitTarget("reward:${r.source.fact.rewardId}",BlockPoint(p.worldPosition.x,p.worldPosition.y,p.worldPosition.z),p.footprint.width.toDouble(),p.footprint.depth.toDouble(),(r.source.blueprint.bounds.maxY-r.source.blueprint.bounds.minY+1).toDouble())}
        inputs+=NativeInteriorCompiler.empty()
        inputs+=GuestHouses.empty
        inputs+=PlannerOverlay.empty
        val pickIndex=com.blockcolc.preview.NativeStartupTrace.measure("packets-picking"){
            picking.prepare(if(paper)inputs.filter{it.owner!="world"} else inputs,animal!=null,cancelled)
        }
        check(cancelled)
        val arrival=feedback?.arrival(animatedOwners)
        val scene=try{
            NativeGeneratedScene(inputs,sample.lighting,sample.post.copy(worldColor=options.worldColor),camera,request.replacementGeneration,request.revision,sample.surface,sample.cloudColor,sample.sky,sample.fogProjection,
                NativeStormWeather(sample.weather.thunderstorm,sample.weather.seed),stormContext,targets,pickIndex,animal?.first,arrival)
        } catch(error:IllegalArgumentException) {
            if(options.resources!=null&&isSceneBudgetOverflow(error)){
                return prepare(request,world,options.copy(resources=null),batch)
            }
            throw error
        }
        // Cache only the current result. Failed/cancelled packing cannot replace
        // the reusable inputs still supporting the visible generation.
        check(cancelled);root=key to rootSource;owners.clear();owners.putAll(adopted);this.ground=world.cacheKey to ground;preparedResources.clear();resourceFallbackOwners.clear()
        if(storeRoot&&diskKey!=null)cache?.write(diskKey,rootSource)
        return NativeWorldFrame(request,scene,sample,world.input.spatial.key,world.cacheKey,world.sceneryKey,pendingEntities,environmentContext,cloudContext,cloud,precipitationContext,rain,
            harbour,SettlementSoundField.from(world),if(options.retainSurfaces)world.surfaces else null)
    }

    /** Single-building narrative scene: renders only the active project's
     * structure at its real construction progress and condition on either a
     * museum architectural plinth (maquette) or a compact floating island under
     * the live atmosphere (sky). */
    private fun prepareSingleBuilding(request:WorldRequestIdentity,world:WorldTerrainPlan,options:WorldRenderOptions,
        cancelled:()->Boolean,completed:PreparedBuilding?=null,completedFeedback:NativeConstructionFeedback.Selection?=null):NativeWorldFrame {
        check(cancelled)
        val paper=options.quality==NativeLightingQuality.PAPER
        val maquette=options.singleBackdrop==SingleBuildingBackdrop.MAQUETTE
        val constructionView="single:${options.singleBackdrop}:$paper"
        val building=completed ?: if(options.singleOwnerId!=null)world.input.buildings.find{it.fact.id==options.singleOwnerId}
            else world.input.buildings.find{it.fact.active}
        val priorProject=if(building==null && options.singleOwnerId==null)constructionFeedback.earlierSingleProject(request,constructionView) else null
        val finishedBuilding=when{
            building!=null->null
            options.singleOwnerId!=null->world.input.buildings
                .filter{b->b.fact.cycleNumber?.let{b.fact.id=="habit-building:${options.singleOwnerId}:$it"}==true}
                .maxByOrNull{it.fact.cycleNumber?:0}
            else->world.input.buildings.find{it.fact.id==priorProject && it.fact.status=="monument"}
        }
        val bounds=building?.blueprint?.bounds?:WAITING_BLUEPRINT.bounds
        val frontal=isFrontalDioramaBlueprint(building?.blueprint?.id)
        val width=(bounds.maxX-bounds.minX+1).toDouble()
        val depth=(bounds.maxZ-bounds.minZ+1).toDouble()
        val height=(bounds.maxY-bounds.minY+1).toDouble()
        val padMargin=if(frontal)1 else 2
        val hx=(ceil(width/2.0).toInt()+padMargin).coerceIn(if(frontal)3 else 4,34)
        val hz=(ceil(depth/2.0).toInt()+padMargin).coerceIn(if(frontal)2 else 4,34)
        val pose=singlePlacement(bounds,if(building==null)PI/4 else 0.0)

        val padWidth=(hx*2+1).toDouble()
        val padDepth=(hz*2+1).toDouble()
        val sceneWidth=max(padWidth,width)
        val sceneDepth=max(padDepth,depth)
        val target=BlockPoint(0.0,if(frontal)max(1.2,height*0.48) else max(1.2,height*0.42),0.0)
        val halfY=max(target.y+2.5,height-target.y)
        val framing=if(frontal)max(SourceCamera.MIN_FRAMING_RADIUS,max(sceneWidth*0.54,(height+2.0)*0.52))
            else max(5.5,sqrt((sceneWidth/2.0).pow(2)+(sceneDepth/2.0).pow(2)+halfY.pow(2)))
        val fov=if(frontal)28.0 else 36.0
        val vertical=fov*PI/180
        val horizontal=2*atan(tan(vertical/2)*options.aspect)
        val fitted=framing/sin(max(.1,min(vertical,horizontal))/2)*1.04
        val pitch=if(frontal)3.0*PI/180 else 34*PI/180
        val azimuth=if(frontal)PI/2 else PI/4
        val eye=BlockPoint(fitted*cos(pitch)*cos(azimuth),target.y+fitted*sin(pitch),fitted*cos(pitch)*sin(azimuth))
        val extent=max(sceneWidth,sceneDepth)*1.4
        val visibility=listOf(listOf(-extent,-6.0,-extent),listOf(extent,height+10.0,extent))
        val camera=NativeSceneCamera(target,eye,fitted,fov,
            SourceCamera(framing,visibility,max(NativeSky.RADIUS,fitted+framing*2.5),.82,.91,1.5,NativeSky.RADIUS),options.aspect,preview=true,paper=paper,
            defaultPitch=if(frontal)3.0*PI/180 else 38*PI/180,defaultAzimuth=azimuth,minPitch=0.0)

        val atmo=options.atmosphere?.inputs
        val ocean=atmo?.ocean?:(world.input.spatial.environment==WorldEnvironment.OCEAN)
        val singleDateStr=options.atmosphere?.weather?.localDate?:NativeEnvironment.localDate(options.time,TimeZone.getTimeZone(atmo?.zone?:options.zone))
        val singleAurora=winterAuroraBoost(singleDateStr,(atmo?.coordinates?:options.coordinates)?.latitude,atmo?.season?:NativeSeason.AUTO,false)
        val environmentContext=NativeEnvironmentContext(atmo?.zone?:options.zone,options.quality,framing,max(sceneWidth,sceneDepth),fitted,
            ocean=ocean,atmo?.coordinates?:options.coordinates,atmo?.weather?:options.weather,NativeSkyOptions(floating=true,coldRegion=false,auroraBoost=singleAurora),atmo?.timeMinutes,atmo?.season?:NativeSeason.AUTO)
        val baseSample=options.atmosphere?.let(environmentContext::project)?:environmentContext.sample(options.time)
        val sample=if(maquette) maquetteEnvironment(baseSample,options.quality,options.darkSurface) else baseSample
        val singleSnowy=!maquette&&(baseSample.weather.kind==NativeWeatherKind.SNOW||baseSample.surface.season.winter>=0.85f)
        val singleFestive=isFestiveDate(singleDateStr)
        val materialState=NativeSurfaceState(ambientOcclusion=options.quality.ambientOcclusion)
        val feedback=if(completed!=null)completedFeedback else constructionFeedback.prepare(request,constructionView,
            (building?:finishedBuilding)?.let{listOf(it to singlePlacement(it.blueprint.bounds))}.orEmpty(),finishedBuilding?.fact?.settlementIndex,cancelled)
        val nextModelId=options.singleOwnerId ?: building?.fact?.id ?: priorProject
        // Prepare the completed model while its plinth is still resident.
        // Only the final question-mark frame can replace that base.
        val finishedFrame=finishedBuilding?.takeIf{feedback!=null}?.let{
            prepareSingleBuilding(request,world,options.copy(singleOwnerId=nextModelId),cancelled,completed=it,completedFeedback=feedback).scene
        }

        val plinthKey="single-plinth:${options.singleBackdrop.wire}:${hx}x${hz}:${options.darkSurface}:$singleSnowy:$singleFestive:${materialState.ambientOcclusion}:$paper:${options.resources?.stack?.identity.orEmpty()}"
        val plinthSource=singlePlinth?.takeIf{it.first==plinthKey}?.second?:run{
            val plinthVoxels=buildSinglePlinth(hx,hz,maquette,options.darkSurface,singleSnowy,singleFestive)
            val plinthOrigin=BlockPoint(0.0,0.0,0.0)
            val plinthPose=NativeStructurePlacement(BlockPoint(0.0,0.0,0.0))
            NativePacketBuilder("world").also{plinth->
                if(paper)PaperWorldMesh.appendOwner(plinth,plinthVoxels,emptyList(),plinthOrigin,plinthPose,0.0,allocator,cancelled)
                else {
                    val recipe=BuildingPreparation.staticStructure(plinthVoxels,plinthKey,cancelled=cancelled)
                    val mesh=if(resourceCompiler==null)compiler.compile(recipe,plinthOrigin,cancelled)else null
                    appendStructure(plinth,"world",recipe,mesh,plinthPose,materialState,origin=plinthOrigin,cancelled=cancelled)
                }
            }.build(cancelled).also{singlePlinth=plinthKey to it}
        }

        val modelProject=if(completed!=null)checkNotNull(options.singleOwnerId) else building?.fact?.id
        val owner=modelProject?.let{"building:$it"}?:PacketOwners.BLUEPRINT_PLACEHOLDER
        val origin=building?.origin?:BlockPoint(0.0,0.0,0.0)
        val recipe=building?.recipe?:WAITING_RECIPE
        val showOutline=building!=null&&options.outlines.shows(true,building.fact.completion)
        val entityPlans=if(paper||building==null)emptyMap() else entities.prepare(listOf(entityRequest(owner,recipe,building.originalGeometry,cancelled)),cancelled)
        val entityPlan=entityPlans[owner]
        val buildingSource=NativePacketBuilder(owner,constructionWaveForMember=feedback?.forBuilding(building)).also{builder->
            if(paper)PaperWorldMesh.appendOwner(builder,recipe.intact,emptyList(),origin,pose,recipe.weathering,allocator,cancelled)
            else if(building==null)originals.append(builder,compiler.compile(recipe,origin,cancelled),pose,materialState,cancelled=cancelled)
            else {
                val plan=checkNotNull(entityPlan)
                appendStructure(builder,owner,building.recipe,building.originalGeometry,pose,materialState,building.recipe.weathering,plan.replacedIndices,cancelled=cancelled)
                entities.append(builder,plan,building.origin,pose,cancelled)
                construction.appendVines(builder,building.recipe.vines,building.origin,pose,materialState,cancelled)
            }
            if(building!=null)construction.appendOutline(builder,building.blueprint,building.fact.completion,showOutline,building.origin,pose,cancelled,paper=paper)
        }.build(cancelled)

        val inputs=ArrayList<NativePacketSource>()
        inputs+=plinthSource
        inputs+=buildingSource

        val cloudContext=NativeCloudContext(
            NativeCloudView(padWidth*2.2,padDepth*2.2,padWidth*3.5,padDepth*3.5,padWidth*2.2,padDepth*2.2,preview=true),
            0.0,0.0,max(14.0,height+8.0))
        val clearWeather=NativeWeather(sample.weather.localDate,NativeWeatherKind.CLEAR,false,sample.weather.seed,0,0.0,0,0,0.0,0.0)
        val cloud=clouds.prepare(cloudContext,if(maquette)clearWeather else sample.weather,if(maquette)0.0 else options.quality.cloudDensity,cancelled,paper)
        if(!maquette)inputs+=cloud.source

        val groundKey="single-ground:${hx}x${hz}:${extent.roundToInt()}"
        val plinthGround=singleGround?.takeIf{it.first==groundKey}?.second?:NativePrecipitationGround.prepare(
            listOf(
                TerrainSurface(-extent,extent,-extent,extent,-6.0,TerrainMaterial.STONE),
                TerrainSurface(-hx.toDouble()-0.5,hx.toDouble()+0.5,-hz.toDouble()-0.5,hz.toDouble()+0.5,0.0,TerrainMaterial.STONE),
            ),
            cancelled,
        ).also{singleGround=groundKey to it}
        val roofs=listOf(NativePrecipitationShelter(recipe.key,recipe.intact,pose))
        val singlePortraitFitted=framing/sin(atan(tan(vertical/2)*0.45))*1.04
        val singleSpan=max(40.0,ceil((target.y+singlePortraitFitted*tan(vertical/2)+16.0)/10.0)*10.0).coerceAtMost(120.0)
        val precipitationContext=NativePrecipitationContext(listOf(-extent,extent,-extent,extent),listOf(padWidth*2.0,padDepth*2.0),plinthGround,shelters=roofs,verticalSpan=singleSpan)
        val rain=precipitation.prepare(precipitationContext,sample.weather,options.quality.cloudDensity,cloud.randomTail,cancelled,paper)
        inputs+=rain.source

        if(!maquette&&!paper)inputs+=sky.prepare(true,cancelled)
        val stormContext=NativeStormContext(target,padWidth*2.0,padDepth*2.0,cloudContext.baseY)
        inputs+=lightning.prepare(stormContext,cancelled)
        inputs+=NativeInteriorCompiler.empty()
        inputs+=GuestHouses.empty
        val singleHarbour=Neighbourhood.forSingle(hx,hz,maquette,options.darkSurface,paper,frontal)

        val targets=modelProject?.let{listOf(NativeOrbitTarget(it,BlockPoint(0.0,0.0,0.0),width,depth,height))}.orEmpty()
        val pickIndex=if(building==null)NativeWorldPickIndex.EMPTY else picking.prepare(inputs.filter{it.owner!="world"},false,cancelled)
        val post=sample.post.copy(worldColor=options.worldColor)
        check(cancelled)
        val arrival=if(completed!=null)null else feedback?.arrival(finishedFrame?.sources?:listOf(buildingSource))
        val singleModel=nextModelId?.let{NativeSingleModel(it,owner,options.singleBackdrop.wire)}
        val scene=NativeGeneratedScene(inputs,sample.lighting,post,camera,request.replacementGeneration,request.revision,
            sample.surface,sample.cloudColor,if(maquette)null else sample.sky,if(maquette)null else sample.fogProjection,
            NativeStormWeather(sample.weather.thunderstorm,sample.weather.seed),stormContext,targets,pickIndex,null,arrival,singleModel,finishedFrame?.takeIf{arrival!=null})
        preparedResources.clear()
        val spatialKey="single:${options.singleBackdrop.wire}:${building?.fact?.id.orEmpty()}:${options.darkSurface}"
        return NativeWorldFrame(request,scene,sample,spatialKey,plinthKey,"single",entityPlan?.pendingBlocks?:0,environmentContext,cloudContext,cloud,precipitationContext,rain,
            singleHarbour)
    }

    companion object {
        private fun singlePlacement(bounds:BlueprintBox,rotation:Double=0.0)=NativeStructurePlacement(
            BlockPoint(0.0,-bounds.minY.toDouble(),0.0),rotation,Position2(-(bounds.minX+bounds.maxX)/2.0,-(bounds.minZ+bounds.maxZ)/2.0))

        // Same sculpture as the picker's real project, but a separate owner:
        // the waiting scene is always complete and has no project to settle.
        private val WAITING_BLUEPRINT by lazy {
            BlueprintSnapshot.read(BuiltinBlueprintCatalog.load().content(BuiltinBlueprintCatalog.QUESTION_MARK_ID).json())
        }
        private val WAITING_RECIPE by lazy {
            BuildingPreparation.staticStructure(WAITING_BLUEPRINT.voxels,PacketOwners.BLUEPRINT_PLACEHOLDER)
        }

        private fun isFestiveDate(localDate:String):Boolean =
            com.blockcolc.domain.HolidayDates.onDate(localDate).isNotEmpty()

        private fun winterAuroraBoost(localDate:String,latitude:Double?,seasonSetting:NativeSeason,valley:Boolean):Float {
            val mmdd=if(localDate.length>=10)localDate.substring(5,10) else ""
            if(mmdd in setOf("12-24","12-25","12-26","12-27","01-01","01-02","01-03"))return 0.58f
            val palette=runCatching{SeasonalPalette.at(java.time.LocalDate.parse(localDate),latitude,seasonSetting,valley)}.getOrNull()
            return if(palette!=null&&palette.winter>=0.65f)0.36f else 0f
        }

        internal fun maquetteEnvironment(base:NativeEnvironmentSample,quality:NativeLightingQuality,dark:Boolean):NativeEnvironmentSample {
            fun rgb(hex:Int)=LinearRgb.fromSrgb(hex).let{listOf(it.red,it.green,it.blue)}
            fun blend(a:List<Float>,b:List<Float>,t:Float):List<Float>{
                val f=t.coerceIn(0f,1f)
                return List(3){i->(a[i]+(b[i]-a[i])*f).coerceIn(0f,1f)}
            }
            val clearHex=if(dark)0x0B0D0C else 0xF6F5F1
            val rawDir=listOf(-0.52,-0.74,-0.42);val dirLen=sqrt(rawDir.sumOf{it*it})
            val keyDir=rawDir.map{(it/dirLen).toFloat()}
            val night=base.surface.nightFactor.coerceIn(0f,1f)
            val weather=base.weather
            val weatherKeyHex=when{
                weather.thunderstorm->if(dark)0x92B0CE else 0xB8CFE6
                weather.kind==NativeWeatherKind.RAIN->if(dark)0xA4C0DA else 0xC6DBEE
                weather.kind==NativeWeatherKind.SNOW->if(dark)0xCCE0F2 else 0xEEF6FF
                weather.kind in setOf(NativeWeatherKind.CLOUDY,NativeWeatherKind.MIST)->if(dark)0xC4CED4 else 0xECEEE9
                else->if(dark)0xE8EEF2 else 0xFFF7EA
            }
            val weatherScale=when{
                weather.thunderstorm->0.70f
                weather.kind==NativeWeatherKind.RAIN->0.78f
                weather.kind==NativeWeatherKind.SNOW->0.90f
                weather.kind in setOf(NativeWeatherKind.CLOUDY,NativeWeatherKind.MIST)->0.86f
                else->1.0f
            }
            val moonHex=if(dark)0x8AA6CC else 0xB8CCE6
            val keyRgb=blend(rgb(weatherKeyHex),rgb(moonHex),night*0.65f)
            val keyIntensity=(if(dark)1.62f else 1.88f)*weatherScale*(1f-night*0.42f)
            val hemiSkyBase=when{
                weather.kind==NativeWeatherKind.RAIN->if(dark)0x7E96AE else 0xD8E2EC
                weather.kind==NativeWeatherKind.SNOW->if(dark)0x9CB4CC else 0xEFF4FA
                weather.kind in setOf(NativeWeatherKind.CLOUDY,NativeWeatherKind.MIST)->if(dark)0x8EA0AE else 0xE8EAE6
                else->if(dark)0xA4B8CC else 0xFAF8F2
            }
            val hemiSkyRgb=blend(rgb(hemiSkyBase),rgb(if(dark)0x5C7292 else 0xA8BAD0),night*0.58f)
            val hemiGround=rgb(if(dark)0x2B332F else 0xCFCBC1)
            val hemiIntensity=(if(dark)1.32f else 1.24f)*(1f-night*0.33f)
            val lights=listOf(
                SourceLight("DirectionalLight",keyRgb,keyIntensity,keyDir,listOf(0f,0f,0f),true,listOf(0f,0f,0f),0f,0.012f),
                SourceLight("HemisphereLight",hemiSkyRgb,hemiIntensity,listOf(0f,1f,0f),listOf(0f,0f,0f),false,hemiGround,0f,0f),
            )
            val exposure=(if(dark)1.28f else 1.18f)*(1f-night*0.20f)*(if(weather.thunderstorm)0.92f else 1f)
            val lighting=SourceLighting(exposure=exposure,clearColor=rgb(clearHex),lights=lights,
                shadowsEnabled=quality!=NativeLightingQuality.PAPER,pending=emptyList(),fog=null)
            val effects=SurfaceEffects(keyDir.map{-it},keyRgb,rgb(quality.coolColor),quality.faceContrast,0f)
            val surface=NativeSurfaceState(effects,NightField.NONE,max(if(dark)0.22f else 0f,night),quality.ambientOcclusion,1f,1f,base.surface.weather)
            val maquettePost=if(dark&&quality==NativeLightingQuality.HIGH)
                SourcePost(bloom=true,threshold=0.72f,knee=0.22f,strength=0.28f,samples=2)
            else SourcePost.NONE.copy(direct=true,samples=if(quality==NativeLightingQuality.PAPER)0 else 4)
            return base.copy(lighting=lighting,surface=surface,post=maquettePost,
                sky=null,fogProjection=null)
        }
    }

    private fun buildSinglePlinth(hx:Int,hz:Int,maquette:Boolean,dark:Boolean,snowy:Boolean=false,festive:Boolean=false):List<RenderVoxel> {
        val out=ArrayList<RenderVoxel>()
        var order=0
        if(maquette){
            val topBlock=if(dark)"minecraft:deepslate_tiles" else "minecraft:quartz_block"
            val rimBlock=if(dark)"minecraft:polished_deepslate" else "minecraft:smooth_quartz"
            val cornerBlock=if(festive)"minecraft:gold_block" else if(dark)"minecraft:gilded_blackstone" else "minecraft:chiseled_quartz_block"
            val baseBlock=if(dark)"minecraft:blackstone" else "minecraft:polished_andesite"
            for(x in -hx..hx)for(z in -hz..hz){
                val corner=abs(x)==hx&&abs(z)==hz
                val edge=abs(x)==hx||abs(z)==hz
                val block=when{corner->cornerBlock;edge->rimBlock;else->topBlock}
                out+=RenderVoxel(x.toDouble(),-1.0,z.toDouble(),"stone",order++,block)
            }
            val bx=(hx-1).coerceAtLeast(2);val bz=(hz-1).coerceAtLeast(2)
            for(x in -bx..bx)for(z in -bz..bz){
                out+=RenderVoxel(x.toDouble(),-2.0,z.toDouble(),"stone",order++,baseBlock)
            }
            if(festive&&hx>=4&&hz>=4){
                out+=RenderVoxel((hx-1).toDouble(),0.0,(hz-1).toDouble(),"glass",order++,"minecraft:lantern",mapOf("hanging" to "false","waterlogged" to "false"),emissiveKind="lantern",emissiveLevel=14)
                out+=RenderVoxel(-(hx-1).toDouble(),0.0,(hz-1).toDouble(),"glass",order++,"minecraft:lantern",mapOf("hanging" to "false","waterlogged" to "false"),emissiveKind="lantern",emissiveLevel=14)
            }
        }else{
            val grassProps=mapOf("snowy" to if(snowy)"true" else "false")
            for(x in -hx..hx)for(z in -hz..hz){
                if(abs(x)==hx&&abs(z)==hz)continue
                out+=RenderVoxel(x.toDouble(),-1.0,z.toDouble(),"stone",order++,"minecraft:grass_block",grassProps)
            }
            if(festive&&hx>=4&&hz>=4){
                out+=RenderVoxel((hx-1).toDouble(),0.0,(hz-1).toDouble(),"glass",order++,"minecraft:lantern",mapOf("hanging" to "false","waterlogged" to "false"),emissiveKind="lantern",emissiveLevel=15)
                out+=RenderVoxel(-(hx-1).toDouble(),0.0,(hz-1).toDouble(),"accent",order++,"minecraft:red_concrete")
            }
            val d1x=(hx-1).coerceAtLeast(2);val d1z=(hz-1).coerceAtLeast(2)
            for(x in -d1x..d1x)for(z in -d1z..d1z){
                if(abs(x)==d1x&&abs(z)==d1z)continue
                out+=RenderVoxel(x.toDouble(),-2.0,z.toDouble(),"wood",order++,"minecraft:dirt")
            }
            val d2x=(hx-2).coerceAtLeast(1);val d2z=(hz-2).coerceAtLeast(1)
            for(x in -d2x..d2x)for(z in -d2z..d2z){
                if(abs(x)==d2x&&abs(z)==d2z)continue
                out+=RenderVoxel(x.toDouble(),-3.0,z.toDouble(),"stone",order++,"minecraft:stone")
            }
            val d3x=(hx-3).coerceAtLeast(0);val d3z=(hz-3).coerceAtLeast(0)
            for(x in -d3x..d3x)for(z in -d3z..d3z){
                out+=RenderVoxel(x.toDouble(),-4.0,z.toDouble(),"stone",order++,"minecraft:cobblestone")
            }
        }
        return out
    }
    private fun cloudContext(world:WorldTerrainPlan):NativeCloudContext {
        val t=world.terrain;val f=t.framingBounds;val near=t.nearDetailBounds;val bounds=t.bounds
        var minX=f.minX;var maxX=f.maxX;var minZ=f.minZ;var maxZ=f.maxZ;var maxY=4.0
        fun include(p:Position3,top:Double){minX=min(minX,p.x);maxX=max(maxX,p.x);minZ=min(minZ,p.z);maxZ=max(maxZ,p.z);maxY=max(maxY,p.y+top+.5)}
        for(building in world.input.buildings)include(building.placement.worldPosition,building.blueprint.bounds.maxY.toDouble())
        for(reward in world.rewards)include(reward.support.placement.worldPosition,reward.source.blueprint.bounds.maxY.toDouble())
        val vx0=min(bounds.minX,minX);val vx1=max(bounds.maxX,maxX);val vz0=min(bounds.minZ,minZ);val vz1=max(bounds.maxZ,maxZ)
        return NativeCloudContext(NativeCloudView(maxX-minX,maxZ-minZ,vx1-vx0,vz1-vz0,near.maxX-near.minX,near.maxZ-near.minZ),
            (vx0+vx1)/2,(vz0+vz1)/2,max(20.0,max(bounds.maxY,maxY)+9))
    }
    private fun camera(world:WorldTerrainPlan,aspect:Double,paper:Boolean):NativeSceneCamera {
        val t=world.terrain;val framing=t.framingBounds;val b=t.bounds
        val minY= -2.5;var maxY=4.0
        for(building in world.input.buildings)maxY=max(maxY,building.placement.worldPosition.y+building.blueprint.bounds.maxY+1)
        for(reward in world.rewards)maxY=max(maxY,reward.support.placement.worldPosition.y+reward.source.blueprint.bounds.maxY+1)
        val width=framing.maxX-framing.minX;val depth=framing.maxZ-framing.minZ;val radius=max(6.0,sqrt(width*width+(maxY-minY).pow(2)+depth*depth)/2)
        val target=BlockPoint((framing.minX+framing.maxX)/2,max(1.5,(minY+maxY)/2*.68),(framing.minZ+framing.maxZ)/2)
        val fov=40.0;val vertical=fov*PI/180;val horizontal=2*atan(tan(vertical/2)*aspect);val fitted=radius/sin(max(.1,min(vertical,horizontal))/2)*1.04
        val distance=(fitted*.45).coerceIn(min(fitted*.9,max(12.0,fitted*.1)),fitted*.9);val pitch=38*PI/180;val azimuth=PI/4
        val eye=BlockPoint(target.x+distance*cos(pitch)*sin(azimuth),target.y+distance*sin(pitch),target.z+distance*cos(pitch)*cos(azimuth))
        val volume=SourceCamera(radius,listOf(listOf(b.minX,min(b.minY,minY),b.minZ),listOf(b.maxX,max(b.maxY,maxY),b.maxZ)),NativeSky.RADIUS,.82,.91,1.5,NativeSky.RADIUS)
        return NativeSceneCamera(target,eye,fitted,fov,volume,aspect,paper=paper)
    }
    private fun appendStructure(target:NativePacketBuilder,owner:String,recipe:BuildingInputRecipe,original:OriginalStructure?,placement:NativeStructurePlacement,
        state:NativeSurfaceState,weathering:Double=0.0,excluded:Set<Int> = emptySet(),lod:SceneryLod?=null,origin:BlockPoint=original?.origin?:BlockPoint(0.0,0.0,0.0),cancelled:()->Boolean){
        val pack=resourceCompiler
        val cubeContacts = recipe.intact.takeIf { compactGeometry }
        if(pack==null||owner in resourceFallbackOwners){
            originals.append(target,original?:compiler.compile(recipe,origin,cancelled),placement,state,weathering,lod,excluded,cancelled,
                cubeContacts=cubeContacts,memberVoxels=recipe.intact)
            return
        }
        val resource=preparedResources[owner]?.takeIf{it.recipeKey==recipe.key&&it.origin==origin}?:try{
            pack.compile(recipe,origin,cancelled,excluded,cullOccludedCubes=compactGeometry)
        } catch(error:IllegalArgumentException) {
            if(!isResourceBudgetOverflow(error))throw error
            originals.append(target,original?:compiler.compile(recipe,origin,cancelled),placement,state,weathering,lod,excluded,cancelled,
                cubeContacts=cubeContacts,memberVoxels=recipe.intact)
            return
        }
        // Static entity bodies still use their explicit renderer route. Model
        // replacement must not erase an overlay's metadata or duplicate a body.
        val reserved=excluded
        check(resource.acceptedMembers.none{it in reserved})
        resourcePackets!!.append(target,owner,resource,placement,state,weathering,lod,cancelled)
        val fallback=compiler.compile(recipe,origin,cancelled,NativeSourceIndices.unionView(resource.acceptedMembers,excluded),resource.fluids?.plan?.acceptedFree.orEmpty(),resource.fluids?.plan?.acceptedWaterlogged.orEmpty())
        originals.append(target,fallback,placement,state,weathering,lod,cancelled=cancelled,cubeContacts=cubeContacts,memberVoxels=recipe.intact)
    }
    fun clear(){constructionFeedback.reset();rootCompiler?.clear();rootCompiler=null;root=null;singlePlinth=null;singleGround=null;owners.clear();compiler.clear();preparedResources.clear();resourceFallbackOwners.clear();resourceCompiler?.clear();resourceCompiler=null;resourcePackets=null;resourceAssets=null;materials.clear();clouds.clear();precipitation.clear();sky.clear();lightning.clear();picking.clear();entities.clear();animals.clear();ground=null}
    override fun close(){try{clear()}finally{preparation.close()}}
}
