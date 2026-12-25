package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import com.blockcolc.presentation.*
import com.blockcolc.world.NativeWeatherKind
import kotlin.math.*

/** Inert decoration beneath text and controls. Its clock is independent of
 * world rotation, and only this bounded draw layer updates at 32 ms intervals. */
@Composable internal fun NativePanelWeather(modifier:Modifier){
    val weather=LocalNativeAtmosphere.current?.weather?:return
    val snow=weather.kind==NativeWeatherKind.SNOW
    if((!snow&&weather.kind!=NativeWeatherKind.RAIN)||PanelWeatherPhysics.intensity(weather.visualPrecipitationIntensity)<=0)return
    val ui=LocalNativeUi.current;val context=LocalContext.current;val density=LocalDensity.current.density
    val simulation=remember(snow,weather.seed,weather.visualPrecipitationIntensity,weather.thunderstorm){
        PanelWeatherSimulation(snow,weather.visualPrecipitationIntensity,weather.seed.toInt(),weather.thunderstorm)
    }
    val lifecycle=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}
        .filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle}
    var active by remember{mutableStateOf(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)?:true)}
    DisposableEffect(lifecycle){
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_START)active=true
            else if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)active=false
        }
        lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer)}
    }
    val pageActive=LocalNativePageActive.current
    var bounds by remember{mutableStateOf(IntSize.Zero)}
    var frame by remember(simulation){mutableStateOf(PanelWeatherFrame())}
    LaunchedEffect(active,pageActive,ui.reduceMotion,simulation,bounds,density){
        if(!active||!pageActive||bounds.width<=0||bounds.height<=0)return@LaunchedEffect
        val width=bounds.width/density.toDouble();val height=bounds.height/density.toDouble()
        if(ui.reduceMotion){frame=simulation.frame(width,height,still=true);return@LaunchedEffect}
        var last=0L
        while(true){
            withInfiniteAnimationFrameNanos{now->
                if(last==0L||now-last>=30_000_000L){
                    val dt=if(last==0L)0.0 else ((now-last)/1e9).coerceIn(0.0,0.05)
                    frame=simulation.frame(width,height,dt);last=now
                }
            }
        }
    }
    val reducedMotion=ui.reduceMotion;val baseAlpha=if(ui.reduceTransparency).42f else .78f
    Canvas(modifier.onSizeChanged{bounds=it}){
        val width=size.width/density;val height=size.height/density
        withTransform({scale(density,density,pivot=Offset.Zero)}){
            val current=frame
            if(snow){
                current.flakes.forEach{flake->snowflake(flake,baseAlpha*(if(reducedMotion).65f else .76f))}
                snowbank(width,height,weather.visualPrecipitationIntensity,baseAlpha)
            }else current.drops.forEach{drop->raindrop(drop,baseAlpha*simulation.rainProfile.opacity.toFloat()*(if(reducedMotion).8f else 1f),reducedMotion,simulation.rainProfile.trailScale)}
            current.lightning?.let{lightning(width,it,current.lightningAgeMs,baseAlpha)}
        }
    }
}

