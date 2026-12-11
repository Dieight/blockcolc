package com.blockcolc.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.*
import com.blockcolc.weather.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in Android ↔ local TLS ↔ real authenticated server ↔ simulated upstream, with real Compose settings.
 * The only CA passed to the production transport belongs to this separate instrumentation APK.
 * No permissions requested and no real location, real accounts or production requests. */
class WeatherRelayLoopbackTest {
    @get:Rule val compose=createComposeRule()
    @Test fun settingsConsentLiveFixtureAndFallback(){
        assumeTrue("Start the loopback test fixture first",InstrumentationRegistry.getArguments().getString("mockWeather")=="true")
        val testContext=InstrumentationRegistry.getInstrumentation().context
        val on=CloudTransport(testContext,"https://127.0.0.1:17819");val off=CloudTransport(testContext,"https://127.0.0.1:17820")
        var server=on;var account:String?=null;var token:String?=null
        var consent by mutableStateOf(false)
        val sent=mutableListOf<Pair<String,String?>>()
        val client=QWeatherClient(WeatherRelay({consent},{account}){path,body,_,request->
            sent+=path to body
            try{server.text(path,if(body==null)"GET" else "POST",token,body,10000,65536,request::bind,request::release)}
            catch(e:CloudFailure){throw RelayFailure.fromCloud(e.code)}
        }){1767225600000L}
        val point=WeatherCoordinates(39.923456,116.415678)
        var view by mutableStateOf(RealWeatherView(enabled=true,weather=WeatherSync.FALLBACK,astronomy=AstronomySync.UNAVAILABLE,
            weatherFailure=WeatherFailure.RELAY_CONSENT_REQUIRED))
        val strings=UiResources.load();val prefs=ClientPreferences(language="en")
        compose.setContent{NativeTheme(prefs,strings){Column{NativeWeatherSettings(true,false,view,{}, {},consent,{consent=true})}}}
        compose.onNodeWithText("Allow weather relay").performClick()
        assertEquals(WeatherResult.Unavailable(WeatherFailure.RELAY_LOGIN_REQUIRED),client.current(point,"en"));assertTrue(sent.isEmpty())
        val session=on.request("/v1/login","POST",null,JSONObject().put("username","weatherfixture").put("password","not-a-real-account-password")
            .put("deviceId","android_fixture_device").put("deviceName","test").toString())
        account=session.getJSONObject("account").getString("id");token=session.getString("token")
        server=off;assertEquals(WeatherResult.Unavailable(WeatherFailure.RELAY_DISABLED),client.current(point,"en"))
        assertEquals(listOf("/v1/weather/status" to null),sent);server=on
        val current=(client.current(point,"en") as WeatherResult.Available).value
        val grid=JSONObject(sent.last().second!!);assertEquals(399,grid.getInt("latitudeTenths"));assertEquals(1164,grid.getInt("longitudeTenths"));assertEquals(3,grid.length())
        val cal=(client.astronomy(point,WeatherLocationSource.FRESH) as WeatherResult.Available).value
        assertEquals(7,JSONObject(cal.canonical).getJSONArray("days").length())
        compose.runOnIdle{view=view.copy(weather=WeatherSync.AVAILABLE,astronomy=AstronomySync.CALENDAR,current=current,calendar=cal,weatherFailure=null)}
        compose.onNodeWithText("Fixture rain",substring=true).assertExists()
        val failure=client.current(WeatherCoordinates(42.1234,116.415678),"en") as WeatherResult.Unavailable
        assertEquals(WeatherFailure.PROVIDER_UNAVAILABLE,failure.reason)
        compose.runOnIdle{view=view.copy(weather=WeatherSync.FALLBACK,current=null,weatherFailure=failure.reason)}
        compose.onNodeWithText("Weather service unavailable. Using local weather.").assertExists()
    }
}
