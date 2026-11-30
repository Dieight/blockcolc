package com.blockcolc.preview.ui

import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.R
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable fun NativeBrand(modifier:Modifier=Modifier){
    val reduced=LocalNativeUi.current.reduceMotion
    val scale=remember{Animatable(1f)}
    val sprout=remember{Animatable(0f)}
    var taps by remember{mutableIntStateOf(0)}
    var firstTap by remember{mutableLongStateOf(0)}
    var press by remember{mutableIntStateOf(0)}
    var seed by remember{mutableIntStateOf(0)}
    LaunchedEffect(press,reduced){
        if(press==0||reduced){scale.snapTo(1f);return@LaunchedEffect}
        scale.animateTo(.80f,tween(75))
        scale.animateTo(1.12f,tween(105))
        scale.animateTo(1f,spring(.55f,480f))
    }
    LaunchedEffect(seed,reduced){
        if(seed==0)return@LaunchedEffect
        sprout.snapTo(if(reduced)1f else 0f)
        if(!reduced)sprout.animateTo(1f,tween(560,easing=LinearEasing))
        delay(700)
        sprout.snapTo(0f)
    }
    Box(modifier.size(44.dp).clickable(
        interactionSource=remember{MutableInteractionSource()},indication=null,role=Role.Button,
    ){
        press++
        val now=SystemClock.uptimeMillis()
        if(taps==0||now-firstTap>850){firstTap=now;taps=0}
        taps++
        if(taps==3){taps=0;seed++}
    }.semantics{contentDescription="blockcolc"},contentAlignment=Alignment.Center){
        Image(painterResource(R.drawable.native_brand),null,Modifier.fillMaxSize().padding(6.dp).graphicsLayer{
            transformOrigin=TransformOrigin(.5f,1f)
            scaleY=scale.value;scaleX=2f-scale.value
        })
        val leaf=MaterialTheme.colorScheme.primary
        Canvas(Modifier.matchParentSize()){
            val t=sprout.value
            if(t<=0f)return@Canvas
            val unit=nativePixelCell(size.minDimension/24)
            val x=size.width-5*unit
            val y=size.height-3*unit
            if(t<.48f){
                val flight=t/.48f
                val dx=((flight-1)*5).roundToInt()
                val dy=(-6*(1-flight)-4*sin(Math.PI*flight)).roundToInt()
                drawRect(Color(0xffcf8a47),Offset(x+dx*unit,y+dy*unit),Size(2*unit,unit))
            }else{
                val stem=(1+3*(t-.48f)/.52f).roundToInt()
                drawRect(Color(0xffac7145),Offset(x-unit,y),Size(4*unit,unit))
                drawRect(leaf,Offset(x,y-stem*unit),Size(unit,stem*unit))
                if(stem>=2)drawRect(leaf,Offset(x-2*unit,y-stem*unit),Size(2*unit,unit))
                if(stem>=3)drawRect(leaf,Offset(x+unit,y-(stem+1)*unit),Size(2*unit,unit))
            }
        }
    }
}

/** The same twelve-cell chest at rest. Only the lid moves when someone
 * knocks on it. The brick and the lid return to their original positions. */
@Composable internal fun NativeMonumentChest(serial:Int,modifier:Modifier,color:Color){
    val rows=LocalNativeUi.current.resources.icons.getValue("chest")
    val reduced=LocalNativeUi.current.reduceMotion
    val active=LocalNativePageActive.current
    val peek=remember{Animatable(0f)}
    var played by remember{mutableIntStateOf(0)}
    LaunchedEffect(serial,active,reduced){
        peek.snapTo(0f)
        val play=serial!=played&&active
        played=serial
        if(!play)return@LaunchedEffect
        if(reduced){peek.snapTo(.5f);delay(560)}
        else peek.animateTo(1f,tween(760,easing=LinearEasing))
        peek.snapTo(0f)
    }
    Canvas(modifier){
        val unit=nativePixelCell(size.minDimension/12)
        val left=nativePixelOrigin(size.width,12*unit)
        val top=nativePixelOrigin(size.height,12*unit)
        val t=peek.value
        val lift=minOf(t/.22f,(1f-t)/.26f,1f).coerceAtLeast(0f)
        val lid=(lift*2).roundToInt()
        for(y in rows.indices)for(x in rows[y].indices)if(rows[y][x]=='1'){
            drawRect(color,Offset(left+x*unit,top+(if(y<=4)y-lid else y)*unit),Size(unit,unit))
        }
        if(t in .18f.. .78f){
            val arc=sin(Math.PI*(t-.18f)/.6f).toFloat()
            val y=top+(4-(arc*4).roundToInt())*unit
            val x=left+5*unit
            drawRect(Color(0xffae7049),Offset(x,y),Size(4*unit,2*unit))
            drawRect(Color(0xffdfae77),Offset(x,y),Size(4*unit,unit))
            drawRect(Color(0xff805038),Offset(x+3*unit,y+unit),Size(unit,unit))
        }
    }
}