private fun DrawScope.raindrop(drop:GlassRaindrop,opacity:Float,still:Boolean,trailScale:Double){
    val grain=if(drop.radius>3.2)3f else 2f
    val x=(floor(drop.x/grain+.5)*grain).toFloat();val y=(floor(drop.y/grain+.5)*grain).toFloat()
    val width=if(drop.radius>2.8)grain*2 else grain
    val trail=if(still)0f else (floor(min(18.0,drop.vy*.55*trailScale)/grain+.5)*grain).toFloat()
    val fade=max(0.0,1-max(0.0,drop.age-14)/8)*(if(still)1.0 else min(1.0,drop.age/.34))*(if(drop.radius<2).58 else 1.0)
    val alpha=(opacity*fade).toFloat()
    fun pixel(color:Color,px:Float,py:Float,w:Float,h:Float)=drawRect(color.copy(alpha=color.alpha*alpha),Offset(px,py),Size(w,h))
    if(trail>0)pixel(Color(0x29427080),x,y-trail,grain,trail)
    pixel(Color(0x7a356175),x-grain,y,width+grain,grain*2)
    pixel(Color(0x7a356175),x,y-grain,width,grain)
    pixel(Color(0x99cbe5f1),x,y,width,grain)
    pixel(Color(0x99cbe5f1),x+grain,y+grain,grain,grain)
    pixel(Color(0xe0f9fdff),x,y,grain,grain)
    if(!still&&drop.age<.32){
        val impact=1-drop.age/.32;val reach=grain*(1+floor((1-impact)*2).toFloat())
        val color=Color(0xffe2f2fa).copy(alpha=(.45*impact).toFloat())
        pixel(color,x-reach,y,grain,grain);pixel(color,x+width+reach,y-grain,grain,grain)
    }
}
private fun DrawScope.snowflake(flake:PanelSnowflake,opacity:Float){
    val foreground=flake.radius>1.5
    val x=floor(flake.x+.5).toFloat();val y=floor(flake.y+.5).toFloat()
    val color=Color(0xfff8fdff).copy(alpha=opacity*(if(foreground).94f else .48f)*.94f)
    if(!foreground){drawRect(color,Offset(x,y),Size(2f,2f));return}
    drawRect(color,Offset(x-2,y),Size(5f,1f));drawRect(color,Offset(x,y-2),Size(1f,5f))
    if(flake.radius>1.9)for(dx in listOf(-1f,1f))for(dy in listOf(-1f,1f))drawRect(color,Offset(x+dx,y+dy),Size(1f,1f))
}
private fun DrawScope.snowbank(width:Float,height:Float,intensity:Double,opacity:Float){
    val depth=PanelWeatherPhysics.snowProfile(intensity).depth*min(1.0,height*.075/20)
    val bottom=floor(height);var x=0f
    while(x<width){
        val variation=(sin(x*.037)+cos(x*.079)+2)/4
        val local=max(1.0,floor(depth*(.78+variation*.22)+.5)).toFloat()
        drawRect(Color(0xfff2f9fc).copy(alpha=opacity*.94f),Offset(x,bottom-local),Size(min(4f,width-x),local))
        drawRect(Color(0xff8aadbe).copy(alpha=opacity*.32f),Offset(x,bottom-1),Size(min(4f,width-x),1f));x+=4
    }
}
private fun DrawScope.lightning(width:Float,strike:PanelLightning,ageMs:Double,baseOpacity:Float){
    val alpha=PanelWeatherPhysics.lightningOpacity(ageMs).toFloat()*baseOpacity
    if(alpha<=0)return
    val x=strike.x.toFloat();val end=strike.endY.toFloat();val scaleX=(width*.1f).coerceIn(18f,40f)
    drawCircle(Brush.radialGradient(listOf(Color(0xffcfe5ff).copy(alpha=alpha*.7f),Color.Transparent),Offset(x,end),62f),62f,Offset(x,end))
    val path=Path().apply{strike.offsets.forEachIndexed{index,offset->
        val px=x+offset.toFloat()*scaleX;val py=end*index/(strike.offsets.size-1)
        if(index==0)moveTo(px,py)else lineTo(px,py)
    }}
    drawPath(path,Color(0xffa5cfff).copy(alpha=alpha*.15f),style=Stroke(if(ageMs<165)13f else 5f))
    drawPath(path,Color(0xff294c6d).copy(alpha=alpha*.76f),style=Stroke(if(ageMs<165)5f else 3f))
    drawPath(path,Color(0xfff7fcff).copy(alpha=alpha*.96f),style=Stroke(if(ageMs<165)2.1f else 1.2f))
}

/** Restrained architectural paper-surface weather layer for the normal-mode timer workbench.
 * Distinct from minimal glass droplets: fine angled ink rain & eaves beads, thin top-edge
 * pixel snow sill & sparse drifting flakes, and soft upper-edge cold thunderstorm wash.
 * Hidden in maquette plinth mode, inert to gestures, zero redraws off-page or in background. */
