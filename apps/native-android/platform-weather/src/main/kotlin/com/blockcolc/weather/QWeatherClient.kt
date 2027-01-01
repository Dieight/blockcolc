package com.blockcolc.weather

import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlin.math.roundToInt

/** Blocking HTTPS transport. It does not request permission/location, own the
 * refresh cadence, start services, or expose response/exception text to UI. */
class QWeatherClient(
    private val tokens:WeatherTokenAccess,
    private val identity:()->WeatherIdentity?,
    private val now:()->Long=System::currentTimeMillis,
    private val open:(URL)->HttpsURLConnection={it.openConnection() as HttpsURLConnection}
) {
    private val calendar=QWeatherAstronomy.Cache()
    private val calendarGate=Any();private var calendarGeneration=0L
    fun current(coordinates:WeatherCoordinates,language:String,request:WeatherRequest=WeatherRequest()):WeatherResult<CurrentWeather>{
        require(language in setOf("zh-CN","en"))
        val lang=if(language=="en")"en"else"zh"
        return exchange("current",coordinates,lang,request){body->
            QWeatherProtocol.mapResponse(body)?.let{result->
                val current=result.getJSONObject("current");val intensity=current.optJSONObject("precipitationIntensity")
                CurrentWeather(current.getString("conditionCode"),current.getString("conditionText"),
                    (current.opt("cloudCover") as? Number)?.toDouble(),current.getString("precipitationType"),
                    intensity?.let{WeatherMeasure(it.getDouble("value"),it.getString("unit"))},
                    result.optString("observedAt","").takeIf{it.isNotEmpty()},now(),
                    result.getJSONArray("attributions").let{values->List(values.length()){values.getString(it)}},language)
            }
        }
    }
    fun astronomy(coordinates:WeatherCoordinates,source:WeatherLocationSource,request:WeatherRequest=WeatherRequest()):WeatherResult<WeatherCalendar>{
        if(request.cancelled)return failure(WeatherFailure.REQUEST_CANCELLED)
        tokens.accessFailure()?.let{return failure(it)}
        val at=now()
        val (version,cached)=synchronized(calendarGate){calendarGeneration to calendar.get(coordinates.latitude,coordinates.longitude,at)}
        cached?.let{
            cached.put("locationSource",source.wire)
            return synchronized(calendarGate){if(version!=calendarGeneration)failure(WeatherFailure.REQUEST_CANCELLED)
                else request.publish{val point=cached.getJSONObject("coordinate")
                    WeatherCalendar(cached.toString(),WeatherCoordinates(point.getDouble("latitude"),point.getDouble("longitude")),source,cached.getLong("fetchedAtMs"))}}
        }
        val result=exchange("daily",coordinates,null,request){body->
            QWeatherAstronomy.mapResponse(body,coordinates.latitude,coordinates.longitude,source.wire,now())
        }
        return when(result){
            is WeatherResult.Unavailable->result
            is WeatherResult.Available->synchronized(calendarGate){
                if(version!=calendarGeneration)failure(WeatherFailure.REQUEST_CANCELLED)
                else request.publish{calendar.put(result.value);WeatherCalendar(result.value.toString(),coordinates,source,result.value.getLong("fetchedAtMs"))}
            }
        }
    }
    fun clearCaches(){tokens.clear();synchronized(calendarGate){calendarGeneration++;calendar.clear()}}
    fun preflight(request:WeatherRequest):WeatherResult<Unit>{
        tokens.accessFailure()?.let{return failure(it)}
        if(runCatching(identity).getOrNull()==null)return failure(WeatherFailure.SIGNING_IDENTITY_UNAVAILABLE)
        return tokens.preflight(request)
    }
    private fun <T> failure(reason:WeatherFailure):WeatherResult<T> = WeatherResult.Unavailable(reason)
    private class RejectedToken:Exception()
    private fun <T> exchange(kind:String,point:WeatherCoordinates,lang:String?,request:WeatherRequest,decode:(String)->T?):WeatherResult<T>{
        if(request.cancelled)return failure(WeatherFailure.REQUEST_CANCELLED)
        tokens.accessFailure()?.let{return failure(it)}
        val signer=runCatching(identity).getOrNull()?:return failure(WeatherFailure.SIGNING_IDENTITY_UNAVAILABLE)
        fun grid(degrees:Double)=String.format(Locale.ROOT,"%.1f",(degrees*10).roundToInt()/10.0)
        val params=if(kind=="current")"lang=$lang" else "days=7&localTime=false"
        val route="/weather/v1/$kind/${grid(point.latitude)}/${grid(point.longitude)}?$params"
        repeat(2){
            val token=when(val obtained=tokens.acquire(request)){
                is WeatherResult.Unavailable->return obtained
                is WeatherResult.Available->obtained.value
            }
            try{return query(token,signer,route,request,decode)}
            catch(_:RejectedToken){tokens.reject(token)}
        }
        return failure(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else WeatherFailure.AUTHENTICATION_FAILED)
    }
    private fun <T> query(token:WeatherTokenAccess.Lease,signer:WeatherIdentity,route:String,request:WeatherRequest,decode:(String)->T?):WeatherResult<T>{
        tokens.failure(token,request)?.let{return failure(it)}
        val expired=AtomicBoolean(false)
        var connection:HttpsURLConnection?=null
        var deadline:java.util.concurrent.ScheduledFuture<*>?=null
        fun unavailable(fallback:WeatherFailure)=failure<T>(tokens.failure(token,request)
            ?:if(expired.get())WeatherFailure.REQUEST_TIMEOUT else fallback)
        try{
            val next=open(URL("https://${token.host}$route"));connection=next
            if(!request.bind(next))return unavailable(WeatherFailure.REQUEST_CANCELLED)
            next.requestMethod="GET";next.connectTimeout=8000;next.readTimeout=10_000
            next.instanceFollowRedirects=false;next.useCaches=false
            next.setRequestProperty("Accept","application/json");next.setRequestProperty("Accept-Encoding","gzip")
            // No Blockcolc session/token/header is available to this transport.
            next.setRequestProperty("Authorization","Bearer ${token.jwt}")
            next.setRequestProperty("X-Android-Package-Name",signer.packageName);next.setRequestProperty("X-Android-Cert",signer.certificateSha1)
            deadline=deadlines.schedule({expired.set(true);next.disconnect()},10,TimeUnit.SECONDS)
            tokens.failure(token,request)?.let{return failure(it)}
            val status=next.responseCode
            tokens.failure(token,request)?.let{return failure(it)}
            if(expired.get())return failure(WeatherFailure.REQUEST_TIMEOUT)
            if(status==HttpURLConnection.HTTP_UNAUTHORIZED)throw RejectedToken()
            if(status !in 200..299){
                val body=runCatching{next.errorStream?.let{QWeatherProtocol.decodeWeatherResponse(it,next.contentEncoding)}}.getOrNull()
                return unavailable(WeatherFailure.fromWire(QWeatherProtocol.mapHttpFailure(status,body)))
            }
            val body=QWeatherProtocol.decodeWeatherResponse(next.inputStream,next.contentEncoding)
            val value=runCatching{decode(body)}.getOrNull()?:return unavailable(WeatherFailure.INVALID_RESPONSE)
            tokens.failure(token,request)?.let{return failure(it)}
            if(expired.get())return failure(WeatherFailure.REQUEST_TIMEOUT)
            return request.publish{value}
        }catch(e:RejectedToken){throw e}
        catch(_:QWeatherProtocol.ResponseTooLargeException){return unavailable(WeatherFailure.RESPONSE_TOO_LARGE)}
        catch(_:QWeatherProtocol.UnsupportedResponseEncodingException){return unavailable(WeatherFailure.UNSUPPORTED_RESPONSE_ENCODING)}
        catch(_:SSLException){return unavailable(WeatherFailure.TLS_UNAVAILABLE)}
        catch(_:SocketTimeoutException){return unavailable(WeatherFailure.REQUEST_TIMEOUT)}
        catch(_:UnknownHostException){return unavailable(WeatherFailure.NETWORK_UNAVAILABLE)}
        catch(_:ConnectException){return unavailable(WeatherFailure.NETWORK_UNAVAILABLE)}
        catch(_:java.io.IOException){return unavailable(WeatherFailure.REQUEST_FAILED)}
        catch(_:Exception){return unavailable(WeatherFailure.REQUEST_FAILED)}
        finally{deadline?.cancel(false);connection?.let{request.release(it);runCatching{it.disconnect()}}}
    }
    private companion object {
        val deadlines=ScheduledThreadPoolExecutor(1){task->Thread(task,"blockcolc-weather-deadlines").apply{isDaemon=true}}.apply{removeOnCancelPolicy=true}
    }
}
