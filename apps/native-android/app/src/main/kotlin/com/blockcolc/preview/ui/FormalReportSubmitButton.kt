package com.blockcolc.preview.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Razor-sharp Gallery submit action for both ordinary progress rows and the
 * unified multi-round report button. Runs a left-to-right curtain sweep while
 * pressed/saving, pops a crisp pixel checkmark with a single specular sheen on
 * delivery, and settles to zero idle redraws. */
@Composable internal fun FormalReportSubmitButton(
    label:String,
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    pending:Boolean=false,
    delivered:Boolean=false,
    enabled:Boolean=true,
    emphasized:Boolean=false,
    dimmed:Boolean=false,
    primaryReady:Boolean=false,
){
    val ui=LocalNativeUi.current
    val reduce=ui.reduceMotion
    val glassLightInk=LocalNativeGlassLightInk.current
    val colors=MaterialTheme.colorScheme.readingSurface(glassLightInk)
    val dark=glassLightInk?:(colors.background.luminance()<.5f)
    val context=LocalContext.current
    val view=LocalView.current
    val interaction=remember{MutableInteractionSource()}
    val pressed by interaction.collectIsPressedAsState()

    val curtain=remember{Animatable(if(delivered)1f else if(pending)0.68f else 0f)}
    val sheen=remember{Animatable(-0.45f)}
    val pendingSweep=remember{Animatable(-0.35f)}
    val checkScale=remember{Animatable(if(delivered)1f else 0f)}
    val settleScale=remember{Animatable(1f)}
    val bracketExpand=remember{Animatable(if(delivered)1f else 0f)}
    var prevDelivered by remember{mutableStateOf(delivered)}

    LaunchedEffect(pressed,pending,delivered,enabled,reduce){
        when{
            delivered->{
                if(reduce)curtain.snapTo(1f)
                else curtain.animateTo(1f,tween(240,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            pending->{
                if(reduce)curtain.snapTo(1f)
                else curtain.animateTo(1f,tween(280,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            pressed&&enabled->{
                if(reduce)curtain.snapTo(0.96f)
                else curtain.animateTo(0.96f,tween(240,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            else->{
                if(reduce)curtain.snapTo(0f)
                else if(curtain.value>0f)curtain.animateTo(0f,tween(220,easing=FastOutSlowInEasing))
            }
        }
    }
    LaunchedEffect(pending,reduce){
        if(pending&&!reduce){
            while(true){
                pendingSweep.snapTo(-0.35f)
                pendingSweep.animateTo(1.35f,tween(960,easing=FastOutSlowInEasing))
                delay(180)
            }
        }else pendingSweep.snapTo(-0.35f)
    }
    LaunchedEffect(delivered,reduce){
        val rising=delivered&&!prevDelivered
        prevDelivered=delivered
        if(delivered){
            if(rising){
                NativeTactileAudio.tick(context,1480f)
                val haptic=if(android.os.Build.VERSION.SDK_INT>=30)android.view.HapticFeedbackConstants.CONFIRM
                    else android.view.HapticFeedbackConstants.KEYBOARD_TAP
                view.performHapticFeedback(haptic)
            }
            if(reduce){
                checkScale.snapTo(1f)
                bracketExpand.snapTo(1f)
                settleScale.snapTo(1f)
                sheen.snapTo(1.45f)
            }else{
                bracketExpand.snapTo(0f)
                bracketExpand.animateTo(1f,tween(220,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
        }else{
            checkScale.snapTo(0f)
            bracketExpand.snapTo(0f)
            sheen.snapTo(-0.45f)
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            checkScale.snapTo(0.45f)
            checkScale.animateTo(1f,spring(dampingRatio=0.52f,stiffness=560f))
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            settleScale.snapTo(0.985f)
            settleScale.animateTo(1.016f,tween(115,easing=FastOutSlowInEasing))
            settleScale.animateTo(1f,spring(dampingRatio=0.62f,stiffness=480f))
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            delay(70)
            sheen.snapTo(-0.40f)
            sheen.animateTo(1.40f,tween(540,easing=CubicBezierEasing(0.22f,1f,0.36f,1f)))
        }
    }

    val rowAlpha by animateFloatAsState(
        targetValue=when{
            dimmed->0.36f
            !enabled&&!pending&&!delivered->0.56f
            else->1f
        },
        animationSpec=tween(if(reduce)0 else 210,easing=FastOutSlowInEasing),
        label="report-row-alpha",
    )
    val pressScale by animateFloatAsState(
        targetValue=if(pressed&&enabled&&!reduce)0.984f else 1f,
        animationSpec=tween(if(reduce)0 else if(pressed)65 else 130,easing=FastOutSlowInEasing),
        label="report-press-scale",
    )
    val pineFill=if(dark)Color(0xff52b77d)else Color(0xff256244)
    val pineInk=if(dark)Color(0xff08120c)else Color.White
    val readyTint=if(dark)Color(0xff17291f).copy(alpha=0.92f)else Color(0xffe1eee6).copy(alpha=0.94f)
    val idleTint=if(primaryReady&&!enabled)colors.surface.copy(alpha=0.44f)
        else if(primaryReady||emphasized)readyTint
        else colors.surface.copy(alpha=if(dark)0.76f else 0.84f)
    val baseBg by animateColorAsState(
        targetValue=idleTint,
        animationSpec=tween(if(reduce)0 else 180),
        label="report-base-bg",
    )
    val borderColor by animateColorAsState(
        targetValue=when{
            delivered||pending->pineFill
            emphasized&&enabled->colors.primary.copy(alpha=0.88f)
            primaryReady&&enabled->colors.primary.copy(alpha=0.72f)
            else->colors.outlineVariant.copy(alpha=if(enabled)0.92f else 0.45f)
        },
        animationSpec=tween(if(reduce)0 else 180),
        label="report-border",
    )
    val idleInk by animateColorAsState(
        targetValue=if((emphasized||primaryReady)&&enabled)(if(dark)Color(0xff84e0a8)else Color(0xff1f573b))else colors.onSurface,
        animationSpec=tween(if(reduce)0 else 140),
        label="report-idle-ink",
    )

    @Composable fun ButtonContent(ink:Color,rowModifier:Modifier=Modifier){
        Row(
            rowModifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
        ){
            CompositionLocalProvider(LocalContentColor provides ink){
                when{
                    pending->NativeBusy(Modifier.size(18.dp))
                    delivered->PixelGlyph(
                        "check",
                        Modifier.size(18.dp).graphicsLayer{
                            val s=checkScale.value
                            scaleX=s;scaleY=s;alpha=s.coerceIn(0f,1f)
                        },
                        ink,
                    )
                    emphasized&&enabled->PixelGlyph("check",Modifier.size(16.dp),ink.copy(alpha=0.88f))
                }
                Text(label,color=ink,style=MaterialTheme.typography.bodyLarge,maxLines=1)
            }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min=50.dp)
            .graphicsLayer{
                alpha=rowAlpha
                val s=pressScale*settleScale.value
                scaleX=s
                scaleY=s
                if(pressed&&enabled&&!reduce)translationY=1.dp.toPx()
            }
            .clickable(enabled=enabled&&!pending&&!delivered,role=Role.Button,interactionSource=interaction,indication=null){
                NativeTactileAudio.tick(context,1220f)
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            .border(1.dp,borderColor)
            .background(baseBg)
            .semantics{if(pending||delivered)stateDescription=label},
        contentAlignment=Alignment.Center,
    ){
        Canvas(Modifier.matchParentSize()){
            val c=curtain.value.coerceIn(0f,1f)
            if(c>0f){
                val fillW=size.width*c
                drawRect(pineFill,Offset.Zero,Size(fillW,size.height))
                // Crisp subtle top bevel hairline on active pine curtain
                drawRect(Color.White.copy(alpha=if(dark)0.24f else 0.18f),Offset.Zero,Size(fillW,1.2.dp.toPx()))
                // Leading vertical edge spark while curtain is sweeping
                if(c<0.995f){
                    val edgeW=2.dp.toPx()
                    drawRect(Color.White.copy(alpha=0.38f),Offset((fillW-edgeW).coerceAtLeast(0f),0f),Size(edgeW,size.height))
                }
            }
            if(pending&&!reduce&&c>0.05f){
                val band=size.width*0.30f
                val cx=size.width*c*pendingSweep.value
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent,Color.White.copy(alpha=0.18f),Color.Transparent),cx-band,cx+band),
                    Offset.Zero,
                    Size(size.width*c,size.height),
                )
            }
            if(delivered&&!reduce&&sheen.value in -0.39f..1.39f){
                val band=size.width*0.30f
                val cx=size.width*sheen.value
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent,Color.White.copy(alpha=if(dark)0.32f else 0.28f),Color.Transparent),cx-band,cx+band),
                )
            }
            val b=bracketExpand.value.coerceIn(0f,1f)
            if(b>0.01f){
                val len=6.dp.toPx()*b
                val t=1.5.dp.toPx()
                val col=pineInk.copy(alpha=0.72f*b)
                drawRect(col,Offset(2.dp.toPx(),2.dp.toPx()),Size(len,t))
                drawRect(col,Offset(2.dp.toPx(),2.dp.toPx()),Size(t,len))
                drawRect(col,Offset(size.width-2.dp.toPx()-len,2.dp.toPx()),Size(len,t))
                drawRect(col,Offset(size.width-2.dp.toPx()-t,2.dp.toPx()),Size(t,len))
                drawRect(col,Offset(2.dp.toPx(),size.height-2.dp.toPx()-t),Size(len,t))
                drawRect(col,Offset(2.dp.toPx(),size.height-2.dp.toPx()-len),Size(t,len))
                drawRect(col,Offset(size.width-2.dp.toPx()-len,size.height-2.dp.toPx()-t),Size(len,t))
                drawRect(col,Offset(size.width-2.dp.toPx()-t,size.height-2.dp.toPx()-len),Size(t,len))
            }
        }
        val isSplitting by remember{derivedStateOf{val f=curtain.value;f>0.001f&&f<0.999f}}
        val isFilled by remember{derivedStateOf{curtain.value>=0.999f}}
        // Keep one stable base slot identity and defer curtain.value reads to drawWithContent.
        ButtonContent(
            if(isFilled)pineInk else idleInk,
            if(isSplitting)Modifier.drawWithContent{
                val split=size.width*curtain.value.coerceIn(0f,1f)
                clipRect(left=split){this@drawWithContent.drawContent()}
            } else Modifier,
        )
        if(isSplitting){
            ButtonContent(
                pineInk,
                Modifier.clearAndSetSemantics{}.drawWithContent{
                    val split=size.width*curtain.value.coerceIn(0f,1f)
                    clipRect(right=split){this@drawWithContent.drawContent()}
                },
            )
        }
    }
}
