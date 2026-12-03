package com.ltm.dynamichyper.billing

import android.content.Context
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.service.IdleIslandTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Quản lý trạng thái bản quyền DynamicHyper PRO toàn ứng dụng.
 * - Đọc bản sao đồng bộ trong SharedPreferences (<1ms) lúc init() để chống race-condition khi khởi động máy.
 * - Xác thực chữ ký Ed25519 + toàn vẹn APK (`AppIntegrityGuard`) hoàn toàn offline.
 * - Tự động đồng bộ lại Đảo Chờ và Quick Settings Tile ngay khi trạng thái PRO thay đổi.
 */
object LicenseManager {

    private const val TAG = "DynamicHyper:Billing"
    private const val PREF_FAST_MIRROR = "dh_lic_fast_mirror"
    private const val KEY_MIRROR_TOKEN = "t"
    private const val KEY_MIRROR_TIME = "ts"
    private const val REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000L

    /** Ứng dụng được miễn phí Fix trễ thông báo trên bản FREE. */
    val FREE_NOTIF_FIX_PACKAGES: Set<String> = setOf(
        "com.facebook.orca", // Messenger
        "com.zing.zalo"      // Zalo
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(LicenseState())
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var lastRefreshMs = 0L

    val isProActive: Boolean
        get() {
            val st = _state.value
            if (!st.isProActive) return false
            val ctx = appContextRef
            return if (ctx != null) AppIntegrityGuard.verifyRuntimeSeal(ctx) else true
        }

    fun hasAccess(feature: ProFeature): Boolean {
        return isProActive
    }

    /**
     * Kiểm tra gói ứng dụng có được phép dùng Fix trễ thông báo hay không:
     * - Bản FREE: chỉ cho phép Messenger (`com.facebook.orca`) & Zalo (`com.zing.zalo`).
     * - Bản PRO: cho phép toàn bộ ứng dụng.
     */
    fun canFixNotificationFor(packageName: String): Boolean {
        if (isProActive) return true
        return packageName in FREE_NOTIF_FIX_PACKAGES
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (initialized) return
        initialized = true

        // 1. Khôi phục tức thì (<1ms) từ SharedPreferences mirror để tránh race-condition lúc Boot/Service start
        try {
            val sp = appCtx.getSharedPreferences(PREF_FAST_MIRROR, Context.MODE_PRIVATE)
            val mirrorToken = sp.getString(KEY_MIRROR_TOKEN, "") ?: ""
            val mirrorTime = sp.getLong(KEY_MIRROR_TIME, 0L)
            if (mirrorToken.isNotBlank()) {
                evaluateTokenSync(appCtx, mirrorToken, mirrorTime, updateState = true)
            }
        } catch (_: Throwable) {}

        // 2. Đồng bộ chắc chắn với DataStore trên IO
        scope.launch {
            verifyStoredToken(appCtx)
        }
    }

    private fun evaluateTokenSync(
        context: Context,
        token: String,
        lastTrusted: Long,
        updateState: Boolean
    ): LicenseCryptoVerifier.VerifyResult {
        if (!AppIntegrityGuard.verifyRuntimeSeal(context)) {
            if (updateState) _state.value = LicenseState()
            return LicenseCryptoVerifier.VerifyResult.Invalid("Chữ ký ứng dụng hoặc môi trường chạy không hợp lệ")
        }
        val deviceHash = DeviceIdentity.getDeviceHash(context)
        val res = LicenseCryptoVerifier.verifyToken(
            token = token,
            expectedDeviceHash = deviceHash,
            publicKeySpkiBase64 = AppIntegrityGuard.decodePublicKey(),
            nowMs = System.currentTimeMillis(),
            lastTrustedTimeMs = lastTrusted
        )
        if (updateState) {
            _state.value = when (res) {
                is LicenseCryptoVerifier.VerifyResult.Valid -> LicenseState(
                    planType = res.planType,
                    licenseKey = res.payload.licenseKey,
                    expiresAt = res.payload.expiresAt,
                    isVerified = true,
                    lastTrustedTimeMs = maxOf(System.currentTimeMillis(), lastTrusted, res.payload.issuedAt)
                )
                is LicenseCryptoVerifier.VerifyResult.Invalid -> LicenseState()
            }
        }
        return res
    }

    private fun saveMirror(context: Context, token: String, trustedTime: Long) {
        try {
            context.getSharedPreferences(PREF_FAST_MIRROR, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MIRROR_TOKEN, token)
                .putLong(KEY_MIRROR_TIME, trustedTime)
                .apply()
        } catch (_: Throwable) {}
    }

    private fun notifySystemComponents(context: Context) {
        try {
            IdleIslandManager.reassertStatic(force = true, delayMs = 80L)
            IdleIslandTileService.requestTileUpdate(context)
        } catch (_: Throwable) {}
    }

    suspend fun verifyStoredToken(context: Context): LicenseState {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        val prefs = PreferencesManager(appCtx)
        val token = prefs.licenseToken.first()
        val lastTrusted = prefs.lastTrustedTime.first()
        val prevActive = _state.value.isProActive

        if (token.isBlank()) {
            saveMirror(appCtx, "", lastTrusted)
            val freeState = LicenseState()
            _state.value = freeState
            if (prevActive) notifySystemComponents(appCtx)
            // Khi mới cài lại app (token cục bộ rỗng) -> tự động kiểm tra khôi phục PRO theo deviceHash ngay lập tức
            refreshSilently(appCtx, force = true)
            return freeState
        }

        val now = System.currentTimeMillis()
        return when (val res = evaluateTokenSync(appCtx, token, lastTrusted, updateState = true)) {
            is LicenseCryptoVerifier.VerifyResult.Valid -> {
                val trusted = maxOf(now, lastTrusted, res.payload.issuedAt)
                prefs.setLastTrustedTime(trusted)
                saveMirror(appCtx, token, trusted)
                if (!prevActive) notifySystemComponents(appCtx)
                _state.value
            }
            is LicenseCryptoVerifier.VerifyResult.Invalid -> {
                AppLogger.w(TAG, "Token không hợp lệ: ${res.reason}")
                if (prevActive) notifySystemComponents(appCtx)
                _state.value
            }
        }
    }

    suspend fun applySignedToken(context: Context, signedToken: String): Result<LicenseState> {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        val prefs = PreferencesManager(appCtx)
        val lastTrusted = prefs.lastTrustedTime.first()
        val now = System.currentTimeMillis()

        return when (val res = evaluateTokenSync(appCtx, signedToken, lastTrusted, updateState = true)) {
            is LicenseCryptoVerifier.VerifyResult.Valid -> {
                val trusted = maxOf(now, lastTrusted, res.payload.issuedAt)
                prefs.setLicenseToken(signedToken)
                prefs.setLastTrustedTime(trusted)
                saveMirror(appCtx, signedToken, trusted)
                AppLogger.i(TAG, "Kích hoạt bản quyền thành công: ${res.planType}")
                notifySystemComponents(appCtx)
                Result.success(_state.value)
            }
            is LicenseCryptoVerifier.VerifyResult.Invalid -> {
                Result.failure(IllegalStateException(res.reason))
            }
        }
    }

    suspend fun startFreeTrial(context: Context): Result<LicenseState> {
        val deviceHash = DeviceIdentity.getDeviceHash(context.applicationContext)
        val resp = BillingApiClient.startTrial(deviceHash).getOrElse { return Result.failure(it) }
        val token = resp.signedToken
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException(resp.error ?: "Không thể kích hoạt dùng thử"))
        }
        return applySignedToken(context, token)
    }

    suspend fun activateLicenseKey(context: Context, licenseKey: String): Result<LicenseState> {
        val deviceHash = DeviceIdentity.getDeviceHash(context.applicationContext)
        val resp = BillingApiClient.activateKey(licenseKey, deviceHash).getOrElse { return Result.failure(it) }
        val token = resp.signedToken
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException(resp.error ?: "Mã kích hoạt không hợp lệ"))
        }
        return applySignedToken(context, token)
    }

    /**
     * Khôi phục gói PRO đã mua trên thiết bị này theo `deviceHash` (bỏ qua cooldown 12h),
     * hữu ích khi người dùng gỡ app cài lại lúc chưa có mạng rồi sau đó mới kết nối Wi-Fi/4G.
     */
    suspend fun restoreLicenseNow(context: Context): Result<LicenseState> {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        val deviceHash = DeviceIdentity.getDeviceHash(appCtx)
        val resp = BillingApiClient.refreshLicense(deviceHash).getOrElse { return Result.failure(it) }
        lastRefreshMs = System.currentTimeMillis()
        val token = resp.signedToken
        if (!token.isNullOrBlank()) {
            return applySignedToken(appCtx, token)
        }
        return Result.failure(
            IllegalStateException("Thiết bị này chưa có gói PRO đang hoạt động. Nếu bạn vừa đổi máy, hãy nhập Mã License Key.")
        )
    }

    fun refreshSilently(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshMs < REFRESH_INTERVAL_MS) return
        val appCtx = context.applicationContext
        appContextRef = appCtx
        scope.launch {
            val deviceHash = DeviceIdentity.getDeviceHash(appCtx)
            val resp = BillingApiClient.refreshLicense(deviceHash).getOrNull() ?: return@launch
            // Chỉ ghi nhận lastRefreshMs khi gọi server thành công (tránh khóa 12h lúc mất mạng)
            lastRefreshMs = System.currentTimeMillis()
            val token = resp.signedToken
            if (!token.isNullOrBlank()) {
                applySignedToken(appCtx, token)
            } else if (resp.ok && resp.planType == "FREE") {
                val wasActive = _state.value.isProActive
                PreferencesManager(appCtx).setLicenseToken("")
                saveMirror(appCtx, "", System.currentTimeMillis())
                _state.value = LicenseState()
                if (wasActive) notifySystemComponents(appCtx)
            }
        }
    }

    /** Hỗ trợ kiểm thử đơn vị (Unit Test). */
    internal fun setStateForTest(newState: LicenseState) {
        appContextRef = null
        _state.value = newState
    }
}