@Composable internal fun NativeGalleryPaperWeather(modifier: Modifier, wide: Boolean = false) {
    val weather = LocalNativeAtmosphere.current?.weather ?: return
    val snow = weather.kind == NativeWeatherKind.SNOW
    val intensity = PanelWeatherPhysics.intensity(weather.visualPrecipitationIntensity)
    if ((!snow && weather.kind != NativeWeatherKind.RAIN) || intensity <= 0.0) return
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val simulation = remember(snow, weather.seed, weather.visualPrecipitationIntensity, weather.thunderstorm) {
        PanelWeatherSimulation(snow, weather.visualPrecipitationIntensity, weather.seed.toInt() xor 0x4b1d, weather.thunderstorm)
    }
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle
    }
    var active by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) ?: true) }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) active = true
            else if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) active = false
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val pageActive = LocalNativePageActive.current
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember(simulation) { mutableStateOf(PanelWeatherFrame()) }
    var elapsedSec by remember(simulation) { mutableDoubleStateOf(0.0) }

    LaunchedEffect(active, pageActive, ui.reduceMotion, simulation, bounds, density) {
        if (!active || !pageActive || bounds.width <= 0 || bounds.height <= 0) return@LaunchedEffect
        val width = bounds.width / density.toDouble()
        val height = bounds.height / density.toDouble()
        if (ui.reduceMotion) {
            frame = simulation.frame(width, height, still = true)
            return@LaunchedEffect
        }
        var last = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                if (last == 0L || now - last >= 30_000_000L) {
                    val dt = if (last == 0L) 0.0 else ((now - last) / 1e9).coerceIn(0.0, 0.05)
                    frame = simulation.frame(width, height, dt)
                    elapsedSec += dt
                    last = now
                }
            }
        }
    }

    val reducedMotion = ui.reduceMotion
    Canvas(modifier.onSizeChanged { bounds = it }) {
        val width = size.width / density
        val height = size.height / density
        if (width <= 1f || height <= 1f) return@Canvas
        withTransform({ scale(density, density, pivot = Offset.Zero) }) {
            val current = frame
            val seamH = min(56f, height * 0.22f)
            if (snow) {
                if (!wide) {
                    val washTop = if (dark) Color(0x1C9BC0D4) else Color(0x145E8399)
                    drawRect(
                        Brush.verticalGradient(0f to washTop, 1f to Color.Transparent, startY = 0f, endY = seamH),
                        Offset.Zero,
                        Size(width, seamH),
                    )
                    paperTopSnowEaves(width, height, weather.visualPrecipitationIntensity, dark)
                }
                // Sparse, calm snowflakes fading gently over the lower workbench.
                val limit = if (reducedMotion) 8 else min(24, current.flakes.size)
                for (i in 0 until limit) {
                    val flake = current.flakes[i]
                    val yFade = (1f - (flake.y.toFloat() / height) * 0.65f).coerceIn(0.18f, 1f)
                    paperSnowflake(flake, dark, yFade * (if (reducedMotion) 0.65f else 0.85f))
                }
            } else {
                val washTop = if (dark) Color(0x208AB2C4) else Color(0x16416675)
                drawRect(
                    Brush.verticalGradient(0f to washTop, 1f to Color.Transparent, startY = 0f, endY = seamH),
                    Offset.Zero,
                    Size(width, seamH),
                )
                paperRainStreaks(width, height, intensity, elapsedSec, weather.seed.toInt(), dark, reducedMotion)
                // Subtle eaves beads derived from the bounded rain simulation.
                val beadLimit = min(10, current.drops.size)
                for (i in 0 until beadLimit) {
                    paperEavesBead(current.drops[i], height, dark, reducedMotion)
                }
            }
            current.lightning?.let { strike ->
                paperStormWash(width, height, strike, current.lightningAgeMs, dark)
            }
        }
    }
}

private fun DrawScope.paperRainStreaks(
    width: Float,
    height: Float,
    intensity: Double,
    elapsedSec: Double,
    seed: Int,
    dark: Boolean,
    still: Boolean,
) {
    val count = if (still) (6 + (intensity * 6).toInt()) else (10 + (intensity * 14).toInt())
    val ink = if (dark) Color(0xFFA7C7D4) else Color(0xFF476A78)
    val streakLen = (10f + intensity.toFloat() * 8f)
    val speed = 115.0 + intensity * 85.0
    val slopeX = -0.22f // Gentle architectural slant
    for (i in 0 until count) {
        val h1 = sin((i + 1) * 12.9898 + seed * 0.013) * 43758.5453
        val u = (h1 - floor(h1)).toFloat()
        val h2 = sin((i + 1) * 78.233 + seed * 0.029) * 24634.6345
        val v = (h2 - floor(h2)).toFloat()
        val depthScale = 0.72f + (i % 3) * 0.16f
        val cycle = (height + streakLen * 2f).toDouble()
        val y = if (still) {
            (v * height * 0.84f)
        } else {
            (((v * cycle + elapsedSec * speed * depthScale) % cycle) - streakLen).toFloat()
        }
        val baseX = (u * (width + 40f) - 10f) + y * slopeX
        val px = floor(baseX / 2f) * 2f
        val py = floor(y / 2f) * 2f
        val verticalFade = (1f - (py / height).coerceIn(0f, 1f) * 0.72f) * (py / 18f).coerceIn(0f, 1f)
        val alpha = (if (dark) 0.24f else 0.19f) * depthScale * verticalFade
        if (alpha <= 0.01f) continue
        val steps = max(3, (streakLen * depthScale / 3f).toInt())
        for (s in 0 until steps) {
            val sy = py + s * 3f
            val sx = floor((px + s * 3f * slopeX) / 2f) * 2f
            val segAlpha = alpha * (0.45f + 0.55f * (s.toFloat() / steps))
            drawRect(ink.copy(alpha = segAlpha), Offset(sx, sy), Size(1.5f, 2.5f))
        }
    }
}

