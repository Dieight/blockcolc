package com.blockcolc.preview.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.PixelTransform
import kotlin.math.tan

/** The animated state is read by layer/draw blocks, keeping frame updates out
 * of page composition and world generation. A hidden page cancels its motion. */
@Composable internal fun NativeMotionGlyph(name:String,serial:Int,modifier:Modifier=Modifier,color:Color=LocalContentColor.current){
    val ui=LocalNativeUi.current;val active=LocalNativePageActive.current&&!ui.reduceMotion
    val countdown=name=="countdown"
    val glyph=if(countdown)"clock" else name
    // Reflect the assembled clock across y = -x in Cartesian coordinates.
    // Mirroring the complete animated layer also reverses both hands.
    val reflected=if(countdown)modifier.graphicsLayer{rotationZ=90f;scaleY=-1f} else modifier
    val icon=ui.resources.iconMotion[glyph]
    if(icon==null){PixelGlyph(glyph,reflected,color);return}
    val duration=remember(icon){icon.motions.values.maxOfOrNull{it.delay+it.duration}?:0}
    val time=remember(icon){Animatable(duration.toFloat())}
    var played by remember(icon){mutableIntStateOf(0)}
    LaunchedEffect(serial,active,icon){
        val play=active&&serial!=played&&duration>0
        played=serial
        if(play){
            time.snapTo(0f)
            time.animateTo(duration.toFloat(),tween(duration,easing=LinearEasing))
        }else time.snapTo(duration.toFloat())
    }
    val paths=remember(icon){icon.layers.map{PathParser().parsePathString(it.path).toPath()}}
    val paper=androidx.compose.material3.MaterialTheme.colorScheme.background
    Box(reflected.size(24.dp)){
        icon.layers.forEachIndexed{index,layer->val spec=icon.motions[layer.part]
            Canvas(Modifier.fillMaxSize().graphicsLayer{
                val state=if(time.value>=duration||spec==null)PixelTransform()else spec.at(time.value)
                val unit=nativePixelCell(minOf(size.width/icon.width,size.height/icon.height))
                val pivotX=(spec?.originX?:icon.minX+icon.width/2)-icon.minX
                val pivotY=(spec?.originY?:icon.minY+icon.height/2)-icon.minY
                transformOrigin=TransformOrigin(
                    (nativePixelOrigin(size.width,unit*icon.width)+pivotX*unit)/size.width.coerceAtLeast(1f),
                    (nativePixelOrigin(size.height,unit*icon.height)+pivotY*unit)/size.height.coerceAtLeast(1f))
                translationX=state.x*unit;translationY=state.y*unit
                scaleX=state.scaleX;scaleY=state.scaleY;rotationZ=state.rotation;rotationX=state.rotationX;alpha=state.opacity
                cameraDistance=state.perspective*unit.coerceAtLeast(1f)
            }){
                val unit=nativePixelCell(minOf(size.width/icon.width,size.height/icon.height))
                drawContext.canvas.save()
                drawContext.canvas.translate(nativePixelOrigin(size.width,unit*icon.width),nativePixelOrigin(size.height,unit*icon.height))
                drawContext.canvas.scale(unit,unit)
                drawContext.canvas.translate(-icon.minX,-icon.minY)
                val state=if(time.value>=duration||spec==null)PixelTransform()else spec.at(time.value)
                if(state.skewX!=0f){val x=spec?.originX?:0f;val y=spec?.originY?:0f;drawContext.canvas.translate(x,y);drawContext.canvas.skew(tan(state.skewX*Math.PI/180).toFloat(),0f);drawContext.canvas.translate(-x,-y)}
                drawPath(paths[index],if(layer.background)paper else color)
                drawContext.canvas.restore()
            }
        }
    }
}
