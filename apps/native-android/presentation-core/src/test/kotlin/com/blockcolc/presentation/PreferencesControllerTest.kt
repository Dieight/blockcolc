package com.blockcolc.presentation

import org.junit.Assert.*
import org.junit.Test

class PreferencesControllerTest {
    @Test fun spatialAudioAndScreenSpacePreferencesSurviveBothSwitches(){
        val source = ClientPreferences(
            ambience = Ambience(enabled = true, spatial = true, volume = 73),
            interfaceStyle = "immersive", reduceMotion = true, reduceTransparency = true,
        )
        val memory = Memory(source.canonical())
        val first = PreferencesController(memory)
        assertEquals(source, first.load().value)
        first.update { it.copy(interfaceStyle = "classic") }
        val classic = PreferencesController(memory)
        assertEquals(source.copy(interfaceStyle = "classic"), classic.load().value)
        classic.update { it.copy(interfaceStyle = "immersive") }
        assertEquals(source, PreferencesController(memory).load().value)
    }

    @Test fun switchingInterfaceKeepsPreferencesAndRollsBackOnWriteFailure(){
        val original=ClientPreferences(language="en",minimalMode=true,focusGlassTransparency=62,themeMode="dark")
        val oldWire=org.json.JSONObject(original.canonical())
        for(key in listOf("interfaceStyle","reduceTransparency","reduceMotion"))assertFalse(oldWire.has(key))
        val memory=Memory(oldWire.toString())
        val controller=PreferencesController(memory)
        assertEquals(original,controller.load().value)
        val immersive=original.copy(interfaceStyle="immersive",reduceTransparency=true,reduceMotion=true)
        controller.update{immersive}
        assertEquals(immersive,PreferencesController(memory).load().value)
        memory.fail=true
        assertTrue(runCatching{controller.update{it.copy(interfaceStyle="classic")}}.isFailure)
        assertEquals(immersive,controller.load().value)
        memory.fail=false
        controller.update{original}
        assertEquals(original.canonical(),memory.text)
        assertEquals(original,ClientPreferences.parse(oldWire.put("interfaceStyle","unknown").put("reduceMotion","true")))
        assertTrue(runCatching{controller.update{it.copy(interfaceStyle="unknown")}}.isFailure)
    }
    private class Memory(var text:String?=null):PreferencesStorage {
        var writes=0;var fail=false
        override fun read()=text
        override fun write(canonical:String){if(fail)error("Storage unavailable");text=canonical;writes++}
    }
    @Test fun allThreeFontChoicesSurviveReloadAndFailedChangesRetainTheSavedMode(){
        val storage=Memory();val controller=PreferencesController(storage)
        for(mode in listOf("pixel","system","mixed")){
            controller.update{it.copy(fontStyle=mode)}
            assertEquals(mode,PreferencesController(storage).load().value.fontStyle)
        }
        storage.fail=true
        assertTrue(runCatching{controller.update{it.copy(fontStyle="system")}}.isFailure)
        assertEquals("mixed",controller.load().value.fontStyle)
        assertEquals("mixed",PreferencesController(storage).load().value.fontStyle)
    }
    @Test fun retiredPixelLightingLoadsAndSavesAsPaper(){
        val expected=ClientPreferences(lightingQuality="paper",themeMode="dark",fontStyle="mixed",minimalMode=true)
        val beta3=org.json.JSONObject(expected.canonical()).put("lightingQuality","pixel")
        val storage=Memory(beta3.toString());val controller=PreferencesController(storage)

        assertEquals(PreferencesState(expected),controller.load())
        assertTrue(runCatching{controller.update{it.copy(lightingQuality="pixel")}}.isFailure)
        assertEquals(0,storage.writes)

        controller.update{it.copy(focusMinutes=35)}
        assertEquals("paper",org.json.JSONObject(storage.text!!).getString("lightingQuality"))
        assertEquals(expected.copy(focusMinutes=35),PreferencesController(storage).load().value)
    }
    @Test fun retiredCustomRoomChoicesDoNotResetPreferencesOrSurviveNewSaves(){
        val desired=ClientPreferences(focusMinutes=30,language="en",fontStyle="mixed")
        val old=org.json.JSONObject(desired.canonical()).put("roomLayout",org.json.JSONObject().put("desk-center","bed").put("obsolete-slot","plant"))
        val storage=Memory(old.toString());val controller=PreferencesController(storage)
        assertEquals(desired,controller.load().value)
        controller.update{it.copy(focusMinutes=35)}
        assertFalse(org.json.JSONObject(storage.text!!).has("roomLayout"))
        assertEquals("en",PreferencesController(storage).load().value.language)
    }
    @Test fun adoptsOnlyAfterSuccessfulSaveAndDoesNotRewriteUnchangedValues(){
        val memory=Memory();val controller=PreferencesController(memory);assertEquals(ClientPreferences(),controller.load().value)
        controller.update{it};assertEquals(0,memory.writes)
        val saved=controller.update{it.copy(focusMinutes=30,language="en")};assertEquals(30,saved.value.focusMinutes)
        memory.fail=true;assertTrue(runCatching{controller.update{it.copy(focusMinutes=60)}}.isFailure)
        assertEquals(saved,controller.load());assertEquals(saved,PreferencesController(memory).load());assertEquals(1,memory.writes)
    }
    @Test fun malformedPreferencesDoNotBecomeBrokenDomainDataOrDisappearOnFailedRepair(){
        val memory=Memory("{bad");val controller=PreferencesController(memory);assertTrue(controller.load().readFailed)
        memory.fail=true;assertTrue(runCatching{controller.update{it.copy(themeMode="dark")}}.isFailure);assertEquals("{bad",memory.text);assertTrue(controller.load().readFailed)
        memory.fail=false;assertFalse(controller.update{it.copy(themeMode="dark")}.readFailed)
    }
    @Test fun partialChangesComposeOnTheLastAdoptedValueAndInvalidCandidatesNeverWrite(){
        val memory=Memory();val controller=PreferencesController(memory)
        controller.update{it.copy(focusMinutes=30)};controller.update{it.copy(ambience=it.ambience.copy(rainEnabled=true))}
        assertEquals(30,controller.load().value.focusMinutes);assertTrue(controller.load().value.ambience.rainEnabled)
        assertTrue(runCatching{controller.update{it.copy(focusMinutes=0)}}.isFailure);assertEquals(2,memory.writes)
    }
    @Test fun singleBuildingNarrativePreferencesRoundTripAndStayBackwardCompatible(){
        val memory=Memory();val controller=PreferencesController(memory)
        assertEquals("settlement",controller.load().value.worldDisplayMode)
        assertEquals("maquette",controller.load().value.singleBuildingBackdrop)
        val defaultsJson=org.json.JSONObject(ClientPreferences().canonical())
        assertFalse(defaultsJson.has("worldDisplayMode"))
        assertFalse(defaultsJson.has("singleBuildingBackdrop"))
        controller.update{it.copy(worldDisplayMode="single",singleBuildingBackdrop="sky")}
        val reloaded=PreferencesController(memory).load().value
        assertEquals("single",reloaded.worldDisplayMode)
        assertEquals("sky",reloaded.singleBuildingBackdrop)
        assertTrue(runCatching{controller.update{it.copy(worldDisplayMode="invalid")}}.isFailure)
        assertTrue(runCatching{controller.update{it.copy(singleBuildingBackdrop="void")}}.isFailure)
        assertEquals("single",PreferencesController(memory).load().value.worldDisplayMode)
    }
}
