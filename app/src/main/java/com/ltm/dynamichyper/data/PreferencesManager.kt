package com.ltm.dynamichyper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "dynamic_hyper_prefs")

class PreferencesManager(private val context: Context) {

    companion object {
        val KEY_ACTIVATED = booleanPreferencesKey("is_activated")
        val KEY_TERMS_ACCEPTED = booleanPreferencesKey("terms_accepted")
        val KEY_AUTOSTART_MARKED = booleanPreferencesKey("autostart_marked")
        val KEY_IDLE_ISLAND = booleanPreferencesKey("idle_island_enabled")
        val KEY_IDLE_WIDTH = intPreferencesKey("idle_island_width")
        val KEY_DEVICE_PRESET = stringPreferencesKey("device_preset")

        // Core events
        val KEY_MEDIA_ISLAND = booleanPreferencesKey("media_island_enabled")
        val KEY_CHARGING_ISLAND = booleanPreferencesKey("charging_island_enabled")
        val KEY_CHARGING_WATTAGE = booleanPreferencesKey("charging_wattage_enabled")
        val KEY_CHARGING_TIME_TO_FULL = booleanPreferencesKey("charging_time_to_full_enabled")
        val KEY_MESSAGE_ISLAND = booleanPreferencesKey("message_island_enabled")
        val KEY_PERSISTENT_MODE = booleanPreferencesKey("persistent_mode")

        // Advanced features from Dynamic Hyper
        val KEY_SCREEN_RECORDING_ISLAND = booleanPreferencesKey("screen_recording_island")
        val KEY_VPN_ISLAND = booleanPreferencesKey("vpn_island")
        val KEY_RINGER_ISLAND = booleanPreferencesKey("ringer_island_enabled")
        val KEY_BLUETOOTH_ISLAND = booleanPreferencesKey("bluetooth_island_enabled")
        val KEY_PALETTE_COLOR = booleanPreferencesKey("palette_color_enabled")

        // Idle Island Customization & Call Island
        val KEY_IDLE_ISLAND_STYLE = stringPreferencesKey("idle_island_style")
        val KEY_IDLE_ISLAND_MODE = stringPreferencesKey("idle_island_mode") // "compact" or "widget"
        val KEY_NOTIFICATION_GRADIENT_GLOW = booleanPreferencesKey("notification_gradient_glow")
        val KEY_PERSISTENT_NOTIFICATION_ISLAND = booleanPreferencesKey("persistent_notification_island_v3")
        val KEY_CALL_ISLAND_ENABLED = booleanPreferencesKey("call_island_enabled")
        val KEY_BLOCK_FULLSCREEN_CALL = booleanPreferencesKey("block_fullscreen_call")
        val KEY_HIDE_ORIGINAL_NOTIFICATION = booleanPreferencesKey("hide_original_notification_v2")
        // Island-only-shade: ẩn thẻ cầu nối DynamicHyper khỏi Trung tâm thông báo,
        // giữ nguyên thông báo gốc của app và vẫn đẩy nội dung lên Đảo.
        val KEY_ISLAND_ONLY_SHADE = booleanPreferencesKey("island_only_shade")
        val KEY_SUPPRESS_CHAT_BUBBLE = booleanPreferencesKey("suppress_chat_bubble")
        val KEY_ISLAND_SOUND_ENABLED = booleanPreferencesKey("island_sound_enabled")
        val KEY_LAST_SEEN_CHANGELOG_VERSION = stringPreferencesKey("last_seen_changelog_version")

        // Exact Bank Information: Techcombank - Tran Minh Loc - 4444444790
        val KEY_BANK_NAME = stringPreferencesKey("bank_name")
        val KEY_BANK_ACCOUNT = stringPreferencesKey("bank_account")
        val KEY_BANK_OWNER = stringPreferencesKey("bank_owner")

        // Per-App Controls & Floating Notification Suppress (Blacklist model: an app is allowed unless explicitly disabled)
        val KEY_DISABLED_PACKAGES = androidx.datastore.preferences.core.stringSetPreferencesKey("disabled_packages")
        val KEY_DISABLED_FLOATING_PACKAGES = androidx.datastore.preferences.core.stringSetPreferencesKey("disabled_floating_packages")

        // HyperOS Notification Fixer (Whitelist model — tất cả đều có thể bật/tắt & hoàn tác; Heartbeat mặc định TẮT)
        val KEY_NOTIF_FIX_CORE_GMS = booleanPreferencesKey("notif_fix_core_gms")
        val KEY_NOTIF_FIX_HEARTBEAT = booleanPreferencesKey("notif_fix_heartbeat")
        val KEY_NOTIF_FIX_PACKAGES = androidx.datastore.preferences.core.stringSetPreferencesKey("notif_fix_packages")
        val KEY_NOTIF_FIX_LAST_APPLIED = longPreferencesKey("notif_fix_last_applied")

        // Liquid Glass 2.0 Island Options (tất cả đều bật/tắt độc lập)
        val KEY_LIQUID_NOTIFICATION_STYLE = booleanPreferencesKey("liquid_notification_style")
        val KEY_ANIMATED_IDLE_EXPAND = booleanPreferencesKey("animated_idle_expand")
        val KEY_NAV_MINIMAP_ENABLED = booleanPreferencesKey("nav_minimap_enabled")
        val KEY_NAV_ISLAND_ENABLED = booleanPreferencesKey("nav_island_enabled")
        val KEY_RIDE_ISLAND_ENABLED = booleanPreferencesKey("ride_island_enabled")
        val KEY_BANK_ISLAND_ENABLED = booleanPreferencesKey("bank_island_enabled")
        val KEY_MASK_BANK_BALANCE = booleanPreferencesKey("mask_bank_balance")
        val KEY_TORCH_ISLAND_ENABLED = booleanPreferencesKey("torch_island_enabled")
        val KEY_BATTERY_GUARD_ENABLED = booleanPreferencesKey("battery_guard_enabled")

        // Thông báo một lần cho người dùng bị mất PRO sau bản vá bảo mật
        val KEY_SECURITY_REGRANT_NOTICE_SHOWN = booleanPreferencesKey("security_pro_regrant_notice_shown")

        // DynamicHyper PRO Billing & Ed25519 Signed License
        val KEY_LICENSE_TOKEN = stringPreferencesKey("license_signed_token")
        val KEY_LAST_TRUSTED_TIME = longPreferencesKey("license_last_trusted_time")

        // Đảo Chờ Tùy Chỉnh (Icon / Ảnh + Tên riêng + Màu nhấn)
        val KEY_CUSTOM_IDLE_TEXT = stringPreferencesKey("custom_idle_text")
        val KEY_CUSTOM_IDLE_ICON_KEY = stringPreferencesKey("custom_idle_icon_key")
        val KEY_CUSTOM_IDLE_ACCENT = stringPreferencesKey("custom_idle_accent")
    }

