package com.ltm.dynamichyper.feature.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

data class WeatherLocationOption(
    val name: String,
    val admin: String,
    val lat: Double,
    val lon: Double
)

data class LiveWeatherData(
    val temp: Int = 28,
    val apparentTemp: Int = 30,
    val condition: String = "Nhiều mây",
    val iconEmoji: String = "⛅",
    val city: String = "TP. Hồ Chí Minh",
    val humidity: Int = 75,
    val windSpeed: Int = 10,
    val tempMax: Int = 33,
    val tempMin: Int = 25,
    val weatherCode: Int = 3
)

object WeatherManager {
    private const val TAG = "DynamicHyper_Weather"
    private const val PREF_NAME = "dh_weather_loc"
    private const val KEY_MODE = "loc_mode"
    private const val KEY_LAT = "custom_lat"
    private const val KEY_LON = "custom_lon"
    private const val KEY_CITY = "custom_city"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var currentData = LiveWeatherData()
        private set

    fun bindContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    fun isCustomLocation(context: Context): Boolean {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return sp.getString(KEY_MODE, "auto") == "custom"
    }

    fun getLocationLabel(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return if (sp.getString(KEY_MODE, "auto") == "custom") {
            sp.getString(KEY_CITY, null)?.takeIf { it.isNotBlank() } ?: "Vị trí tùy chọn"
        } else {
            "Vị trí hiện tại (Tự động)"
        }
    }

