package com.blockcolc.weather

import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Only obtains credentials. The issuer callback receives neither coordinates nor a weather kind. */
class WeatherTokenAccess(
    private val consent:()->Boolean,
    private val sessionScope:()->Any?,
    private val elapsed:()->Long,
    private val issue:(Any,WeatherRequest)->String
) {
    private val state=Any()
    private val issuance=ReentrantLock()
    private var generation=0L
    private var cached:Lease?=null
    internal class Lease(val host:String,val jwt:String,val scope:Any,val generation:Long,val started:Long,val validFor:Long){
        override fun toString()="WeatherToken"
    }
    private class Scope(val identity:Any,val generation:Long)
    private fun <T> failed(reason:WeatherFailure):WeatherResult<T> = WeatherResult.Unavailable(reason)
    fun accessFailure():WeatherFailure?=when{
        !consent()->WeatherFailure.DIRECT_CONSENT_REQUIRED
        sessionScope()==null->WeatherFailure.WEATHER_LOGIN_REQUIRED
        else->null
    }
    fun preflight(request:WeatherRequest):WeatherResult<Unit> = when(val token=acquire(request)){
        is WeatherResult.Unavailable->token
        is WeatherResult.Available->request.publish{Unit}
    }
    fun clear(){synchronized(state){generation++;cached=null}}
    private fun failure(scope:Any,version:Long,request:WeatherRequest):WeatherFailure?=when{
        request.cancelled||Thread.currentThread().isInterrupted->WeatherFailure.REQUEST_CANCELLED
        !consent()->WeatherFailure.DIRECT_CONSENT_REQUIRED
        scope!==sessionScope()->WeatherFailure.WEATHER_LOGIN_REQUIRED
        synchronized(state){version!=generation}->WeatherFailure.REQUEST_CANCELLED
        else->null
    }
    internal fun failure(lease:Lease,request:WeatherRequest)=failure(lease.scope,lease.generation,request)
    internal fun reject(lease:Lease){synchronized(state){if(cached===lease)cached=null}}
    private fun accept(lease:Lease,request:WeatherRequest):WeatherResult<Lease>{
        failure(lease,request)?.let{return failed(it)}
        return request.publish{lease}
    }
    internal fun acquire(request:WeatherRequest):WeatherResult<Lease>{
        if(request.cancelled)return failed(WeatherFailure.REQUEST_CANCELLED)
        accessFailure()?.let{return failed(it)}
        val identity=sessionScope()?:return failed(WeatherFailure.WEATHER_LOGIN_REQUIRED)
        val scope=Scope(identity,synchronized(state){generation})
        try{
            // Current weather and the daily calendar may start together. One signing request
            // serves both; revocation is never held behind the network lock.
            while(!issuance.tryLock(50,TimeUnit.MILLISECONDS)){
                failure(scope.identity,scope.generation,request)?.let{return failed(it)}
            }
            try{
                failure(scope.identity,scope.generation,request)?.let{return failed(it)}
                val started=elapsed()
                val present=synchronized(state){cached?.takeIf{
                    it.scope===scope.identity&&it.generation==scope.generation&&started-it.started in 0 until it.validFor-15_000
                }}
                if(present!=null)return accept(present,request)
                val reply=JSONObject(issue(scope.identity,request))
                val host=reply.opt("host") as? String?:""
                val jwt=reply.opt("token") as? String?:""
                val seconds=(reply.opt("expiresIn") as? Number)?.toDouble()
                if(host.length>253||!QWeatherProtocol.isValidQWeatherHost(host)||!PROJECT.matches(host)
                    ||jwt.length>2048||!JWT.matches(jwt)||seconds==null||seconds !in 16.0..300.0||seconds!=seconds.toLong().toDouble())
                    return failed(WeatherFailure.INVALID_RESPONSE)
                val lease=Lease(host,jwt,scope.identity,scope.generation,started,seconds.toLong()*1000)
                failure(lease,request)?.let{return failed(it)}
                if(elapsed()-started !in 0 until lease.validFor-15_000)return failed(WeatherFailure.REQUEST_TIMEOUT)
                synchronized(state){if(generation==lease.generation&&scope.identity===sessionScope()&&consent()&&!request.cancelled)cached=lease}
                return accept(lease,request)
            }finally{issuance.unlock()}
        }catch(e:WeatherTokenFailure){return failed(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else e.reason)}
        catch(_:InterruptedException){Thread.currentThread().interrupt();return failed(WeatherFailure.REQUEST_CANCELLED)}
        catch(_:SocketTimeoutException){return failed(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else WeatherFailure.REQUEST_TIMEOUT)}
        catch(_:IOException){return failed(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else WeatherFailure.NETWORK_UNAVAILABLE)}
        catch(_:org.json.JSONException){return failed(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else WeatherFailure.INVALID_RESPONSE)}
        catch(_:Exception){return failed(if(request.cancelled)WeatherFailure.REQUEST_CANCELLED else WeatherFailure.REQUEST_FAILED)}
    }
    private companion object {
        val PROJECT=Regex("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+qweatherapi\\.com")
        val JWT=Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{86}")
    }
}

class WeatherTokenFailure(val reason:WeatherFailure):Exception(reason.wire){
    companion object {fun fromCloud(code:String)=WeatherTokenFailure(when(code){
        "UNAUTHORIZED"->WeatherFailure.WEATHER_LOGIN_REQUIRED
        "NOT_FOUND","HTTP_404","WEATHER_TOKEN_DISABLED"->WeatherFailure.WEATHER_TOKEN_UNAVAILABLE
        "WEATHER_TOKEN_BUDGET","RATE_LIMIT"->WeatherFailure.RATE_LIMITED
        "REQUEST_TIMEOUT"->WeatherFailure.REQUEST_TIMEOUT
        "REQUEST_CANCELLED"->WeatherFailure.REQUEST_CANCELLED
        else->WeatherFailure.REQUEST_FAILED
    })}
}
