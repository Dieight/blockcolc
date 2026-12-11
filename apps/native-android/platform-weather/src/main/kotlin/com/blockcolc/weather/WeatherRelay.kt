package com.blockcolc.weather

import org.json.JSONObject
import kotlin.math.roundToInt

/** The transport talks only to the authenticated Blockcolc origin. No provider host, key or
 * device coordinates are configuration on this side. A disabled/old server only sees a status probe. */
class WeatherRelay(
    private val consent:()->Boolean,
    private val account:()->String?,
    private val send:(String,String?,String,WeatherRequest)->String
) {
    fun accessFailure():WeatherFailure?=when{
        !consent()->WeatherFailure.RELAY_CONSENT_REQUIRED
        account()==null->WeatherFailure.RELAY_LOGIN_REQUIRED
        else->null
    }
    fun status(request:WeatherRequest):WeatherResult<Unit> = perform(request){scope->
        if(!JSONObject(send("/v1/weather/status",null,scope,request)).optBoolean("enabled",false))
            throw RelayFailure(WeatherFailure.RELAY_DISABLED)
        Unit
    }
    internal fun fetch(kind:String,point:WeatherCoordinates,language:String?,request:WeatherRequest):WeatherResult<String>{
        require(kind=="current"&&language in listOf("zh","en")||kind=="daily"&&language==null)
        return perform(request){scope->
            val status=status(request)
            if(status is WeatherResult.Unavailable)throw RelayFailure(status.reason)
            verify(scope,request)
            // Serialize ONLY grid integers (0.1 degree), never GPS precision, device identity or bearer in JSON.
            val body=JSONObject().put("latitudeTenths",(point.latitude*10).roundToInt()).put("longitudeTenths",(point.longitude*10).roundToInt())
            if(language!=null)body.put("language",language)
            send("/v1/weather/"+kind,body.toString(),scope,request)
        }
    }
    private fun verify(scope:String,request:WeatherRequest){
        if(request.cancelled)throw RelayFailure(WeatherFailure.REQUEST_CANCELLED)
        accessFailure()?.let{throw RelayFailure(it)}
        if(scope!=account())throw RelayFailure(WeatherFailure.RELAY_LOGIN_REQUIRED)
    }
    private fun <T> perform(request:WeatherRequest,fn:(String)->T):WeatherResult<T>{
        if(request.cancelled)return WeatherResult.Unavailable(WeatherFailure.REQUEST_CANCELLED)
        accessFailure()?.let{return WeatherResult.Unavailable(it)}
        val scope=account()?:return WeatherResult.Unavailable(WeatherFailure.RELAY_LOGIN_REQUIRED)
        return try{verify(scope,request);val value=fn(scope);verify(scope,request);request.publish{value}}
        catch(e:RelayFailure){WeatherResult.Unavailable(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else e.reason)}
        catch(_:java.net.SocketTimeoutException){WeatherResult.Unavailable(WeatherFailure.REQUEST_TIMEOUT)}
        catch(_:java.io.IOException){WeatherResult.Unavailable(WeatherFailure.NETWORK_UNAVAILABLE)}
        catch(_:Exception){WeatherResult.Unavailable(WeatherFailure.REQUEST_FAILED)}
    }
}
class RelayFailure(val reason:WeatherFailure):Exception(reason.wire){
    companion object {fun fromCloud(code:String)=RelayFailure(when(code){
        "UNAUTHORIZED"->WeatherFailure.RELAY_LOGIN_REQUIRED
        "NOT_FOUND","HTTP_404","WEATHER_DISABLED"->WeatherFailure.RELAY_DISABLED
        "WEATHER_BUDGET","RATE_LIMIT"->WeatherFailure.RATE_LIMITED
        "WEATHER_PROVIDER_UNAVAILABLE","WEATHER_BUSY"->WeatherFailure.PROVIDER_UNAVAILABLE
        "REQUEST_TIMEOUT"->WeatherFailure.REQUEST_TIMEOUT
        "REQUEST_CANCELLED"->WeatherFailure.REQUEST_CANCELLED
        else->WeatherFailure.REQUEST_FAILED
    })}
}