private fun DrawScope.paperEavesBead(drop: GlassRaindrop, height: Float, dark: Boolean, still: Boolean) {
    val x = floor(drop.x / 2.0).toFloat() * 2f
    // Confine eaves beads to the upper third of the paper surface so digits remain clean.
    val y = (drop.y.toFloat() * 0.42f).coerceIn(0f, height * 0.48f)
    val fade = (1f - y / (height * 0.50f)).coerceIn(0f, 1f) * (if (still) 0.75f else min(1f, (drop.age / 0.35).toFloat()))
    if (fade <= 0.02f) return
    val body = if (dark) Color(0xFFB5D4E0) else Color(0xFF3E616E)
    val gleam = if (dark) Color(0xFFEAF7FC) else Color(0xFF7FA6B5)
    val baseAlpha = (if (dark) 0.30f else 0.22f) * fade
    drawRect(body.copy(alpha = baseAlpha), Offset(x, floor(y / 2f) * 2f), Size(2f, 3f))
    drawRect(gleam.copy(alpha = baseAlpha * 1.15f), Offset(x, floor(y / 2f) * 2f), Size(1f, 1.5f))
    if (!still && drop.vy > 3.0) {
        val tail = min(8f, (drop.vy * 0.35).toFloat())
        drawRect(body.copy(alpha = baseAlpha * 0.42f), Offset(x, floor(y / 2f) * 2f - tail), Size(1.5f, tail))
    }
}

private fun DrawScope.paperTopSnowEaves(width: Float, height: Float, intensity: Double, dark: Boolean) {
    val maxDepth = (3.5 + intensity.coerceIn(0.0, 1.0) * 4.5).coerceAtMost(height * 0.035)
    val snowCap = if (dark) Color(0xFFDCECF4) else Color(0xFFFFFFFF)
    val snowEdge = if (dark) Color(0xFF6B8EA3) else Color(0xFF9CB4C2)
    var x = 0f
    while (x < width) {
        val wave = (sin(x * 0.043) + cos(x * 0.091) + 2.0) * 0.25
        val local = max(1f, floor((maxDepth * (0.45 + wave * 0.55)) + 0.5).toFloat())
        val segW = min(4f, width - x)
        drawRect(snowCap.copy(alpha = if (dark) 0.36f else 0.78f), Offset(x, 0f), Size(segW, local))
        drawRect(snowEdge.copy(alpha = if (dark) 0.28f else 0.34f), Offset(x, local), Size(segW, 1.5f))
        x += 4f
    }
}

private fun DrawScope.paperSnowflake(flake: PanelSnowflake, dark: Boolean, opacity: Float) {
    val foreground = flake.radius > 1.55
    val x = floor(flake.x + 0.5).toFloat()
    val y = floor(flake.y + 0.5).toFloat()
    val tint = if (dark) Color(0xFFE4F2F8) else Color(0xFF7B9EB0)
    val core = if (dark) Color(0xFFFFFFFF) else Color(0xFFDCEBF2)
    val alpha = opacity * (if (dark) (if (foreground) 0.44f else 0.24f) else (if (foreground) 0.42f else 0.24f))
    if (!foreground) {
        drawRect(tint.copy(alpha = alpha), Offset(x, y), Size(2f, 2f))
        return
    }
    drawRect(tint.copy(alpha = alpha), Offset(x - 2f, y), Size(5f, 1f))
    drawRect(tint.copy(alpha = alpha), Offset(x, y - 2f), Size(1f, 5f))
    drawRect(core.copy(alpha = alpha * 0.9f), Offset(x, y), Size(1f, 1f))
}

private fun DrawScope.paperStormWash(width: Float, height: Float, strike: PanelLightning, ageMs: Double, dark: Boolean) {
    val pulse = PanelWeatherPhysics.lightningOpacity(ageMs).toFloat()
    if (pulse <= 0.01f) return
    val washColor = if (dark) Color(0xFF9AC5F0) else Color(0xFF5D88B8)
    val originX = strike.x.toFloat().coerceIn(width * 0.12f, width * 0.88f)
    val radius = max(width * 0.65f, 180f)
    drawRect(
        Brush.radialGradient(
            listOf(washColor.copy(alpha = pulse * (if (dark) 0.16f else 0.11f)), Color.Transparent),
            center = Offset(originX, 0f),
            radius = radius,
        ),
        Offset.Zero,
        Size(width, min(height, radius)),
    )
    // Restrained distant top-edge hairline flicker rather than a full-panel bolt.
    val endY = min(height * 0.24f, 64f)
    val scaleX = (width * 0.055f).coerceIn(10f, 24f)
    val path = Path().apply {
        strike.offsets.forEachIndexed { index, offset ->
            val px = originX + offset.toFloat() * scaleX
            val py = endY * index / (strike.offsets.size - 1)
            if (index == 0) moveTo(px, py) else lineTo(px, py)
        }
    }
    drawPath(path, washColor.copy(alpha = pulse * (if (dark) 0.34f else 0.22f)), style = Stroke(if (ageMs < 165) 1.8f else 1f))
}
