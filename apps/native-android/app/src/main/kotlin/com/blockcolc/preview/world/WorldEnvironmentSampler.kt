package com.blockcolc.preview.world

import android.os.Handler
import com.blockcolc.world.NativeAtmosphereFacts
import com.blockcolc.world.NativeCloudCompiler
import com.blockcolc.world.NativeCloudContext
import com.blockcolc.world.NativeCloudKey
import com.blockcolc.world.NativeCloudPrepared
import com.blockcolc.world.NativeEnvironmentContext
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.NativePrecipitationCompiler
import com.blockcolc.world.NativePrecipitationContext
import com.blockcolc.world.NativePrecipitationKey
import com.blockcolc.world.NativePrecipitationPrepared
import com.blockcolc.world.NativeSceneEnvironment
import com.blockcolc.world.filament.NativeWorldView
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Projects live sky/weather/cloud/precipitation updates onto the active world
 * presentation off the UI thread. */
internal class WorldEnvironmentSampler(
    private val main: Handler,
    private val isClosed: () -> Boolean,
    private val isActive: () -> Boolean,
    private val pendingPresentation: () -> Long,
    private val currentView: () -> NativeWorldView?,
) {
    private data class SampledEnvironment(
        val uniforms: NativeSceneEnvironment,
        val clouds: NativeCloudPrepared?,
        val precipitation: NativePrecipitationPrepared?,
        val randomTail: Long,
    )

    private val worker = ScheduledThreadPoolExecutor(1) { work ->
        Thread(work, "blockcolc-native-environment")
    }.apply { removeOnCancelPolicy = true }
    private var task: ScheduledFuture<*>? = null
    private var environmentContext: NativeEnvironmentContext? = null
    var atmosphere: NativeAtmosphereFacts? = null
        private set
    private var cloudContext: NativeCloudContext? = null
    private var cloudKey: NativeCloudKey? = null
    private val clouds = NativeCloudCompiler()
    private var precipitationContext: NativePrecipitationContext? = null
    private var precipitationKey: NativePrecipitationKey? = null
    private var cloudRandomTail: Long = 0L
    private val precipitation = NativePrecipitationCompiler()
    private var epoch: Long = 0L
    private var sequence: Long = 0L
    private var appliedAtmosphere: Pair<Long, NativeAtmosphereFacts>? = null

    fun invalidateApplied() {
        appliedAtmosphere = null
    }

    fun adoptFrame(frame: NativeWorldFrame) {
        appliedAtmosphere = null
        environmentContext = frame.environmentContext
        cloudContext = frame.cloudContext
        cloudKey = frame.clouds.key
        cloudRandomTail = frame.clouds.randomTail
        precipitationContext = frame.precipitationContext
        precipitationKey = frame.precipitation.key
    }

    fun setAtmosphere(value: NativeAtmosphereFacts?): Boolean {
        if (atmosphere == value) return false
        atmosphere = value
        appliedAtmosphere = null
        stop()
        return true
    }

    fun stop() {
        epoch++
        task?.cancel(true)
        task = null
    }

    fun needsImmediateWeatherUpgrade(): Boolean =
        environmentContext?.weather == null && atmosphere?.inputs?.weather != null

    fun start(presentation: Long, isMaquette: Boolean, darkForMaquette: Boolean) {
        if (task != null || isClosed() || !isActive() || presentation != pendingPresentation()) return
        val before = environmentContext ?: return
        val facts = atmosphere?.takeIf { it.inputs.ocean == before.ocean } ?: return
        if (appliedAtmosphere?.let { it.first == presentation && it.second == facts } == true) return
        val sampling = before.adopting(facts)
        environmentContext = sampling
        val cloudSampling = cloudContext ?: return
        val rainSampling = precipitationContext ?: return
        val ticket = epoch
        val beforeCloud = cloudKey
        val beforeRain = precipitationKey
        val beforeRandom = cloudRandomTail
        task = worker.schedule({
            val result = runCatching {
                val rawSample = sampling.project(facts)
                val paper = sampling.quality == NativeLightingQuality.PAPER
                val sample = if (isMaquette) NativeWorldPacketCompiler.maquetteEnvironment(rawSample, sampling.quality, darkForMaquette) else rawSample
                val cloud = if (isMaquette) {
                    clouds.clear()
                    null
                } else {
                    val key = NativeCloudCompiler.key(cloudSampling, sample.weather, sampling.quality.cloudDensity, paper)
                    if (key == beforeCloud) {
                        clouds.clear()
                        null
                    } else {
                        clouds.prepare(cloudSampling, sample.weather, sampling.quality.cloudDensity, paper = paper)
                    }
                }
                val tail = cloud?.randomTail ?: beforeRandom
                val rainKey = NativePrecipitationCompiler.key(rainSampling, sample.weather, sampling.quality.cloudDensity, tail, paper)
                val rain = if (rainKey == beforeRain) {
                    precipitation.clear()
                    null
                } else {
                    precipitation.prepare(rainSampling, sample.weather, sampling.quality.cloudDensity, tail, paper = paper)
                }
                SampledEnvironment(sample.uniforms(), cloud, rain, tail)
            }
            main.post {
                if (isClosed() || !isActive() || ticket != epoch || presentation != pendingPresentation() || environmentContext !== sampling) return@post
                fun finish() { task = null }
                result.onSuccess { sample ->
                    val world = currentView()
                    if (world == null) finish() else world.updateEnvironment(
                        presentation,
                        ++sequence,
                        sample.uniforms,
                        sample.clouds?.source,
                        sample.precipitation?.source,
                    ) { accepted ->
                        if (!isClosed() && isActive() && ticket == epoch && presentation == pendingPresentation() && environmentContext === sampling) {
                            if (accepted) {
                                appliedAtmosphere = presentation to facts
                                sample.clouds?.let { cloudKey = it.key }
                                sample.precipitation?.let { precipitationKey = it.key }
                                cloudRandomTail = sample.randomTail
                            }
                            finish()
                        }
                    }
                }.onFailure {
                    android.util.Log.w("BlockcolcP3", "Native environment sampling deferred", it)
                    finish()
                }
            }
        }, 0, TimeUnit.MILLISECONDS)
        // The shared application clock publishes future facts. Hidden worlds
        // stop this GPU projection lane without stopping the audio's weather.
    }

    fun close() {
        stop()
        worker.execute {
            clouds.clear()
            precipitation.clear()
        }
        worker.shutdown()
        precipitationContext = null
    }
}
