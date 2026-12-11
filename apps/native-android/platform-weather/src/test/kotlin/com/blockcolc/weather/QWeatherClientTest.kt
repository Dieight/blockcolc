package com.blockcolc.weather

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.TimeUnit

class QWeatherClientTest {
    private val point=WeatherCoordinates(39.923456,116.415678)
    private val epoch=Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
    private fun <T> value(r:WeatherResult<T>):T{assertTrue(r.toString(),r is WeatherResult.Available);return (r as WeatherResult.Available).value}
    private fun fail(r:WeatherResult<*>,w:WeatherFailure)=assertEquals(WeatherResult.Unavailable(w),r)

    @Test fun optInAndActiveAccountAreRequiredBeforeProbeOrCoordinates(){
        var consent=false;var account:String?=null;var enabled=false;val seen=mutableListOf<Pair<String,String?>>()
        val relay=WeatherRelay({consent},{account}){path,body,_,_->seen+=path to body;JSONObject().put("enabled",enabled).toString()}
        val c=QWeatherClient(relay){epoch}
        fail(c.current(point,"en"),WeatherFailure.RELAY_CONSENT_REQUIRED);assertTrue(seen.isEmpty())
        consent=true;fail(c.current(point,"en"),WeatherFailure.RELAY_LOGIN_REQUIRED);assertTrue(seen.isEmpty())
        account="fixture";fail(c.current(point,"en"),WeatherFailure.RELAY_DISABLED)
        assertEquals(listOf("/v1/weather/status" to null),seen)
        enabled=true
        fail(c.current(point,"en",WeatherRequest().also{it.cancel()}),WeatherFailure.REQUEST_CANCELLED);assertEquals(1,seen.size)
        val logout=WeatherRelay({true},{account}){_,body,_,_->assertNull(body);account=null;"""{"enabled":true}"""}
        fail(QWeatherClient(logout).current(point,"en"),WeatherFailure.RELAY_LOGIN_REQUIRED)
    }
    @Test fun cancellationAndMalformedResultsDoNotEnterUiOrCache(){
        val bad=WeatherRelay({true},{"fixture"}){path,_,_,_->if(path.endsWith("status"))"""{"enabled":true}"""else "{invalid"}
        fail(QWeatherClient(bad).current(point,"zh-CN"),WeatherFailure.INVALID_RESPONSE)
        val r=WeatherRequest()
        val late=WeatherRelay({true},{"fixture"}){_,_,_,_->r.cancel();"""{"enabled":true}"""}
        fail(QWeatherClient(late).astronomy(point,WeatherLocationSource.FRESH,r),WeatherFailure.REQUEST_CANCELLED)
        assertThrows(IllegalArgumentException::class.java){WeatherCoordinates(91.0,0.0)}
    }
    // Same real login, relay routes, SQLite budget and fixed fake provider as the backend tests.
    // The native model/decoder/cancellation API runs unchanged; only the loopback JVM transport differs from Android TLS.
    @Test fun nativeClientUsesRealLocalCloudAndAnIsolatedWeatherProvider(){
        val name="services/cloud/test/fixtures/weather-local.mjs"
        val repo=generateSequence(File("").absoluteFile){it.parentFile}.first{File(it,name).isFile}
        val proc=ProcessBuilder("node",File(repo,name).absolutePath).directory(repo).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try{
            val config=JSONObject(proc.inputStream.bufferedReader().readLine())
            var origin=config.getString("address");val auth=config.getString("token")
            val seen=mutableListOf<Pair<String,String?>>()
            val relay=WeatherRelay({true},{config.getString("account")}){path,body,_,req->
                seen+=path to body
                val url=URL(origin+path);require(url.host=="127.0.0.1")
                val conn=url.openConnection() as HttpURLConnection;conn.connectTimeout=3000;conn.readTimeout=5000
                conn.instanceFollowRedirects=false;conn.requestMethod=if(body==null)"GET" else "POST"
                conn.setRequestProperty("Authorization","Bearer "+auth)
                try{check(req.bind(conn));if(body!=null){conn.doOutput=true;conn.setRequestProperty("Content-Type","application/json");conn.outputStream.use{it.write(body.toByteArray())}}
                    if(conn.responseCode !in 200..299){val err=JSONObject(conn.errorStream.bufferedReader().use{it.readText()})
                        throw RelayFailure.fromCloud(err.getString("error"))}
                    conn.inputStream.bufferedReader().use{it.readText()}
                }finally{req.release(conn);conn.disconnect()}
            }
            val client=QWeatherClient(relay){epoch}
            val current=value(client.current(point,"en"));assertEquals("Fixture rain",current.conditionText);assertEquals("rain",WeatherAppearance.from(current)?.kind)
            val grid=JSONObject(seen.last().second!!);assertEquals(399,grid.getInt("latitudeTenths"));assertEquals(1164,grid.getInt("longitudeTenths"));assertEquals(3,grid.length())
            val cal=value(client.astronomy(point,WeatherLocationSource.FRESH));assertEquals(7,JSONObject(cal.canonical).getJSONArray("days").length())
            val before=seen.size;value(client.astronomy(point,WeatherLocationSource.CACHED));assertEquals(before,seen.size)
            fail(client.current(WeatherCoordinates(42.1234,116.4123),"en"),WeatherFailure.PROVIDER_UNAVAILABLE)
            origin=config.getString("disabled");val prev=seen.size;fail(client.current(point,"zh-CN"),WeatherFailure.RELAY_DISABLED)
            assertEquals(listOf("/v1/weather/status" to null),seen.drop(prev))
        }finally{proc.outputStream.close();if(!proc.waitFor(10,TimeUnit.SECONDS))proc.destroyForcibly()}
    }
}
