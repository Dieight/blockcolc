package com.blockcolc.world.filament

import com.blockcolc.world.NativeColorEncoding
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.SourceLight
import com.blockcolc.world.SourceLighting
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox

/** Owns Filament lights, skybox, indirect irradiance, directional shadow cache, and study lamp. */
internal class WorldLightingRig {
    private val lightEntities = mutableListOf<Int>()
    private var indirect: IndirectLight? = null
    private var sky: Skybox? = null
    var sourceLighting: SourceLighting? = null
    var directionalShadows: DirectionalShadowCache? = null
    var shadowCamera: NativeSceneCamera? = null
    private var shadowLight: SourceLight? = null
    private var shadowLightEntity = 0
    private var useStockDirectionalShadows = false
    var interiorLamp = 0

    fun prepareDirectionalShadows(engine: Engine, hasInterior: Boolean, bloomEnabled: Boolean): Boolean {
        val cache = directionalShadows ?: return false
        // Keep the cached outdoor sun map active inside the study room too:
        // disabling it indoors forced a full-town 2048x2048 real-time shadow pass
        // every time the indoor camera rotated across the north window.
        val useCache = cache.prepare(shadowCamera, shadowLight.takeIf { bloomEnabled })
        val useStock = shadowLight != null && (!useCache || cache.needsLiveShadows)
        if (shadowLightEntity != 0 && useStock != useStockDirectionalShadows) {
            val manager = engine.lightManager
            manager.setShadowCaster(manager.getInstance(shadowLightEntity), useStock)
            useStockDirectionalShadows = useStock
        }
        return useCache
    }

    /** Allocate replacements before retiring live lights so failed preparation
     * leaves the visible generation and its lighting usable. */
    fun install(
        engine: Engine,
        scene: Scene,
        lighting: SourceLighting,
        hasSky: Boolean,
        shadowsEnabled: Boolean,
        sceneDistance: Double,
        direct: Boolean = false,
    ) {
        val staged = mutableListOf<Int>()
        var nextIndirect: IndirectLight? = null
        var nextSky: Skybox? = null
        var nextShadowLight: SourceLight? = null
        var nextShadowEntity = 0
        try {
            for (light in lighting.lights) {
                if (light.type == "HemisphereLight") continue
                val entity = EntityManager.get().create()
                staged += entity
                val type = if (light.type == "DirectionalLight") LightManager.Type.DIRECTIONAL else LightManager.Type.POINT
                val castsShadow = light.castShadow && shadowsEnabled && lighting.shadowsEnabled
                if (type == LightManager.Type.DIRECTIONAL && castsShadow) {
                    nextShadowLight = light
                    nextShadowEntity = entity
                }
                val options = LightManager.ShadowOptions().apply {
                    mapSize = 2048
                    shadowFar = (sceneDistance * 1.5).toFloat()
                    constantBias = light.shadowBiasWorld
                }
                val builder = LightManager.Builder(type).color(light.color[0], light.color[1], light.color[2])
                    .castShadows(castsShadow).shadowOptions(options)
                if (type == LightManager.Type.DIRECTIONAL) {
                    builder.intensity(light.intensity).direction(light.direction[0], light.direction[1], light.direction[2])
                } else {
                    builder.intensityCandela(light.intensity).position(light.position[0], light.position[1], light.position[2])
                        .falloff(if (light.distance > 0f) light.distance else 10000f)
                }
                builder.build(engine, entity)
            }
            nextIndirect = IndirectLight.Builder().irradiance(2, lighting.hemisphereCoefficients()).intensity(1f).build(engine)
            // Filament draws its built-in sky on untouched depth after opaque
            // geometry; it would overwrite the source dome (depthWrite=false).
            if (!hasSky) {
                val color = if (direct) lighting.clearColor.map(NativeColorEncoding::srgb) else lighting.clearColor
                nextSky = Skybox.Builder().color(color[0], color[1], color[2], 1f).build(engine)
            }
        } catch (error: Throwable) {
            for (entity in staged) {
                engine.destroyEntity(entity)
                EntityManager.get().destroy(entity)
            }
            nextIndirect?.let { engine.destroyIndirectLight(it) }
            nextSky?.let { engine.destroySkybox(it) }
            throw error
        }
        scene.indirectLight = nextIndirect
        scene.skybox = nextSky
        for (entity in staged) scene.addEntity(entity)
        for (entity in lightEntities) {
            scene.removeEntity(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        lightEntities.clear()
        lightEntities.addAll(staged)
        indirect?.let { engine.destroyIndirectLight(it) }
        indirect = nextIndirect
        sky?.let { engine.destroySkybox(it) }
        sky = nextSky
        sourceLighting = lighting
        shadowLight = nextShadowLight
        shadowLightEntity = nextShadowEntity
        useStockDirectionalShadows = shadowLight != null
    }

    fun prepareInteriorLamp(engine: Engine, room: NativeInteriorScene): Int {
        val entity = EntityManager.get().create()
        try {
            LightManager.Builder(LightManager.Type.POINT).color(1f, .71f, .39f).intensityCandela(7f)
                .position(room.lamp.x.toFloat(), room.lamp.y.toFloat(), room.lamp.z.toFloat())
                .falloff(7.5f).castShadows(false).build(engine, entity)
            return entity
        } catch (error: Throwable) {
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
            throw error
        }
    }

    fun retireInteriorLamp(engine: Engine?, scene: Scene?, entity: Int) {
        if (entity != 0) {
            scene?.removeEntity(entity)
            engine?.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
    }

    fun close(engine: Engine, scene: Scene?, step: (() -> Unit) -> Unit) {
        step { directionalShadows?.close() }
        directionalShadows = null
        for (entity in lightEntities) {
            step { scene?.removeEntity(entity) }
            step { engine.destroyEntity(entity) }
            step { EntityManager.get().destroy(entity) }
        }
        lightEntities.clear()
        step { retireInteriorLamp(engine, scene, interiorLamp) }
        interiorLamp = 0
        step { scene?.indirectLight = null }
        step { scene?.skybox = null }
        indirect?.let { i -> step { engine.destroyIndirectLight(i) } }
        indirect = null
        sky?.let { sk -> step { engine.destroySkybox(sk) } }
        sky = null
    }
}
