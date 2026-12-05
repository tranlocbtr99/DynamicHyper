package com.ltm.dynamichyper

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.ui.screens.DashboardScreen
import com.ltm.dynamichyper.ui.screens.OnboardingTermsScreen
import com.ltm.dynamichyper.ui.screens.SplashScreen
import com.ltm.dynamichyper.ui.theme.DynamicHyperTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private lateinit var prefs: PreferencesManager

    private var hasRequestedShizukuOnce = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (ShizukuEngine.hasShizukuPermission()) {
            CoroutineScope(Dispatchers.IO).launch {
                ShizukuEngine.applyOneTouchOptimizations(this@MainActivity)
            }
        }
    }

    private val requestPermissionResultListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                CoroutineScope(Dispatchers.IO).launch {
                    ShizukuEngine.applyOneTouchOptimizations(this@MainActivity)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefs = PreferencesManager(this)

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addRequestPermissionResultListener(requestPermissionResultListener)
        } catch (_: Throwable) {}

        // Nếu đã từng cấp quyền Shizuku từ trước -> tự động tối ưu ngầm trên IO
        if (ShizukuEngine.isShizukuAvailable() && ShizukuEngine.hasShizukuPermission()) {
            CoroutineScope(Dispatchers.IO).launch {
                ShizukuEngine.applyOneTouchOptimizations(this@MainActivity)
                com.ltm.dynamichyper.core.AppLogger.i("MainActivity", "Tự động áp dụng tối ưu hóa Shizuku & cấp Op 10020 thành công")
            }
        }

        // Tự động khởi động Đảo Chờ nếu đã bật trong thiết lập & đã chấp nhận điều khoản
        CoroutineScope(Dispatchers.Main).launch {
            if (!prefs.isTermsAccepted.first()) return@launch
            val isIdle = prefs.isIdleIslandEnabled.first()
            val width = prefs.idleIslandWidth.first()
            val style = prefs.idleIslandStyle.first()
            if (isIdle) {
                IdleIslandManager.showIdleIsland(this@MainActivity, width, style)
            }
        }

        setContent {
            DynamicHyperTheme {
                var isSplashShowing by remember { mutableStateOf(true) }
                val isTermsAccepted by prefs.isTermsAccepted.collectAsState(initial = false)
                val scope = rememberCoroutineScope()

                Crossfade(targetState = isSplashShowing, label = "splashTransition") { showingSplash ->
                    if (showingSplash) {
                        SplashScreen(
                            onTimeout = { isSplashShowing = false }
                        )
                    } else {
                        // Bắt buộc người dùng tích đồng ý điều khoản & miễn trừ trách nhiệm trước khi vào giao diện app
                        Crossfade(targetState = isTermsAccepted, label = "termsTransition") { accepted ->
                            if (!accepted) {
                                OnboardingTermsScreen(
                                    onAcceptAndStart = {
                                        scope.launch {
                                            prefs.setTermsAccepted(true)
                                            bootstrapAppIfAccepted()
                                        }
                                    }
                                )
                            } else {
                                DashboardScreen(prefs = prefs)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.ltm.dynamichyper.billing.LicenseManager.refreshSilently(this)
        bootstrapAppIfAccepted()
    }

    private fun bootstrapAppIfAccepted() {
        lifecycleScope.launch {
            if (!prefs.isTermsAccepted.first()) return@launch
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
                }
            }
            if (!hasRequestedShizukuOnce && ShizukuEngine.isShizukuAvailable() && !ShizukuEngine.hasShizukuPermission()) {
                hasRequestedShizukuOnce = true
                ShizukuEngine.requestShizukuPermission()
            }
            try {
                val serviceIntent = android.content.Intent(this@MainActivity, com.ltm.dynamichyper.service.KeepAliveService::class.java)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            } catch (e: Exception) {
                com.ltm.dynamichyper.core.AppLogger.e("MainActivity", "Lỗi khởi động KeepAliveService: ${e.message}")
            }

            // Watchdog phải chạy cả khi listener đang chết (dead-binding sau cập nhật).
            com.ltm.dynamichyper.core.ListenerWatchdog.ensureStarted(applicationContext)
            // Làm nóng khóa XMSF trước lần gửi đầu tiên để Test/Đảo không bị trễ 2-8 giây.
            lifecycleScope.launch {
                com.ltm.dynamichyper.core.ShizukuEngine.prewarmXmsfBypass(applicationContext)
            }

            try {
                if (prefs.isIdleIslandEnabled.first()) {
                    val width = prefs.idleIslandWidth.first()
                    val style = prefs.idleIslandStyle.first()
                    IdleIslandManager.showIdleIsland(this@MainActivity, width, style)
                }
            } catch (_: Exception) {}

            // Áp dụng lại chính sách chặn cuộc gọi bung toàn màn hình (chỉ khi có PRO).
            try {
                if (ShizukuEngine.hasShizukuPermission()) {
                    val shouldBlock = prefs.isBlockFullscreenCall.first() &&
                        com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                            com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
                        )
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        ShizukuEngine.blockAllFullScreenCalls(shouldBlock)
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeRequestPermissionResultListener(requestPermissionResultListener)
        } catch (_: Throwable) {}
    }
}