    suspend fun setAutoLocation(context: Context): LiveWeatherData {
        bindContext(context)
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, "auto")
            .apply()
        lastFetchTime = 0L
        lastFailedTime = 0L
        return fetchWeatherDirect(context)
    }

    suspend fun setCustomLocation(context: Context, lat: Double, lon: Double, city: String): LiveWeatherData {
        bindContext(context)
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, "custom")
            .putString(KEY_LAT, lat.toString())
            .putString(KEY_LON, lon.toString())
            .putString(KEY_CITY, city)
            .apply()
        lastFetchTime = 0L
        lastFailedTime = 0L
        return fetchWeatherDirect(context)
    }

    suspend fun searchCities(query: String): List<WeatherLocationOption> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=vi&format=json"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            if (conn.responseCode != 200) return@withContext emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JsonParser.parseString(body).asJsonObject.getAsJsonArray("results") ?: return@withContext emptyList()
            results.mapNotNull { el ->
                val obj = el.asJsonObject
                val name = obj.get("name")?.asString ?: return@mapNotNull null
                val lat = obj.get("latitude")?.asDouble ?: return@mapNotNull null
                val lon = obj.get("longitude")?.asDouble ?: return@mapNotNull null
                val admin1 = obj.get("admin1")?.asString ?: ""
                val country = obj.get("country")?.asString ?: ""
                val admin = listOf(admin1, country).filter { it.isNotBlank() }.joinToString(", ")
                WeatherLocationOption(name = name, admin = admin, lat = lat, lon = lon)
            }
        } catch (e: Exception) {
            Log.w(TAG, "City search failed: ${e.message}")
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveDeviceGpsLocation(context: Context): Triple<Double, Double, String?>? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        var best: Location? = null
        for (p in providers) {
            try {
                if (!lm.isProviderEnabled(p)) continue
                val loc = lm.getLastKnownLocation(p) ?: continue
                if (best == null || loc.time > best.time) best = loc
            } catch (_: Throwable) {}
        }
        val loc = best ?: return null
        val city = try {
            @Suppress("DEPRECATION")
            val addrs = Geocoder(context, Locale("vi", "VN")).getFromLocation(loc.latitude, loc.longitude, 1)
            val a = addrs?.firstOrNull()
            a?.subAdminArea?.takeIf { it.isNotBlank() }
                ?: a?.locality?.takeIf { it.isNotBlank() }
                ?: a?.adminArea?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
        return Triple(loc.latitude, loc.longitude, city)
    }

    @Volatile
    private var lastFetchTime = 0L
    @Volatile
    private var lastFailedTime = 0L
    private val isFetching = java.util.concurrent.atomic.AtomicBoolean(false)
    private const val CACHE_DURATION_MS = 25 * 60 * 1000L // 25 phút
    private const val FAIL_BACKOFF_MS = 5 * 60 * 1000L // 5 phút backoff khi mất mạng

    fun getWeatherDisplay(): String {
        val now = System.currentTimeMillis()
        val cacheExpired = (now - lastFetchTime > CACHE_DURATION_MS || lastFetchTime == 0L)
        val backoffPassed = (now - lastFailedTime > FAIL_BACKOFF_MS)
        if (cacheExpired && backoffPassed) {
            triggerRefresh()
        }
        return "${currentData.iconEmoji} ${currentData.temp}°C"
    }

    fun getTemperatureOnly(): String = "${currentData.temp}°"

    fun triggerRefresh() {
        if (!isFetching.compareAndSet(false, true)) return
        scope.launch {
            try {
                fetchWeatherDirect()
            } finally {
                isFetching.set(false)
            }
        }
    }

    suspend fun fetchWeatherDirect(context: Context? = appContext): LiveWeatherData = withContext(Dispatchers.IO) {
        if (context != null) bindContext(context)
        try {
            var lat = 10.822
            var lon = 106.6257
            var detectedCity = "TP. Hồ Chí Minh"
            var resolved = false

            val ctx = context ?: appContext
            if (ctx != null && isCustomLocation(ctx)) {
                val sp = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                val cLat = sp.getString(KEY_LAT, null)?.toDoubleOrNull()
                val cLon = sp.getString(KEY_LON, null)?.toDoubleOrNull()
                val cCity = sp.getString(KEY_CITY, null)
                if (cLat != null && cLon != null) {
                    lat = cLat
                    lon = cLon
                    if (!cCity.isNullOrBlank()) detectedCity = cCity
                    resolved = true
                }
            }

            if (!resolved && ctx != null) {
                val gps = resolveDeviceGpsLocation(ctx)
                if (gps != null) {
                    lat = gps.first
                    lon = gps.second
                    if (!gps.third.isNullOrBlank()) detectedCity = gps.third!!
                    resolved = true
                }
            }

            // 1. Fallback lấy tọa độ tương đối qua IP bằng HTTPS nếu chưa có GPS / không chọn vị trí tùy chọn
            val ipEndpoints = listOf(
                "https://ipwho.is/",
                "https://get.geojs.io/v1/ip/geo.json"
            )
            for (endpoint in ipEndpoints) {
                if (resolved) break
                var ipConn: HttpURLConnection? = null
                try {
                    ipConn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                        setRequestProperty("User-Agent", "DynamicHyper-App")
                    }
                    if (ipConn.responseCode == 200) {
                        val body = ipConn.inputStream.bufferedReader().use { it.readText() }
                        val json = JsonParser.parseString(body).asJsonObject
                        val latVal = json.get("latitude")?.asString?.toDoubleOrNull()
                            ?: json.get("lat")?.asDouble
                        val lonVal = json.get("longitude")?.asString?.toDoubleOrNull()
                            ?: json.get("lon")?.asDouble
                        if (latVal != null && lonVal != null) {
                            lat = latVal
                            lon = lonVal
                            resolved = true
                        }
                        val cityStr = json.get("city")?.asString?.takeIf { it.isNotBlank() }
                            ?: json.get("region")?.asString?.takeIf { it.isNotBlank() }
                        if (cityStr != null) detectedCity = cityStr
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "IP location fetch ($endpoint) skipped: ${e.message}")
                } finally {
                    ipConn?.disconnect()
                }
            }

            // 2. Lấy thời tiết từ Open-Meteo (HTTPS)
            val weatherUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code&daily=temperature_2m_max,temperature_2m_min&forecast_days=1"
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val root = JsonParser.parseString(body).asJsonObject
                    val current = root.getAsJsonObject("current")
                    val temp = current.get("temperature_2m").asDouble.roundToInt()
                    val apparentTemp = current.get("apparent_temperature")?.asDouble?.roundToInt() ?: temp
                    val humidity = current.get("relative_humidity_2m")?.asDouble?.roundToInt() ?: 75
                    val windSpeed = current.get("wind_speed_10m")?.asDouble?.roundToInt() ?: 10
                    val code = current.get("weather_code").asInt

                    val daily = root.getAsJsonObject("daily")
                    val tempMax = daily?.getAsJsonArray("temperature_2m_max")?.firstOrNull()?.asDouble?.roundToInt() ?: (temp + 3)
                    val tempMin = daily?.getAsJsonArray("temperature_2m_min")?.firstOrNull()?.asDouble?.roundToInt() ?: (temp - 4)

                    val (icon, condition) = when (code) {
                        0 -> "☀️" to "Trời nắng"
                        1, 2 -> "🌤️" to "Ít mây"
                        3 -> "⛅" to "Nhiều mây"
                        45, 48 -> "🌫️" to "Sương mù"
                        51, 53, 55 -> "🌦️" to "Mưa phùn"
                        61, 63, 65 -> "🌧️" to "Mưa rào"
                        80, 81, 82 -> "🌧️" to "Mưa to"
                        71, 73, 75, 85, 86 -> "❄️" to "Tuyết rơi"
                        95, 96, 99 -> "⛈️" to "Dông sét"
                        else -> "⛅" to "Mát mẻ"
                    }

                    currentData = LiveWeatherData(
                        temp = temp,
                        apparentTemp = apparentTemp,
                        condition = condition,
                        iconEmoji = icon,
                        city = detectedCity,
                        humidity = humidity,
                        windSpeed = windSpeed,
                        tempMax = tempMax,
                        tempMin = tempMin,
                        weatherCode = code
                    )
                    lastFetchTime = System.currentTimeMillis()
                    lastFailedTime = 0L
                    Log.d(TAG, "Weather updated: ${currentData.city} ${currentData.temp}°C, ${currentData.condition}")
                } else {
                    lastFailedTime = System.currentTimeMillis()
                }
            } finally {
                conn?.disconnect()
            }
        } catch (e: Exception) {
            lastFailedTime = System.currentTimeMillis()
            Log.e(TAG, "Error fetching weather: ${e.message}")
        }
        currentData
    }
}
