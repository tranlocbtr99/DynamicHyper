package com.ltm.dynamichyper.feature.islands

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.view.WindowManager
import com.ltm.dynamichyper.core.ShizukuEngine
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Bộ đọc thông số phần cứng & hệ thống chuyên sâu 100% KHÔNG CẦN ROOT (chỉ dùng API chuẩn Android,
 * file sysfs/proc quyền `-r--r--r--` và `dumpsys thermalservice` qua Shizuku có fallback an toàn).
 */
object HardwareTelemetryProvider {

    data class CpuCoreSample(
        val coreIndex: Int,
        val curMhz: Int,
        val maxMhz: Int
    ) {
        val loadRatio: Float
            get() = if (maxMhz > 0) (curMhz.toFloat() / maxMhz.toFloat()).coerceIn(0.08f, 1f) else 0.25f
    }

    data class ThermalSnapshot(
        val cpuMaxC: Float?,
        val gpuMaxC: Float?,
        val batteryC: Float?,
        val statusLabel: String
    )

    data class MemAndZramSnapshot(
        val ramUsedGb: Float,
        val ramTotalGb: Float,
        val ramAvailGb: Float,
        val zramUsedGb: Float,
        val zramTotalGb: Float
    ) {
        val ramPercent: Int
            get() = if (ramTotalGb > 0f) ((ramUsedGb / ramTotalGb) * 100f).toInt().coerceIn(0, 100) else 0
    }

    data class DeepBatterySnapshot(
        val percent: Int,
        val isCharging: Boolean,
        val tempC: Int,
        val voltageMv: Int,
        val currentMa: Int,
        val powerWatts: Double,
        val chargeCounterMah: Int?,
        val sohPercent: String?
    )

    data class NetworkSpeedSnapshot(
        val rxBytesPerSec: Long,
        val txBytesPerSec: Long,
        val networkType: String,
        val linkSpeedMbps: Int,
        val pingMs: Int?
    )

    data class SystemPerfSnapshot(
        val cores: List<CpuCoreSample>,
        val maxCurMhz: Int,
        val refreshRateHz: Int,
        val thermal: ThermalSnapshot,
        val storageFreeGb: Float,
        val storageTotalGb: Float
    )

    data class ClockAlarmSnapshot(
        val timeMain: String,
        val seconds: String,
        val dateText: String,
        val dayProgress: Float,
        val nextAlarmText: String?
    )

    @Volatile
    private var lastRxBytes: Long = -1L
    @Volatile
    private var lastTxBytes: Long = -1L
    @Volatile
    private var lastTrafficTimeMs: Long = 0L

    @Volatile
    private var cachedMaxMhz: Map<Int, Int> = emptyMap()

    @Volatile
    private var cachedThermal: ThermalSnapshot? = null
    @Volatile
    private var lastThermalFetchMs: Long = 0L

    @Volatile
    private var cachedPingMs: Int? = null
    @Volatile
    private var lastPingFetchMs: Long = 0L

    private val thermalLineRegex = Regex(
        "Temperature\\{mValue=([0-9.]+),\\s*mType=(\\d+),\\s*mName=([^,]+),"
    )

    /** Đọc xung nhịp thực tế các nhân CPU (`scaling_cur_freq`, `-r--r--r--`, 100% không cần root). */
    fun readCpuCores(): List<CpuCoreSample> {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
        if (cachedMaxMhz.isEmpty()) {
            val maxMap = HashMap<Int, Int>(coreCount)
            for (i in 0 until coreCount) {
                val maxKhz = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
                if (maxKhz != null && maxKhz > 0L) {
                    maxMap[i] = (maxKhz / 1000L).toInt()
                }
            }
            if (maxMap.isNotEmpty()) cachedMaxMhz = maxMap
        }
        val list = ArrayList<CpuCoreSample>(coreCount)
        for (i in 0 until coreCount) {
            val curKhz = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq") ?: continue
            val curMhz = (curKhz / 1000L).toInt().coerceAtLeast(0)
            val maxMhz = (cachedMaxMhz[i] ?: curMhz).coerceAtLeast(curMhz).coerceAtLeast(1000)
            list.add(CpuCoreSample(i, curMhz, maxMhz))
        }
        return list
    }

