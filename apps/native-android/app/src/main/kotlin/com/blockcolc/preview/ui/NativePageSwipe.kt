package com.blockcolc.preview.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

private val pageOrder=listOf("timer","tasks","statistics","settings")
private const val PAGE_SPRING_STIFFNESS=780f

/** Positions and release velocities are in page widths, so a resize also
 * preserves the visible proportion of a partially dragged page. */
internal class NativePageTravel(initial:String) {
    var origin by mutableStateOf(initial)
        private set
    var target by mutableStateOf<String?>(null)
        private set
    private var offset by mutableFloatStateOf(0f)
    private var anchor=0f
    private var velocity=0f
    private var flight:Job?=null
    var destination=initial
        private set

    private fun edge(key:String)=if(pageOrder.indexOf(key)>pageOrder.indexOf(origin))-1f else 1f
    private fun neighbor(delta:Float)=pageOrder.getOrNull(pageOrder.indexOf(origin)+if(delta<0)1 else -1)

    fun position(key:String,requested:String):Float {
        val other=target?:requested.takeUnless{it==origin}?:return 0f
        return when(key){origin->offset;other->offset-edge(other);else->0f}
    }

    fun reset(key:String){
        flight?.cancel();flight=null
        origin=key;target=null;destination=key;offset=0f;velocity=0f
    }

    fun catchMotion():Boolean {
        if(flight?.isActive!=true)return false
        flight?.cancel();flight=null;velocity=0f
        return true
    }

    fun beginDrag(dx:Float):Boolean {
        if(target==null&&neighbor(dx)==null)return false
        catchMotion()
        anchor=offset
        return true
    }

    fun drag(distance:Float):String? {
        val proposed=(anchor+distance).coerceIn(-1f,1f)
        if(proposed!=0f){
            val other=target?.takeIf{edge(it)*proposed>0f}?:neighbor(proposed)
            if(other==null){offset=0f;return target}
            target=other
        }
        offset=proposed
        return target
    }

    fun releaseDestination(speed:Float,flingThreshold:Float):String {
        val other=target?:return origin
        val directed=speed*edge(other)
        return if(directed>=flingThreshold||directed> -flingThreshold&&abs(offset)>.24f)other else origin
    }

    fun settle(key:String,scope:CoroutineScope,reduced:Boolean,initialVelocity:Float=velocity,onSettled:(String)->Unit) {
        flight?.cancel();flight=null
        var launchVelocity=initialVelocity
        if(key!=origin&&key!=target){
            // A jump to a third tab starts from the page occupying most of the screen.
            if(abs(offset)>.5f)target?.let{origin=it}
            target=key;offset=0f;launchVelocity=0f
        }
        destination=key
        val end=if(key==origin)0f else edge(key)
        fun finish(){
            flight=null;origin=key;target=null;offset=0f;velocity=0f
            onSettled(key)
        }
        if(reduced||target==null||abs(end-offset)<.001f){finish();return}
        val limit=edge(checkNotNull(target))
        val remaining=end-offset
        // Bound forward momentum by the remaining travel to avoid coasting
        // past the endpoint while the visible frame is held at the edge.
        val speed=if(launchVelocity*remaining>0){
            val maximum=abs(remaining)*sqrt(PAGE_SPRING_STIFFNESS)
            launchVelocity.coerceIn(-maximum,maximum)
        }else launchVelocity
        flight=scope.launch {
            val travel=Animatable(offset,visibilityThreshold=.003f)
            travel.animateTo(end,spring(dampingRatio=1f,stiffness=PAGE_SPRING_STIFFNESS),initialVelocity=speed.coerceIn(-5f,5f)){
                offset=value.coerceIn(minOf(0f,limit),maxOf(0f,limit))
                this@NativePageTravel.velocity=this.velocity
            }
            finish()
        }
    }
}

/** Observe after children: world rotation, time pickers, heatmaps and sliders
 * keep their gestures. Only an unclaimed, horizontal single-finger drag can
 * become page navigation. A touch can catch a page already in motion. */
internal fun Modifier.nativePageSwipe(enabled:Boolean,excluded:(Offset)->Boolean,
    catchMotion:()->Boolean,resumeMotion:()->Unit,
    onStart:(Float)->Boolean,onDrag:(Float)->Unit,onEnd:(Float)->Unit,onCancel:()->Unit):Modifier=composed {
    val exclude=rememberUpdatedState(excluded);val start=rememberUpdatedState(onStart)
    val catchFlight=rememberUpdatedState(catchMotion);val resume=rememberUpdatedState(resumeMotion)
    val drag=rememberUpdatedState(onDrag);val end=rememberUpdatedState(onEnd);val cancel=rememberUpdatedState(onCancel)
    pointerInput(enabled){
        if(!enabled)return@pointerInput
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Main)
            if(exclude.value(down.position))return@awaitEachGesture
            val caught=catchFlight.value()
            if(caught)down.consume()
            val velocity=VelocityTracker().apply{addPosition(down.uptimeMillis,down.position)}
            var claimed=false;var ended=false
            try {
                while(true){
                    val event=awaitPointerEvent(PointerEventPass.Main)
                    if(event.changes.size!=1)break
                    val change=event.changes.firstOrNull{it.id==down.id}?:break
                    if(change.isConsumed)break
                    velocity.addPosition(change.uptimeMillis,change.position)
                    if(!change.pressed){if(claimed){ended=true;end.value(velocity.calculateVelocity().x)};break}
                    val distance=change.position-down.position
                    if(!claimed){
                        if(abs(distance.y)>viewConfiguration.touchSlop&&abs(distance.y)>=abs(distance.x))break
                        if(abs(distance.x)<viewConfiguration.touchSlop*1.3f)continue
                        if(!start.value(distance.x))break
                        claimed=true
                    }
                    if(change.positionChange()!=Offset.Zero){change.consume();drag.value(distance.x)}
                }
            }finally{
                if(claimed&&!ended)cancel.value()
                else if(caught&&!claimed)resume.value()
            }
        }
    }
}
