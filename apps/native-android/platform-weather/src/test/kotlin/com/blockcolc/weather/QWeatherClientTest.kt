package com.blockcolc.weather

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

class QWeatherClientTest {
    private val point=WeatherCoordinates(39.923456,116.415678)
    private val sign=WeatherIdentity("com.example.fixture",List(20){"AA"}.joinToString(":"))
    private val epoch=1767225600000L
    private val validWeather="""{"metadata":{"attributions":["QWeather"]},"condition":{"code":"305","text":"Fixture rain"}}"""
    private fun <T> value(r:WeatherResult<T>):T{assertTrue(r.toString(),r is WeatherResult.Available);return (r as WeatherResult.Available).value}
    private fun failed(r:WeatherResult<*>,w:WeatherFailure)=assertEquals(WeatherResult.Unavailable(w),r)
    private fun reply(host:String="fixture.qweatherapi.com",ttl:Int=270)=JSONObject()
        .put("host",host).put("token","e30.e30."+"A".repeat(86)).put("expiresIn",ttl).toString()

    @Test fun consentAndLoginPrecedeEveryNetworkOperationAndInvalidCredentialNeverOpensProvider(){
        var consent=false;var account:Any?=null;var hint="";var attempts=0;var opened=0
        val c=QWeatherClient(WeatherTokenAccess({consent},{account},{0}){_,_->
            attempts++;if(hint.isEmpty())throw WeatherTokenFailure(WeatherFailure.WEATHER_TOKEN_UNAVAILABLE)
            reply(hint)
        },{sign},{epoch}){opened++;error("Weather must stay local")}
        failed(c.current(point,"en"),WeatherFailure.DIRECT_CONSENT_REQUIRED)
        consent=true;failed(c.current(point,"en"),WeatherFailure.WEATHER_LOGIN_REQUIRED)
        assertEquals(0,attempts)
        account=Any();failed(c.current(point,"en"),WeatherFailure.WEATHER_TOKEN_UNAVAILABLE)
        hint="api.qweatherapi.com.invalid";failed(c.current(point,"en"),WeatherFailure.INVALID_RESPONSE)
        hint="localhost";failed(c.current(point,"en"),WeatherFailure.INVALID_RESPONSE)
        assertEquals(3,attempts);assertEquals(0,opened)
        failed(c.current(point,"en",WeatherRequest().also{it.cancel()}),WeatherFailure.REQUEST_CANCELLED)
        assertEquals(3,attempts);assertEquals(0,opened)
    }
    private class Response(url:URL,private val code:Int,private val body:String):HttpsURLConnection(url){
        override fun disconnect(){}
        override fun connect(){}
        override fun usingProxy()=false
        override fun getCipherSuite()="fixture"
        override fun getLocalCertificates():Array<Certificate>?=null
        override fun getServerCertificates():Array<Certificate>?=null
        override fun getResponseCode()=code
        override fun getInputStream()=ByteArrayInputStream(body.toByteArray())
    }
    @Test fun providerUnauthorizedRefreshesExactlyOnceAndNeverFollowsARedirect(){
        val account=Any();var signed=0;var count=0;var alwaysUnauthorized=false
        val tokens=WeatherTokenAccess({true},{account},{0}){_,_->signed++;reply()}
        val c=QWeatherClient(tokens,{sign},{epoch}){url->Response(url,if(alwaysUnauthorized||++count==1)401 else 200,validWeather)}
        assertEquals("Fixture rain",value(c.current(point,"en")).conditionText);assertEquals(2,signed)
        alwaysUnauthorized=true;failed(c.current(point,"en"),WeatherFailure.AUTHENTICATION_FAILED);assertEquals(3,signed)
        lateinit var redirected:Response
        val blocked=QWeatherClient(tokens,{sign},{epoch}){url->Response(url,302,validWeather).also{redirected=it}}
        failed(blocked.current(point,"en"),WeatherFailure.REQUEST_FAILED);assertFalse(redirected.instanceFollowRedirects)
    }
    @Test fun currentAndDailyClientsReuseOneIssueAcrossConcurrentCallsUntilSessionOrTTLChanges(){
        var account=Any();var time=0L;var count=0
        val tokens=WeatherTokenAccess({true},{account},{time}){_,_->Thread.sleep(80);count++;reply()}
        val thread=Executors.newFixedThreadPool(2)
        try{
            val tasks=(1..2).map{thread.submit(Callable{value(tokens.acquire(WeatherRequest()))})}
            val first=tasks[0].get(3,TimeUnit.SECONDS);assertSame(first,tasks[1].get(3,TimeUnit.SECONDS));assertEquals(1,count)
            assertFalse(first.toString().contains(first.jwt))
            time=256_000;assertNotSame(first,value(tokens.acquire(WeatherRequest())));assertEquals(2,count)
            account=Any();assertNotSame(first,value(tokens.acquire(WeatherRequest())));assertEquals(3,count)
        }finally{thread.shutdownNow()}
    }
    @Test fun revokedOrCancelledCredentialBeforePublishCannotOpenProviderOrRemainCached(){
        val account=Any();var consent=true;var opens=0;var signed=0
        lateinit var tokens:WeatherTokenAccess
        tokens=WeatherTokenAccess({consent},{account},{0}){_,request->
            signed++
            if(signed==1){consent=false;tokens.clear();request.cancel()} // response arriving just after local revoke
            reply()
        }
        val client=QWeatherClient(tokens,{sign},{epoch}){u->opens++;Response(u,200,validWeather)}
        failed(client.current(point,"en"),WeatherFailure.REQUEST_CANCELLED);assertEquals(0,opens)
        consent=true;value(client.current(point,"en"));assertEquals(1,opens);assertEquals(2,signed)
    }
    private fun trust(file:File)=SSLContext.getInstance("TLS").apply{
        val cert=file.inputStream().use{CertificateFactory.getInstance("X.509").generateCertificate(it)}
        val ks=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null);setCertificateEntry("synthetic",cert)}
        init(null,TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(ks)}.trustManagers,null)
    }.socketFactory

    @Test fun nativeClientUsesTwoRealSyntheticHttpsPeersWithoutSendingCoordinatesToIssuer(){
        val name="services/cloud/test/fixtures/weather-local.mjs"
        val repo=generateSequence(File("").absoluteFile){it.parentFile}.first{File(it,name).isFile}
        val proc=ProcessBuilder("node",File(repo,name).absolutePath).directory(repo).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try{
            val fixture=JSONObject(proc.inputStream.bufferedReader().readLine()?:error("TLS test fixture did not start"))
            val cloud=trust(File(fixture.getString("cloudCert")));val weather=trust(File(fixture.getString("providerCert")))
            var origin=fixture.getString("address");val auth=fixture.getString("token")
            val providerPaths=mutableListOf<String>();var elapsed=0L;var issuance=0
            val scope=Any()
            val tokens=WeatherTokenAccess({true},{scope},{elapsed}){_,req->
                issuance++
                val conn=(URL("$origin/v1/weather/token").openConnection() as HttpsURLConnection)
                conn.sslSocketFactory=cloud;conn.connectTimeout=3000;conn.readTimeout=5000
                conn.instanceFollowRedirects=false;conn.requestMethod="POST"
                conn.setRequestProperty("Authorization","Bearer "+auth)
                try{
                    check(req.bind(conn));assertFalse(conn.doOutput);assertNull(conn.url.query)
                    if(conn.responseCode !in 200..299){val err=JSONObject(conn.errorStream.bufferedReader().use{it.readText()})
                        throw WeatherTokenFailure.fromCloud(err.getString("error"))}
                    conn.inputStream.bufferedReader().use{it.readText()}
                }finally{req.release(conn);conn.disconnect()}
            }
            val client=QWeatherClient(tokens,{sign},{epoch}){url->
                assertEquals("https",url.protocol);assertEquals("fixture.qweatherapi.com",url.host)
                providerPaths+=url.file
                val conn=(URL(fixture.getString("provider")+url.file).openConnection() as HttpsURLConnection).apply{sslSocketFactory=weather}
                // The fixture rejects a Blockcolc session token or a JWT containing a foreign signature.
                conn
            }
            val current=value(client.current(point,"en"));assertEquals("Fixture rain",current.conditionText);assertEquals("rain",WeatherAppearance.from(current)?.kind)
            val cal=value(client.astronomy(point,WeatherLocationSource.FRESH));assertEquals(7,JSONObject(cal.canonical).getJSONArray("days").length())
            assertEquals(listOf("/weather/v1/current/39.9/116.4?lang=en","/weather/v1/daily/39.9/116.4?days=7&localTime=false"),providerPaths)
            assertEquals(1,issuance)
            elapsed=256_000L;value(client.current(point,"zh-CN"));assertEquals(2,issuance)
            failed(client.current(WeatherCoordinates(42.1234,116.4123),"en"),WeatherFailure.PROVIDER_UNAVAILABLE)
            origin=fixture.getString("disabled");tokens.clear();val before=providerPaths.size
            failed(client.current(point,"zh-CN"),WeatherFailure.WEATHER_TOKEN_UNAVAILABLE)
            assertEquals(before,providerPaths.size)
        }finally{proc.outputStream.close();if(!proc.waitFor(10,TimeUnit.SECONDS))proc.destroyForcibly()}
    }
}
