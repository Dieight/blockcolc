package com.blockcolc.weather

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/** Last validated real-weather snapshot used to avoid a cold-start dry/default flash.
 * Kept strictly in noBackupFilesDir (never synced or backed up) and cleared whenever
 * real weather is disabled or permissions/consent are revoked. */
data class CachedWeatherSnapshot(
    val location: WeatherLocationFix,
    val current: CurrentWeather?,
    val calendar: WeatherCalendar?,
    val savedAt: Long,
)

class AndroidWeatherSnapshotCache(context: Context) : AutoCloseable {
    private val application = context.applicationContext
    private val io = Executors.newSingleThreadExecutor { Thread(it, "blockcolc-weather-snapshot-cache") }
    private val cache = AtomicFile(File(application.noBackupFilesDir, "qweather-last-weather-v1"))
    @Volatile private var closed = false

    fun readIfPermitted(permissionGranted: Boolean, now: Long): CachedWeatherSnapshot? {
        if (!permissionGranted || closed) return null
        return try {
            val raw = cache.openRead().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                while (true) {
                    val remaining = MAX_BYTES - out.size()
                    if (remaining <= 0) return null
                    val n = input.read(buf, 0, minOf(buf.size, remaining))
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
            parse(raw, now)
        } catch (_: Exception) {
            null
        }
    }

    fun save(location: WeatherLocationFix, current: CurrentWeather?, calendar: WeatherCalendar?, now: Long) {
        if (closed) return
        val payload = encode(location, current, calendar, now)
        io.execute {
            if (closed) return@execute
            runCatching {
                val bytes = payload.toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_BYTES) return@runCatching
                val stream = cache.startWrite()
                try {
                    stream.write(bytes)
                    cache.finishWrite(stream)
                } catch (error: Exception) {
                    cache.failWrite(stream)
                    throw error
                }
            }
        }
    }

    fun clear(done: (Boolean) -> Unit) {
        if (closed) {
            done(false)
            return
        }
        io.execute {
            val cleared = runCatching {
                cache.delete()
                File(cache.baseFile.path + ".new").delete()
                listOf(cache.baseFile, File(cache.baseFile.path + ".bak"), File(cache.baseFile.path + ".new"))
                    .none { it.exists() }
            }.getOrDefault(false)
            done(cleared)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        io.shutdown()
    }

    internal companion object {
        const val MAX_WEATHER_AGE_MS = 6L * 60L * 60L * 1000L
        private const val MAX_FUTURE_SKEW_MS = 5L * 60L * 1000L
        private const val MAX_BYTES = 64 * 1024

        internal fun encode(
            location: WeatherLocationFix,
            current: CurrentWeather?,
            calendar: WeatherCalendar?,
            now: Long,
        ): String {
            val root = JSONObject()
                .put("schema", 1)
                .put("savedAt", now)
                .put("lat", location.coordinates.latitude)
                .put("lon", location.coordinates.longitude)
            if (current != null) {
                val cur = JSONObject()
                    .put("conditionCode", current.conditionCode)
                    .put("conditionText", current.conditionText)
                    .put("precipitationType", current.precipitationType)
                    .put("fetchedAt", current.fetchedAt)
                    .put("language", current.language)
                    .put("attributions", JSONArray(current.attributions))
                current.cloudCover?.let { cur.put("cloudCover", it) }
                current.observedAt?.let { cur.put("observedAt", it) }
                current.precipitationIntensity?.let { m ->
                    cur.put("precipitationIntensity", JSONObject().put("value", m.value).put("unit", m.unit))
                }
                root.put("current", cur)
            }
            if (calendar != null) {
                root.put("calendar", JSONObject().put("canonical", calendar.canonical).put("fetchedAt", calendar.fetchedAt))
            }
            return root.toString()
        }

        internal fun parse(raw: String, now: Long): CachedWeatherSnapshot? {
            val root = JSONObject(raw)
            if (root.optInt("schema", -1) != 1) return null
            val savedAt = root.optLong("savedAt", Long.MIN_VALUE)
            if (savedAt <= 0L || savedAt > now + MAX_FUTURE_SKEW_MS) return null
            val coordinates = WeatherCoordinates(root.getDouble("lat"), root.getDouble("lon"))
            val location = WeatherLocationFix(coordinates, WeatherLocationSource.CACHED, true)
            val current = root.optJSONObject("current")?.let { cur ->
                val fetchedAt = cur.optLong("fetchedAt", Long.MIN_VALUE)
                val age = now - fetchedAt
                if (fetchedAt <= 0L || age < -MAX_FUTURE_SKEW_MS || age > MAX_WEATHER_AGE_MS) {
                    null
                } else {
                    val code = cur.optString("conditionCode", "")
                    val text = cur.optString("conditionText", "")
                    val precipType = cur.optString("precipitationType", "unknown")
                    val language = cur.optString("language", "zh-CN")
                    val cloudCover = if (cur.has("cloudCover") && !cur.isNull("cloudCover")) cur.getDouble("cloudCover") else null
                    val observedAt = if (cur.has("observedAt") && !cur.isNull("observedAt")) cur.getString("observedAt") else null
                    val intensity = cur.optJSONObject("precipitationIntensity")?.let { m ->
                        WeatherMeasure(m.getDouble("value"), m.getString("unit"))
                    }
                    val attrs = cur.optJSONArray("attributions")?.let { arr ->
                        List(arr.length()) { arr.getString(it) }
                    }.orEmpty()
                    CurrentWeather(code, text, cloudCover, precipType, intensity, observedAt, fetchedAt, attrs, language)
                        .takeIf { WeatherAppearance.from(it) != null && language in setOf("zh-CN", "en") }
                }
            }
            val calendar = root.optJSONObject("calendar")?.let { cal ->
                val canonical = cal.optString("canonical", "")
                val fetchedAt = cal.optLong("fetchedAt", Long.MIN_VALUE)
                if (canonical.isEmpty() || fetchedAt <= 0L) {
                    null
                } else {
                    WeatherCalendar(canonical, coordinates, WeatherLocationSource.CACHED, fetchedAt)
                        .takeIf { it.coversNext48Hours(now) }
                }
            }
            return CachedWeatherSnapshot(location, current, calendar, savedAt)
        }
    }
}