    /** Parse output `dumpsys thermalservice` (unit-testable) thành nhiệt độ CPU/GPU/Pin cao nhất. */
    internal fun parseThermalServiceOutput(raw: String, fallbackStatusLabel: String): ThermalSnapshot {
        var cpuMax: Float? = null
        var gpuMax: Float? = null
        var batMax: Float? = null
        for (m in thermalLineRegex.findAll(raw)) {
            val value = m.groupValues[1].toFloatOrNull() ?: continue
            if (value <= 0f || value > 130f) continue
            val type = m.groupValues[2].toIntOrNull() ?: -1
            val name = m.groupValues[3].trim().uppercase(Locale.US)
            when {
                type == 0 || name.startsWith("CPU") -> cpuMax = maxOf(cpuMax ?: value, value)
                type == 1 || name.startsWith("GPU") -> gpuMax = maxOf(gpuMax ?: value, value)
                type == 2 || name.contains("BATT") -> batMax = maxOf(batMax ?: value, value)
            }
        }
        return ThermalSnapshot(
            cpuMaxC = cpuMax,
            gpuMaxC = gpuMax,
            batteryC = batMax,
            statusLabel = fallbackStatusLabel
        )
    }

    /** Đọc nhiệt độ CPU/GPU thật qua Shizuku `thermalservice` (cache 2.5s), fallback `PowerManager.currentThermalStatus`. */
    fun readThermalSnapshot(context: Context): ThermalSnapshot {
        val statusLabel = readThermalStatusLabel(context)
        val now = System.currentTimeMillis()
        val prev = cachedThermal
        if (prev != null && now - lastThermalFetchMs < 2500L) {
            return prev.copy(statusLabel = statusLabel)
        }
        if (ShizukuEngine.hasShizukuPermission()) {
            val (code, out) = ShizukuEngine.execCommand(
                "dumpsys thermalservice 2>/dev/null | grep 'Temperature{'",
                timeoutSeconds = 2L
            )
            if (code == 0 && out.isNotBlank()) {
                val parsed = parseThermalServiceOutput(out, statusLabel)
                cachedThermal = parsed
                lastThermalFetchMs = now
                return parsed
            }
        }
        val batC = IdleIslandRenderer.getBatteryTemperature(context).toFloat()
        val fallback = ThermalSnapshot(null, null, batC, statusLabel)
        cachedThermal = fallback
        lastThermalFetchMs = now
        return fallback
    }

