package com.ltm.dynamichyper.billing

import android.content.Context
import com.ltm.dynamichyper.BuildConfig
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.data.PreferencesManager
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
 * - Lưu token đã ký Ed25519 trong DataStore (không lưu boolean trần).
 * - Xác thực offline 100% lúc khởi động; đồng bộ lại server định kỳ mỗi 12 giờ.
 */
object LicenseManager {

    private const val TAG = "DynamicHyper:Billing"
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
    private var initialized = false

    @Volatile
    private var lastRefreshMs = 0L

    val isProActive: Boolean
        get() = _state.value.isProActive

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
        if (initialized) return
        initialized = true
        val appCtx = context.applicationContext
        scope.launch {
            verifyStoredToken(appCtx)
        }
    }

    suspend fun verifyStoredToken(context: Context): LicenseState {
        val prefs = PreferencesManager(context.applicationContext)
        val token = prefs.licenseToken.first()
        val lastTrusted = prefs.lastTrustedTime.first()
        val now = System.currentTimeMillis()
        val deviceHash = DeviceIdentity.getDeviceHash(context.applicationContext)

        if (token.isBlank()) {
            val freeState = LicenseState()
            _state.value = freeState
            return freeState
        }

        return when (
            val res = LicenseCryptoVerifier.verifyToken(
                token = token,
                expectedDeviceHash = deviceHash,
                publicKeySpkiBase64 = BuildConfig.LICENSE_PUBLIC_KEY,
                nowMs = now,
                lastTrustedTimeMs = lastTrusted
            )
        ) {
            is LicenseCryptoVerifier.VerifyResult.Valid -> {
                val trusted = maxOf(now, lastTrusted, res.payload.issuedAt)
                prefs.setLastTrustedTime(trusted)
                val active = LicenseState(
                    planType = res.planType,
                    licenseKey = res.payload.licenseKey,
                    expiresAt = res.payload.expiresAt,
                    isVerified = true
                )
                _state.value = active
                active
            }
            is LicenseCryptoVerifier.VerifyResult.Invalid -> {
                AppLogger.w(TAG, "Token không hợp lệ: ${res.reason}")
                val freeState = LicenseState()
                _state.value = freeState
                freeState
            }
        }
    }

    suspend fun applySignedToken(context: Context, signedToken: String): Result<LicenseState> {
        val appCtx = context.applicationContext
        val prefs = PreferencesManager(appCtx)
        val deviceHash = DeviceIdentity.getDeviceHash(appCtx)
        val lastTrusted = prefs.lastTrustedTime.first()
        val now = System.currentTimeMillis()

        return when (
            val res = LicenseCryptoVerifier.verifyToken(
                token = signedToken,
                expectedDeviceHash = deviceHash,
                publicKeySpkiBase64 = BuildConfig.LICENSE_PUBLIC_KEY,
                nowMs = now,
                lastTrustedTimeMs = lastTrusted
            )
        ) {
            is LicenseCryptoVerifier.VerifyResult.Valid -> {
                prefs.setLicenseToken(signedToken)
                prefs.setLastTrustedTime(maxOf(now, lastTrusted, res.payload.issuedAt))
                val active = LicenseState(
                    planType = res.planType,
                    licenseKey = res.payload.licenseKey,
                    expiresAt = res.payload.expiresAt,
                    isVerified = true
                )
                _state.value = active
                AppLogger.i(TAG, "Kích hoạt bản quyền thành công: ${res.planType}")
                Result.success(active)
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

    fun refreshSilently(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshMs < REFRESH_INTERVAL_MS) return
        lastRefreshMs = now
        val appCtx = context.applicationContext
        scope.launch {
            val deviceHash = DeviceIdentity.getDeviceHash(appCtx)
            val resp = BillingApiClient.refreshLicense(deviceHash).getOrNull() ?: return@launch
            val token = resp.signedToken
            if (!token.isNullOrBlank()) {
                applySignedToken(appCtx, token)
            } else if (resp.ok && resp.planType == "FREE") {
                PreferencesManager(appCtx).setLicenseToken("")
                _state.value = LicenseState()
            }
        }
    }

    /** Hỗ trợ kiểm thử đơn vị (Unit Test). */
    internal fun setStateForTest(newState: LicenseState) {
        _state.value = newState
    }
}
