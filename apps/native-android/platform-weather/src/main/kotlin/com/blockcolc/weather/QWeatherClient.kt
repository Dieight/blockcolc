package com.blockcolc.weather

/** Blocking HTTPS transport. It does not request permission/location, own the
 * refresh cadence, start services, or expose response/exception text to UI. */
class QWeatherClient(
    private val relay:WeatherRelay,
    private val now:()->Long=System::currentTimeMillis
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
        relay.accessFailure()?.let{return failure(it)}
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
    fun clearCalendarCache()=synchronized(calendarGate){calendarGeneration++;calendar.clear()}
    private fun <T> failure(reason:WeatherFailure):WeatherResult<T> = WeatherResult.Unavailable(reason)
    private fun <T> exchange(kind:String,point:WeatherCoordinates,lang:String?,request:WeatherRequest,decode:(String)->T?):WeatherResult<T> =
        when(val raw=relay.fetch(kind,point,lang,request)){
            is WeatherResult.Unavailable->raw
            is WeatherResult.Available->{
                val value=runCatching{decode(raw.value)}.getOrNull()
                if(value==null)failure(WeatherFailure.INVALID_RESPONSE)else request.publish{value}
            }
        }
}
