package com.ltm.dynamichyper.feature.islands

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

/**
 * Bộ tải mảnh bản đồ nền tối siêu nhẹ (Zero-SDK, Zero-API-Key) + bộ đọc GPS/La bàn chỉ chạy
 * khi thẻ bung Chỉ Đường đang mở (đóng thẻ là tự hủy listener, 0% hao pin nền).
 */
object NavMiniMapTileProvider {

    const val DEFAULT_ZOOM = 16
    private val tileCache = LruCache<String, Bitmap>(48)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    data class TileCoord(val x: Double, val y: Double)

    /**
     * Chuyển tọa độ (lat, lon) sang tọa độ Slippy Tile dạng số thực (x, y) tại mức zoom.
     */
    fun latLonToTileDouble(lat: Double, lon: Double, zoom: Int = DEFAULT_ZOOM): TileCoord {
        val clampedLat = lat.coerceIn(-85.05112878, 85.05112878)
        val n = (1 shl zoom).toDouble()
        val x = (lon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return TileCoord(x, y)
    }

    fun getCachedTile(zoom: Int, x: Int, y: Int): Bitmap? {
        val key = "$zoom/$x/$y"
        return synchronized(tileCache) { tileCache.get(key) }
    }

    suspend fun loadTileIfNeeded(zoom: Int, x: Int, y: Int): Bitmap? {
        val maxIdx = (1 shl zoom) - 1
        if (y !in 0..maxIdx) return null
        val wrappedX = ((x % (maxIdx + 1)) + (maxIdx + 1)) % (maxIdx + 1)
        val key = "$zoom/$wrappedX/$y"
        synchronized(tileCache) { tileCache.get(key) }?.let { return it }
        if (!inFlight.add(key)) return null

        return try {
            withContext(Dispatchers.IO) {
                val sub = when (abs(wrappedX + y) % 4) {
                    0 -> "a"
                    1 -> "b"
                    2 -> "c"
                    else -> "d"
                }
                val url = URL("https://$sub.basemaps.cartocdn.com/dark_all/$zoom/$wrappedX/$y@2x.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4500
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "DynamicHyper/2.7 (HyperOS Navigation MiniMap)")
                }
                try {
                    if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                        conn.inputStream.use { stream ->
                            BitmapFactory.decodeStream(stream)?.also { bmp ->
                                synchronized(tileCache) { tileCache.put(key, bmp) }
                            }
                        }
                    } else null
                } finally {
                    conn.disconnect()
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            inFlight.remove(key)
        }
    }

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }
}

data class NavLocationState(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val bearingDeg: Float = 0f,
    val speedKmh: Int = 0,
    val hasFix: Boolean = false,
    val hasPermission: Boolean = false
)

/**
 * Composable đọc vị trí GPS + la bàn mượt mà CHỈ trong vòng đời thẻ bung đang hiển thị.
 */
@SuppressLint("MissingPermission")
@Composable
fun rememberNavLocationState(enabled: Boolean): NavLocationState {
    val context = LocalContext.current
    val hasPerm = remember(context) { NavMiniMapTileProvider.hasLocationPermission(context) }
    var state by remember { mutableStateOf(NavLocationState(hasPermission = hasPerm)) }

    DisposableEffect(context, enabled, hasPerm) {
        if (!enabled || !hasPerm) {
            state = NavLocationState(hasPermission = hasPerm)
            return@DisposableEffect onDispose {}
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

        // Đọc vị trí gần nhất ngay lập tức để bản đồ hiện tức thì (0ms chờ GPS fix)
        try {
            val bestLast = listOfNotNull(
                runCatching { lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull(),
                runCatching { lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
                runCatching { lm?.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull()
            ).maxByOrNull { it.time }

            if (bestLast != null) {
                state = state.copy(
                    lat = bestLast.latitude,
                    lon = bestLast.longitude,
                    bearingDeg = if (bestLast.hasBearing()) bestLast.bearing else state.bearingDeg,
                    speedKmh = if (bestLast.hasSpeed()) (bestLast.speed * 3.6f).roundToInt() else 0,
                    hasFix = true,
                    hasPermission = true
                )
            }
        } catch (_: Exception) {}

        val locListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt() else state.speedKmh
                val newBearing = if (location.hasBearing() && location.speed > 1.5f) {
                    location.bearing
                } else {
                    state.bearingDeg
                }
                state = state.copy(
                    lat = location.latitude,
                    lon = location.longitude,
                    bearingDeg = newBearing,
                    speedKmh = speedKmh,
                    hasFix = true,
                    hasPermission = true
                )
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }

        try {
            if (lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500L, 2f, locListener, Looper.getMainLooper())
            }
            if (lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2500L, 5f, locListener, Looper.getMainLooper())
            }
        } catch (_: Exception) {}

        // La bàn mượt khi đứng yên hoặc chạy chậm (< 5 km/h)
        val rotMatrix = FloatArray(9)
        val orientation = FloatArray(3)
        var lastSensorUpdate = 0L
        val sensorListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val now = System.currentTimeMillis()
                if (now - lastSensorUpdate < 90L) return
                lastSensorUpdate = now
                if (state.speedKmh >= 8) return // Đang chạy nhanh ưu tiên GPS bearing ổn định hơn
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                SensorManager.getOrientation(rotMatrix, orientation)
                val azimuthDeg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).toFloat()
                state = state.copy(bearingDeg = azimuthDeg)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        try {
            sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensor ->
                sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        } catch (_: Exception) {}

        onDispose {
            try { lm?.removeUpdates(locListener) } catch (_: Exception) {}
            try { sm?.unregisterListener(sensorListener) } catch (_: Exception) {}
        }
    }

    return state
}
