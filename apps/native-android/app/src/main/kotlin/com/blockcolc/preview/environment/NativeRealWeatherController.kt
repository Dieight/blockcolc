package com.blockcolc.preview.environment

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.blockcolc.weather.*
import com.blockcolc.preview.NativeCloudController
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Process-owned platform adapter. A route has no ownership of GPS, network
 * calls or cache cadence. Only the application context is retained. */
class NativeRealWeatherController private constructor(private val application:Application) {
    private val main=Handler(Looper.getMainLooper())
    private val location=AndroidWeatherLocation(application)
    private val snapshotCache=AndroidWeatherSnapshotCache(application)
    private val number=AtomicInteger()
    private val network=Executors.newFixedThreadPool(2){Thread(it,"blockcolc-weather-network-${number.incrementAndGet()}")}
    private val cancellations=Executors.newSingleThreadExecutor{Thread(it,"blockcolc-weather-cancel")}
    // Device-local, excluded from Android backup and never part of synced Blockcolc preferences.
    private val consentStore=application.getSharedPreferences("weather-direct-opt-in-v1",Context.MODE_PRIVATE)
    @Volatile private var consent=consentStore.getBoolean("allow",false)
    @Volatile private var cloud:NativeCloudController?=null
    private var scope:Any?=null
    private var cloudReady:Boolean=false
    private val tokens=WeatherTokenAccess({consent},{cloud?.weatherScope()},SystemClock::elapsedRealtime){account,request->
        cloud?.requestWeatherToken(account,request)?:throw WeatherTokenFailure(WeatherFailure.WEATHER_LOGIN_REQUIRED)
    }
    private val client=QWeatherClient(tokens,{AndroidWeatherIdentity.read(application)})
    private val owners=IdentityHashMap<Any,Boolean>();private val listeners=linkedSetOf<(RealWeatherView)->Unit>()
    private var settingsReady=false;private var enabled=false;private var language="zh-CN"
    private val ports=object:RealWeatherPorts {
        override fun permissionGranted()=location.permissionGranted()
        override fun accessFailure()=tokens.accessFailure()
        override fun accessPending()=consent && cloud?.isWeatherSessionLoading()==true
        override fun cachedSnapshot(now:Long):CachedWeatherSnapshot? {
            if(!consent||!location.permissionGranted())return null
            return snapshotCache.readIfPermitted(true,now)
                ?: location.readCachedIfPermitted()?.let{CachedWeatherSnapshot(it,null,null,now)}
        }
        override fun saveSnapshot(location:WeatherLocationFix,current:CurrentWeather?,calendar:WeatherCalendar?){
            if(consent&&this.permissionGranted())snapshotCache.save(location,current,calendar,System.currentTimeMillis())
        }
        override fun locate(done:(WeatherResult<WeatherLocationFix>)->Unit):()->Unit {
            val request=WeatherRequest();var stop:(()->Unit)?=null
            network.execute{val ready=client.preflight(request);main.post{
                if(!request.cancelled)when(ready){
                    is WeatherResult.Unavailable->done(ready)
                    is WeatherResult.Available->stop=location.request(done)
                }
            }}
            return {request.cancelAsync{cancellations.execute(it)};stop?.invoke()}
        }
        override fun weather(location:WeatherLocationFix,language:String,done:(WeatherResult<CurrentWeather>)->Unit):()->Unit {
            val request=WeatherRequest()
            network.execute{val value=runCatching{client.current(location.coordinates,language,request)}
                .getOrElse{WeatherResult.Unavailable(WeatherFailure.REQUEST_FAILED)};main.post{done(value)}}
            return {request.cancelAsync{cancellations.execute(it)}}
        }
        override fun astronomy(location:WeatherLocationFix,done:(WeatherResult<WeatherCalendar>)->Unit):()->Unit {
            val request=WeatherRequest()
            network.execute{val value=runCatching{client.astronomy(location.coordinates,location.source,request)}
                .getOrElse{WeatherResult.Unavailable(WeatherFailure.REQUEST_FAILED)};main.post{done(value)}}
            return {request.cancelAsync{cancellations.execute(it)}}
        }
        override fun clear(done:(Boolean)->Unit){
            client.clearCaches()
            location.clearCache{locCleared->
                snapshotCache.clear{snapCleared->main.post{done(locCleared&&snapCleared)}}
            }
        }
    }
    private val policy=RealWeatherCoordinator(ports,SystemClock::elapsedRealtime,System::currentTimeMillis,
        {delay,task->main.postDelayed(task,delay);{main.removeCallbacks(task)}},::publish)
    internal fun bindCloud(next:NativeCloudController):()->Unit {
        checkMain();cloud=next
        cloudReady=next.snapshot().ready
        return next.subscribe{view->
            val current=next.weatherScope()
            val becameReady=!cloudReady&&view.ready
            cloudReady=view.ready
            if(scope!==current||becameReady){
                val previous=scope
                scope=current
                client.clearCaches()
                if(previous!=null&&current!==previous){snapshotCache.clear{}}
                policy.accessChanged(preserveCached=previous==null&&current!=null)
            }
        }
    }
    fun consented()=consent
    fun mayRequestLocation()=tokens.accessFailure()==null
    fun setConsent(allow:Boolean){
        checkMain();if(consent==allow)return
        consent=allow;consentStore.edit().putBoolean("allow",allow).apply()
        if(!allow){snapshotCache.clear{}}
        client.clearCaches();policy.accessChanged()
    }
    fun acquire(owner:Any){checkMain();check(!owners.containsKey(owner));owners[owner]=false}
    fun foreground(owner:Any,value:Boolean){checkMain();if(!owners.containsKey(owner))return;owners[owner]=value;sync()}
    fun release(owner:Any){checkMain();owners.remove(owner);sync()}
    fun configure(enabled:Boolean,language:String){checkMain();settingsReady=true;this.enabled=enabled;this.language=language;sync()}
    fun preferencesUnavailable(){checkMain();if(settingsReady){settingsReady=false;policy.configure(enabled,false,language)}}
    fun permissionsChanged(){checkMain();if(!location.permissionGranted()&&settingsReady)policy.configure(enabled,false,language)else sync()}
    fun permissionGranted()=location.permissionGranted()
    fun retry(){checkMain();if(settingsReady)policy.retry()}
    fun snapshot():RealWeatherView{checkMain();return policy.latest}
    fun subscribe(listener:(RealWeatherView)->Unit):()->Unit {checkMain();listeners+=listener;listener(policy.latest);return {checkMain();listeners-=listener}}
    private fun sync(){if(settingsReady)policy.configure(enabled,owners.values.any{it},language)}
    private fun publish(view:RealWeatherView){for(listener in listeners.toList())runCatching{listener(view)}
        .onFailure{android.util.Log.w("BlockcolcP3","Weather observer unavailable")}}
    private fun checkMain(){check(Looper.myLooper()==Looper.getMainLooper())}
    companion object {
        private var instance:NativeRealWeatherController?=null
        fun get(context:Context):NativeRealWeatherController {
            check(Looper.myLooper()==Looper.getMainLooper())
            return instance?:NativeRealWeatherController(context.applicationContext as Application).also{instance=it}
        }
    }
}