    val disabledPackages: Flow<Set<String>> = context.dataStore.data.map { it[KEY_DISABLED_PACKAGES] ?: emptySet() }
    val disabledFloatingPackages: Flow<Set<String>> = context.dataStore.data.map { it[KEY_DISABLED_FLOATING_PACKAGES] ?: emptySet() }

    val isNotifFixCoreGmsEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_NOTIF_FIX_CORE_GMS] ?: false }
    val isNotifFixHeartbeatEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_NOTIF_FIX_HEARTBEAT] ?: false }
    val notifFixPackages: Flow<Set<String>> = context.dataStore.data.map { it[KEY_NOTIF_FIX_PACKAGES] ?: emptySet() }
    val notifFixLastApplied: Flow<Long> = context.dataStore.data.map { it[KEY_NOTIF_FIX_LAST_APPLIED] ?: 0L }
    val customIdleText: Flow<String> = context.dataStore.data.map { it[KEY_CUSTOM_IDLE_TEXT] ?: "Dynamic" }
    val customIdleIconKey: Flow<String> = context.dataStore.data.map { it[KEY_CUSTOM_IDLE_ICON_KEY] ?: "sparkle" }
    val customIdleAccent: Flow<String> = context.dataStore.data.map { it[KEY_CUSTOM_IDLE_ACCENT] ?: "#38BDF8" }

    val isLiquidNotificationStyle: Flow<Boolean> = context.dataStore.data.map { it[KEY_LIQUID_NOTIFICATION_STYLE] ?: true }
    val isAnimatedIdleExpandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_ANIMATED_IDLE_EXPAND] ?: true }
    val isNavMiniMapEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_NAV_MINIMAP_ENABLED] ?: true }
    val isNavIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_NAV_ISLAND_ENABLED] ?: true }
    val isRideIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_RIDE_ISLAND_ENABLED] ?: true }
    val isBankIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_BANK_ISLAND_ENABLED] ?: true }
    val isMaskBankBalance: Flow<Boolean> = context.dataStore.data.map { it[KEY_MASK_BANK_BALANCE] ?: true }
    val isTorchIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_TORCH_ISLAND_ENABLED] ?: true }
    val isBatteryGuardEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_BATTERY_GUARD_ENABLED] ?: true }
    val isSecurityRegrantNoticeShown: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_SECURITY_REGRANT_NOTICE_SHOWN] ?: false }

    val licenseToken: Flow<String> = context.dataStore.data.map { it[KEY_LICENSE_TOKEN] ?: "" }
    val lastTrustedTime: Flow<Long> = context.dataStore.data.map { it[KEY_LAST_TRUSTED_TIME] ?: 0L }

    suspend fun setLicenseToken(token: String) {
        context.dataStore.edit { it[KEY_LICENSE_TOKEN] = token }
    }

    suspend fun setLastTrustedTime(epochMs: Long) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_LAST_TRUSTED_TIME] ?: 0L
            if (epochMs > current) prefs[KEY_LAST_TRUSTED_TIME] = epochMs
        }
    }

    suspend fun setLiquidNotificationStyle(enabled: Boolean) {
        context.dataStore.edit { it[KEY_LIQUID_NOTIFICATION_STYLE] = enabled }
    }

    suspend fun setAnimatedIdleExpandEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ANIMATED_IDLE_EXPAND] = enabled }
    }

    suspend fun setNavMiniMapEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NAV_MINIMAP_ENABLED] = enabled }
    }

    suspend fun setRideIslandEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_RIDE_ISLAND_ENABLED] = enabled }
    }

    suspend fun setBankIslandEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_BANK_ISLAND_ENABLED] = enabled }
    }

    suspend fun setMaskBankBalance(enabled: Boolean) {
        context.dataStore.edit { it[KEY_MASK_BANK_BALANCE] = enabled }
    }

    suspend fun setTorchIslandEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_TORCH_ISLAND_ENABLED] = enabled }
    }

    suspend fun setBatteryGuardEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_BATTERY_GUARD_ENABLED] = enabled }
    }

    suspend fun setNavIslandEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NAV_ISLAND_ENABLED] = enabled }
    }

    suspend fun setSecurityRegrantNoticeShown(shown: Boolean) {
        context.dataStore.edit { it[KEY_SECURITY_REGRANT_NOTICE_SHOWN] = shown }
    }

    suspend fun setNotifFixCoreGmsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NOTIF_FIX_CORE_GMS] = enabled }
    }

    suspend fun setNotifFixHeartbeatEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_NOTIF_FIX_HEARTBEAT] = enabled }
    }

    suspend fun setAppNotifFixed(packageName: String, fixed: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_NOTIF_FIX_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (fixed) current.add(packageName) else current.remove(packageName)
            prefs[KEY_NOTIF_FIX_PACKAGES] = current
        }
    }

    suspend fun addNotifFixPackages(packages: Collection<String>) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_NOTIF_FIX_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            current.addAll(packages)
            prefs[KEY_NOTIF_FIX_PACKAGES] = current
        }
    }

    suspend fun clearNotifFixPackages() {
        context.dataStore.edit { prefs ->
            prefs[KEY_NOTIF_FIX_PACKAGES] = emptySet()
        }
    }

    suspend fun setNotifFixLastApplied(timestampMs: Long) {
        context.dataStore.edit { it[KEY_NOTIF_FIX_LAST_APPLIED] = timestampMs }
    }

    suspend fun setAppAllowed(packageName: String, allowed: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_DISABLED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (allowed) {
                current.remove(packageName)
            } else {
                current.add(packageName)
            }
            prefs[KEY_DISABLED_PACKAGES] = current
        }
    }

    suspend fun setAppFloatingDisabled(packageName: String, disabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_DISABLED_FLOATING_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (disabled) current.add(packageName) else current.remove(packageName)
            prefs[KEY_DISABLED_FLOATING_PACKAGES] = current
        }
    }

    fun isPackageAllowed(packageName: String, disabledSet: Set<String>): Boolean {
        // App được phép hiển thị nếu KHÔNG nằm trong danh sách bị tắt
        return !disabledSet.contains(packageName)
    }

    val isActivated: Flow<Boolean> = context.dataStore.data.map { it[KEY_ACTIVATED] ?: false }
    val isTermsAccepted: Flow<Boolean> = context.dataStore.data.map { it[KEY_TERMS_ACCEPTED] ?: false }
    val isAutoStartMarked: Flow<Boolean> = context.dataStore.data.map { it[KEY_AUTOSTART_MARKED] ?: false }
    val isIdleIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_IDLE_ISLAND] ?: true }
    val idleIslandWidth: Flow<Int> = context.dataStore.data.map { it[KEY_IDLE_WIDTH] ?: 6 }
    val devicePreset: Flow<String> = context.dataStore.data.map { it[KEY_DEVICE_PRESET] ?: "redmi_k" }

    val isMediaIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_MEDIA_ISLAND] ?: true }
    val isChargingIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_CHARGING_ISLAND] ?: true }
    val isChargingWattageEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_CHARGING_WATTAGE] ?: true }
    val isChargingTimeToFullEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_CHARGING_TIME_TO_FULL] ?: true }
    val isMessageIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_MESSAGE_ISLAND] ?: true }
    val isPersistentMode: Flow<Boolean> = context.dataStore.data.map { it[KEY_PERSISTENT_MODE] ?: true }

    // Advanced features
    val isScreenRecordingIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_SCREEN_RECORDING_ISLAND] ?: true }
    val isVpnIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_VPN_ISLAND] ?: true }
    val isRingerIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_RINGER_ISLAND] ?: true }
    val isBluetoothIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_BLUETOOTH_ISLAND] ?: true }
    val isPaletteColorEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_PALETTE_COLOR] ?: true }

    // Idle Island Customization & Call Island
    val idleIslandStyle: Flow<String> = context.dataStore.data.map { it[KEY_IDLE_ISLAND_STYLE] ?: "minimal" }
    val idleIslandMode: Flow<String> = context.dataStore.data.map { it[KEY_IDLE_ISLAND_MODE] ?: "compact" }
    val isNotificationGradientGlow: Flow<Boolean> = context.dataStore.data.map { it[KEY_NOTIFICATION_GRADIENT_GLOW] ?: true }
    val isPersistentNotificationIsland: Flow<Boolean> = context.dataStore.data.map { it[KEY_PERSISTENT_NOTIFICATION_ISLAND] ?: true }
    val isCallIslandEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_CALL_ISLAND_ENABLED] ?: true }
    val isBlockFullscreenCall: Flow<Boolean> = context.dataStore.data.map { it[KEY_BLOCK_FULLSCREEN_CALL] ?: true }
    val isHideOriginalNotification: Flow<Boolean> = context.dataStore.data.map { it[KEY_HIDE_ORIGINAL_NOTIFICATION] ?: true }
    // Mặc định BẬT: thông báo app hiện trên cả Trung tâm thông báo và Đảo,
    // còn thẻ riêng của DynamicHyper bị ẩn khỏi Trung tâm thông báo.
    val isIslandOnlyShade: Flow<Boolean> = context.dataStore.data.map { it[KEY_ISLAND_ONLY_SHADE] ?: true }
    val isSuppressChatBubble: Flow<Boolean> = context.dataStore.data.map { it[KEY_SUPPRESS_CHAT_BUBBLE] ?: true }
    val isIslandSoundEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_ISLAND_SOUND_ENABLED] ?: true }
    val lastSeenChangelogVersion: Flow<String> = context.dataStore.data.map { it[KEY_LAST_SEEN_CHANGELOG_VERSION] ?: "" }

    suspend fun setHideOriginalNotification(enabled: Boolean) {
        context.dataStore.edit { it[KEY_HIDE_ORIGINAL_NOTIFICATION] = enabled }
    }

    suspend fun setIslandOnlyShade(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ISLAND_ONLY_SHADE] = enabled }
    }

    suspend fun setSuppressChatBubble(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SUPPRESS_CHAT_BUBBLE] = enabled }
    }

    suspend fun setIslandSoundEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_ISLAND_SOUND_ENABLED] = enabled }
    }

    // Aliases
    val isMusicEnabled: Flow<Boolean> get() = isMediaIslandEnabled
    val isChatEnabled: Flow<Boolean> get() = isMessageIslandEnabled
    val isChargingEnabled: Flow<Boolean> get() = isChargingIslandEnabled

    // Bank Information Defaults
    val bankName: Flow<String> = context.dataStore.data.map { it[KEY_BANK_NAME] ?: "Techcombank" }
    val bankAccount: Flow<String> = context.dataStore.data.map { it[KEY_BANK_ACCOUNT] ?: "4444444790" }
    val bankOwner: Flow<String> = context.dataStore.data.map { it[KEY_BANK_OWNER] ?: "Tran Minh Loc" }

    suspend fun setTermsAccepted(value: Boolean) {
        context.dataStore.edit { it[KEY_TERMS_ACCEPTED] = value }
    }

    suspend fun setAutoStartMarked(value: Boolean) {
        context.dataStore.edit { it[KEY_AUTOSTART_MARKED] = value }
    }

    suspend fun setActivated(value: Boolean) {
        context.dataStore.edit { it[KEY_ACTIVATED] = value }
    }

    suspend fun setIdleIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_IDLE_ISLAND] = value }
    }

    suspend fun setIdleIslandWidth(width: Int) {
        context.dataStore.edit { it[KEY_IDLE_WIDTH] = width }
    }

    suspend fun setDevicePreset(preset: String) {
        context.dataStore.edit { it[KEY_DEVICE_PRESET] = preset }
    }

    suspend fun setMediaIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_MEDIA_ISLAND] = value }
    }

    suspend fun setMusicEnabled(value: Boolean) = setMediaIslandEnabled(value)

    suspend fun setChargingIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_CHARGING_ISLAND] = value }
    }

    suspend fun setChargingWattageEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_CHARGING_WATTAGE] = value }
    }

    suspend fun setChargingTimeToFullEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_CHARGING_TIME_TO_FULL] = value }
    }

    suspend fun setChargingEnabled(value: Boolean) = setChargingIslandEnabled(value)

    suspend fun setMessageIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_MESSAGE_ISLAND] = value }
    }

    suspend fun setChatEnabled(value: Boolean) = setMessageIslandEnabled(value)

    suspend fun setPersistentMode(value: Boolean) {
        context.dataStore.edit { it[KEY_PERSISTENT_MODE] = value }
    }

    suspend fun setScreenRecordingIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_SCREEN_RECORDING_ISLAND] = value }
    }

    suspend fun setVpnIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_VPN_ISLAND] = value }
    }

    suspend fun setRingerIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_RINGER_ISLAND] = value }
    }

    suspend fun setBluetoothIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_BLUETOOTH_ISLAND] = value }
    }

    suspend fun setPaletteColorEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_PALETTE_COLOR] = value }
    }

    suspend fun setIdleIslandStyle(style: String) {
        context.dataStore.edit { it[KEY_IDLE_ISLAND_STYLE] = style }
    }

    suspend fun setIdleIslandMode(mode: String) {
        context.dataStore.edit { it[KEY_IDLE_ISLAND_MODE] = mode }
    }

    suspend fun setNotificationGradientGlow(value: Boolean) {
        context.dataStore.edit { it[KEY_NOTIFICATION_GRADIENT_GLOW] = value }
    }

    suspend fun setPersistentNotificationIsland(value: Boolean) {
        context.dataStore.edit { it[KEY_PERSISTENT_NOTIFICATION_ISLAND] = value }
    }

    suspend fun setCallIslandEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_CALL_ISLAND_ENABLED] = value }
    }

    suspend fun setBlockFullscreenCall(value: Boolean) {
        context.dataStore.edit { it[KEY_BLOCK_FULLSCREEN_CALL] = value }
    }

    suspend fun setLastSeenChangelogVersion(version: String) {
        context.dataStore.edit { it[KEY_LAST_SEEN_CHANGELOG_VERSION] = version }
    }

    suspend fun setCustomIdleConfig(text: String, iconKey: String, accentHex: String) {
        val cleanText = text.trim().take(12).ifEmpty { "Dynamic" }
        context.dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_IDLE_TEXT] = cleanText
            prefs[KEY_CUSTOM_IDLE_ICON_KEY] = iconKey
            prefs[KEY_CUSTOM_IDLE_ACCENT] = accentHex
        }
        context.applicationContext.getSharedPreferences("dh_custom_idle", Context.MODE_PRIVATE)
            .edit()
            .putString("text", cleanText)
            .putString("icon", iconKey)
            .putString("accent", accentHex)
            .apply()
    }
}
