package com.blockcolc.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MotionHandoffTest {
    @get:Rule val compose=createComposeRule()

    @Test fun firstWorldFrameAcceptsTouchWhileItsLoaderIsStillFading(){
        var loading by mutableStateOf(true)
        var taps=0
        val worldColor=Color(0xff18478f)
        val resources=UiResources.load()
        compose.setContent {
            NativeTheme(ClientPreferences(themeMode="light"),resources){
                Box(Modifier.size(200.dp).testTag("viewport")){
                    Box(Modifier.fillMaxSize().background(worldColor).clickable{taps++})
                    NativeWorldLoadingCover(loading,if(loading).7f else 1f,Modifier.fillMaxSize())
                }
            }
        }
        val viewport=compose.onNodeWithTag("viewport")
        fun corner()=viewport.captureToImage().toPixelMap()[4,4]
        compose.mainClock.autoAdvance=false
        val covered=corner()
        viewport.performTouchInput{click()}
        compose.runOnIdle{assertEquals(0,taps);loading=false}
        compose.mainClock.advanceTimeBy(64)
        val fading=corner()
        assertNotEquals(covered,fading);assertNotEquals(worldColor,fading)
        viewport.performTouchInput{click()}
        compose.runOnIdle{assertEquals(1,taps)}
        compose.mainClock.advanceTimeBy(260)
        assertEquals(worldColor,corner())
    }

    @Test fun copyAcknowledgesTheWrittenCodeInPlaceAndCanBeRepeated(){
        val written=mutableListOf<String>()
        val clipboard=object:ClipboardManager{
            override fun getText():AnnotatedString?=null
            override fun setText(annotatedString:AnnotatedString){written+=annotatedString.text}
        }
        val code="000011112222333344"
        val resources=UiResources.load()
        compose.setContent{
            NativeTheme(ClientPreferences(language="en"),resources){
                CompositionLocalProvider(LocalClipboardManager provides clipboard){NativeCopyFriendCode(code)}
            }
        }
        val button=compose.onNodeWithContentDescription("Copy friend code")
        val acknowledged=SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Copied")
        button.performClick();button.assert(acknowledged)
        button.performClick();button.assert(acknowledged)
        compose.runOnIdle{assertEquals(listOf(code,code),written)}
        compose.waitUntil(3500){SemanticsProperties.StateDescription !in button.fetchSemanticsNode().config}
        button.assertIsEnabled()
    }

    @Test fun cancellingANewPressClearsTheAccentAfterAPreviousActivation(){
        var clicks=0
        val resources=UiResources.load()
        compose.setContent{
            NativeTheme(ClientPreferences(themeMode="light"),resources){
                NativeAction("Confirm",{clicks++},Modifier.size(240.dp,56.dp).testTag("confirm"))
            }
        }
        val button=compose.onNodeWithTag("confirm")
        fun inkAtEdge()=button.captureToImage().toPixelMap()[8,8]
        compose.mainClock.autoAdvance=false
        val idle=inkAtEdge()
        button.performClick()
        compose.mainClock.advanceTimeBy(760)
        button.performTouchInput{down(center)}
        compose.mainClock.advanceTimeBy(360)
        assertNotEquals(idle,inkAtEdge())
        button.performTouchInput{cancel()}
        compose.mainClock.advanceTimeBy(340)
        assertEquals(idle,inkAtEdge())
        compose.runOnIdle{assertEquals(1,clicks)}
    }

    @Test fun aPartiallyOpenedDisclosureRetracesFromItsCurrentHeight(){
        var expanded by mutableStateOf(false)
        val resources=UiResources.load()
        compose.setContent{
            NativeTheme(ClientPreferences(themeMode="light"),resources){
                Column{
                    NativeDisclosure("Options",expanded=expanded,onExpandedChange={expanded=it}){
                        Box(Modifier.size(180.dp,120.dp)){Text("Option")}
                    }
                    Text("Following row")
                }
            }
        }
        val header=compose.onNodeWithText("Options")
        val following=compose.onNodeWithText("Following row")
        fun top()=following.fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.autoAdvance=false
        val closed=top()
        header.performClick()
        compose.mainClock.advanceTimeBy(80)
        val duringOpen=top()
        assertTrue(duringOpen>closed)
        header.performClick()
        compose.mainClock.advanceTimeBy(108)
        val duringClose=top()
        assertTrue("$closed < $duringClose < $duringOpen",duringClose in closed..duringOpen)
        compose.mainClock.advanceTimeBy(260)
        assertEquals(closed,top(),1f)
        compose.onNodeWithText("Option").assertDoesNotExist()
    }
}
