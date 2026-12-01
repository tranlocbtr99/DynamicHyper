package com.ltm.dynamichyper.feature.weather

import android.util.Log
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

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
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    var currentData = LiveWeatherData()
        private set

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

    suspend fun fetchWeatherDirect(): LiveWeatherData = withContext(Dispatchers.IO) {
        try {
            var lat = 10.822
            var lon = 106.6257
            var detectedCity = "TP. Hồ Chí Minh"

            // 1. Lấy tọa độ tương đối qua IP bằng HTTPS (Android 9+ chặn hoàn toàn HTTP cleartext!)
            var ipResolved = false
            val ipEndpoints = listOf(
                "https://ipwho.is/",
                "https://get.geojs.io/v1/ip/geo.json"
            )
            for (endpoint in ipEndpoints) {
                if (ipResolved) break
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
                            ipResolved = true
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
