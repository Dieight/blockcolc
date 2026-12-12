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
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/** Two independent TLS connections through adb reverse, synthetic Ed25519 key verified by fake QWeather.
 * Test-context public certificates only. No GPS permission, production/real user credentials or network. */
class WeatherJwtLoopbackTest {
    @get:Rule val compose=createComposeRule()
    @Test fun consentIsolatedSigningDirectWeatherRefreshAndFallback(){
        assumeTrue("Start the isolated weather JWT fixture first",InstrumentationRegistry.getArguments().getString("mockWeather")=="true")
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val testContext=instrumentation.context
        val providerCert=testContext.assets.open("qweather-loopback-ca.pem").use{CertificateFactory.getInstance("X.509").generateCertificate(it)}
        val roots=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null);setCertificateEntry("fake-qweather",providerCert)}
        val trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(roots)}
        val secure=SSLContext.getInstance("TLS").apply{init(null,trust.trustManagers,null)}.socketFactory
        val on=CloudTransport(testContext,"https://127.0.0.1:17819");val off=CloudTransport(testContext,"https://127.0.0.1:17820")
        var issuer=on;var scope:Any?=null;var accountToken:String?=null;var elapsed=0L
        var consent by mutableStateOf(false)
        val sent=mutableListOf<String>();val issuedAt=mutableListOf<Long>()
        val tokens=WeatherTokenAccess({consent},{scope},{elapsed}){_,request->
            // The production signing endpoint and transport use POST with no user data/body.
            val path="/v1/weather/token"
            try{issuer.text(path,"POST",accountToken,null,8000,4096,request::bind,request::release).also{
                val jwt=JSONObject(it).getString("token").split('.')[1]
                val bytes=android.util.Base64.decode(jwt,android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
                issuedAt+=JSONObject(String(bytes,Charsets.UTF_8)).getLong("iat")
            }}
            catch(e:CloudFailure){throw WeatherTokenFailure.fromCloud(e.code)}
        }
        val client=QWeatherClient(tokens,{AndroidWeatherIdentity.read(instrumentation.targetContext)},{1767225600000L}){url->
            // Testing-only endpoint injection, strict certificate/loopback hostname verification;
            // production creates the connection directly to the exact validated project host.
            assertEquals("https",url.protocol);assertEquals("fixture.qweatherapi.com",url.host)
            sent+=url.file
            (URL("https://127.0.0.1:17821"+url.file).openConnection() as HttpsURLConnection).apply{sslSocketFactory=secure}
        }
        val point=WeatherCoordinates(39.923456,116.415678)
        var view by mutableStateOf(RealWeatherView(enabled=true,weather=WeatherSync.FALLBACK,astronomy=AstronomySync.UNAVAILABLE,
            weatherFailure=WeatherFailure.DIRECT_CONSENT_REQUIRED))
        val prefs=ClientPreferences(language="en");val strings=UiResources.load()
        compose.setContent{NativeTheme(prefs,strings){Column{NativeWeatherSettings(true,false,view,{}, {},consent,{consent=true})}}}
        assertEquals(WeatherResult.Unavailable(WeatherFailure.DIRECT_CONSENT_REQUIRED),client.current(point,"en"))
        compose.onNodeWithText("Share approximate location with QWeather").performClick()
        compose.waitForIdle()
        assertEquals(WeatherResult.Unavailable(WeatherFailure.WEATHER_LOGIN_REQUIRED),client.current(point,"en"));assertTrue(sent.isEmpty())
        val session=on.request("/v1/login","POST",null,JSONObject().put("username","weatherfixture").put("password","not-a-real-account-password")
            .put("deviceId","android_fixture_device").put("deviceName","test").toString())
        scope=Any();accountToken=session.getString("token")
        issuer=off;assertEquals(WeatherResult.Unavailable(WeatherFailure.WEATHER_TOKEN_UNAVAILABLE),client.current(point,"en"))
        assertTrue(sent.isEmpty());issuer=on
        val current=(client.current(point,"en") as WeatherResult.Available).value
        val cal=(client.astronomy(point,WeatherLocationSource.FRESH) as WeatherResult.Available).value
        assertEquals(listOf("/weather/v1/current/39.9/116.4?lang=en","/weather/v1/daily/39.9/116.4?days=7&localTime=false"),sent)
        assertEquals(1,issuedAt.size)
        assertEquals(7,JSONObject(cal.canonical).getJSONArray("days").length())
        compose.runOnIdle{view=view.copy(weather=WeatherSync.AVAILABLE,astronomy=AstronomySync.CALENDAR,current=current,calendar=cal,weatherFailure=null)}
        compose.onNodeWithText("Fixture rain",substring=true).assertExists()
        elapsed=256_000
        assertTrue(client.current(point,"en") is WeatherResult.Available);assertEquals(2,issuedAt.size);assertTrue(issuedAt[1]>issuedAt[0])
        val failure=client.current(WeatherCoordinates(42.1234,116.415678),"en") as WeatherResult.Unavailable
        assertEquals(WeatherFailure.PROVIDER_UNAVAILABLE,failure.reason)
        compose.runOnIdle{view=view.copy(weather=WeatherSync.FALLBACK,current=null,weatherFailure=failure.reason)}
        compose.onNodeWithText("Weather service unavailable. Using local weather.").assertExists()
        scope=null;client.clearCaches()
        assertEquals(WeatherResult.Unavailable(WeatherFailure.WEATHER_LOGIN_REQUIRED),client.current(point,"en"))
    }
}