    private fun readThermalStatusLabel(context: Context): String {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (pm?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Mát mẻ"
                PowerManager.THERMAL_STATUS_LIGHT -> "Bình thường"
                PowerManager.THERMAL_STATUS_MODERATE -> "Hơi ấm"
                PowerManager.THERMAL_STATUS_SEVERE -> "Nóng"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Rất nóng"
                else -> "Ổn định"
            }
        } catch (_: Throwable) {
            "Ổn định"
        }
    }

    /** Parse `/proc/meminfo` (unit-testable) để lấy cả RAM thật lẫn ZRAM / Swap mở rộng Xiaomi. */
    internal fun parseProcMemInfo(raw: String): MemAndZramSnapshot? {
        var memTotalKb = 0L
        var memAvailKb = 0L
        var swapTotalKb = 0L
        var swapFreeKb = 0L
        for (line in raw.lineSequence()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 2) continue
            val value = parts[1].toLongOrNull() ?: continue
            when (parts[0]) {
                "MemTotal:" -> memTotalKb = value
                "MemAvailable:" -> memAvailKb = value
                "SwapTotal:" -> swapTotalKb = value
                "SwapFree:" -> swapFreeKb = value
            }
        }
        if (memTotalKb <= 0L) return null
        val kbToGb = 1f / (1024f * 1024f)
        val totalGb = memTotalKb * kbToGb
        val availGb = memAvailKb.coerceIn(0L, memTotalKb) * kbToGb
        val usedGb = (totalGb - availGb).coerceAtLeast(0f)
        val swapTotalGb = swapTotalKb * kbToGb
        val swapUsedGb = (swapTotalKb - swapFreeKb).coerceAtLeast(0L) * kbToGb
        return MemAndZramSnapshot(usedGb, totalGb, availGb, swapUsedGb, swapTotalGb)
    }

    fun readMemAndZram(context: Context): MemAndZramSnapshot {
        try {
            val raw = File("/proc/meminfo").readText()
            parseProcMemInfo(raw)?.let { return it }
        } catch (_: Throwable) {}
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val total = (mi.totalMem / (1024f * 1024f * 1024f)).coerceAtLeast(1f)
        val avail = (mi.availMem / (1024f * 1024f * 1024f)).coerceIn(0f, total)
        return MemAndZramSnapshot((total - avail).coerceAtLeast(0f), total, avail, 0f, 0f)
    }

    /** Đọc thông số Pin chuyên sâu: %, công suất tiêu thụ/sạc tức thời (W), mA, mV, Charge counter (mAh), SoH Xiaomi. */
    fun readDeepBattery(context: Context): DeepBatterySnapshot {
        val sticky = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) { null }
        val lvl = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (lvl >= 0 && scale > 0) (lvl * 100 / scale).coerceIn(0, 100) else 80
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = ((sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 340) ?: 340) / 10)
        val voltageMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000) ?: 4000

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurrent = try { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0 } catch (_: Throwable) { 0 }
        // Trên Xiaomi, CURRENT_NOW thường ở đơn vị µA; chuẩn hóa sang mA
        val currentMa = if (abs(rawCurrent) > 10_000) rawCurrent / 1000 else rawCurrent
        val absWatts = (abs(currentMa).toDouble() * voltageMv.toDouble()) / 1_000_000.0
        val signedWatts = if (isCharging) absWatts else -absWatts

        val chargeCounterUah = try { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0 } catch (_: Throwable) { 0 }
        val chargeCounterMah = if (chargeCounterUah > 10_000) chargeCounterUah / 1000 else if (chargeCounterUah > 0) chargeCounterUah else null

        val soh = try {
            Settings.Secure.getString(context.contentResolver, "pc_sec_user0_ui_soh")?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) { null }

        return DeepBatterySnapshot(
            percent = pct,
            isCharging = isCharging,
            tempC = tempC,
            voltageMv = voltageMv,
            currentMa = abs(currentMa),
            powerWatts = signedWatts,
            chargeCounterMah = chargeCounterMah,
            sohPercent = soh
        )
    }

    /** Đọc tốc độ mạng tức thời (`TrafficStats`), loại kết nối và Ping TCP tới `1.1.1.1` (cache 3s). */
    fun readNetworkSpeed(context: Context, measurePing: Boolean = true): NetworkSpeedSnapshot {
        val now = System.currentTimeMillis()
        val curRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val curTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        var rxRate = 0L
        var txRate = 0L
        if (lastTrafficTimeMs > 0L && lastRxBytes >= 0L && now > lastTrafficTimeMs) {
            val dtMs = (now - lastTrafficTimeMs).coerceAtLeast(250L)
            rxRate = (((curRx - lastRxBytes).coerceAtLeast(0L) * 1000L) / dtMs)
            txRate = (((curTx - lastTxBytes).coerceAtLeast(0L) * 1000L) / dtMs)
        }
        lastRxBytes = curRx
        lastTxBytes = curTx
        lastTrafficTimeMs = now

        var netType = "Ngoại tuyến"
        var linkMbps = 0
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            if (caps != null) {
                netType = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "5G / 4G"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                    else -> "Mạng"
                }
                linkMbps = (caps.linkDownstreamBandwidthKbps / 1000).coerceAtLeast(0)
            }
        } catch (_: Throwable) {}

        val ping = if (measurePing && netType != "Ngoại tuyến") {
            if (now - lastPingFetchMs > 3000L || cachedPingMs == null) {
                cachedPingMs = measureTcpPingMs("1.1.1.1", 443, 650)
                lastPingFetchMs = now
            }
            cachedPingMs
        } else {
            null
        }
        return NetworkSpeedSnapshot(rxRate, txRate, netType, linkMbps, ping)
    }

    private fun measureTcpPingMs(host: String, port: Int, timeoutMs: Int): Int? {
        return try {
            val start = android.os.SystemClock.elapsedRealtime()
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            (android.os.SystemClock.elapsedRealtime() - start).toInt().coerceIn(1, 999)
        } catch (_: Throwable) {
            null
        }
    }

    fun readSystemPerf(context: Context): SystemPerfSnapshot {
        val cores = readCpuCores()
        val maxCurMhz = cores.maxOfOrNull { it.curMhz } ?: 0
        val hz = readRefreshRateHz(context)
        val thermal = readThermalSnapshot(context)
        val (freeGb, totalGb) = readStorageGb()
        return SystemPerfSnapshot(cores, maxCurMhz, hz, thermal, freeGb, totalGb)
    }

    fun readRefreshRateHz(context: Context): Int {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            @Suppress("DEPRECATION")
            val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try { context.display.refreshRate } catch (_: Throwable) { null }
                    ?: wm?.defaultDisplay?.refreshRate
            } else {
                wm?.defaultDisplay?.refreshRate
            }
            (rate ?: 60f).toInt().coerceIn(30, 240)
        } catch (_: Throwable) {
            60
        }
    }

    private fun readStorageGb(): Pair<Float, Float> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes / (1024f * 1024f * 1024f)
            val free = stat.availableBytes / (1024f * 1024f * 1024f)
            free to total
        } catch (_: Throwable) {
            0f to 0f
        }
    }

    fun readClockAndAlarm(context: Context): ClockAlarmSnapshot {
        val cal = Calendar.getInstance()
        val mainFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val secFmt = SimpleDateFormat("ss", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd/MM", Locale.forLanguageTag("vi-VN"))
        val nowDate = cal.time
        val minsToday = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val progress = (minsToday / 1440f).coerceIn(0f, 1f)

        val nextAlarm = try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            val triggerMs = am?.nextAlarmClock?.triggerTime
            if (triggerMs != null && triggerMs > 0L) {
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(triggerMs))
            } else null
        } catch (_: Throwable) {
            null
        }
        return ClockAlarmSnapshot(
            timeMain = mainFmt.format(nowDate),
            seconds = secFmt.format(nowDate),
            dateText = dateFmt.format(nowDate).replaceFirstChar { it.uppercase() },
            dayProgress = progress,
            nextAlarmText = nextAlarm
        )
    }

    /** Định dạng tốc độ mạng ngắn gọn (≤ 7 ký tự) để hiển thị đẹp trên viên thuốc Đảo Chờ. */
    fun formatSpeedCompact(bytesPerSec: Long): String {
        val b = bytesPerSec.coerceAtLeast(0L)
        return when {
            b >= 1_048_576L -> String.format(Locale.US, "%.1fM/s", b / 1_048_576.0)
            b >= 1_024L -> "${b / 1_024L}K/s"
            else -> "${b}B/s"
        }
    }

    private fun readLongFile(path: String): Long? {
        return try {
            File(path).readText().trim().toLongOrNull()
        } catch (_: Throwable) {
            null
        }
    }
}
