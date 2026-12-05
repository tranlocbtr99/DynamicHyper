package com.ltm.dynamichyper.service

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.IslandProbe
import com.ltm.dynamichyper.core.ListenerWatchdog
import com.ltm.dynamichyper.core.NativeIslandTracker
import com.ltm.dynamichyper.core.RemoteViewsExtractor
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.islands.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * DynamicNotificationService - Dịch vụ lắng nghe thông báo lõi của Dynamic Hyper.
 * Phân loại thông báo (Cuộc gọi, Quay màn hình, Dẫn đường, Tin nhắn, Nhạc, Chuông/Rung, Tai nghe Bluetooth),
 * điều phối Đảo Chờ 24/7 trên cả Màn hình khóa & Màn hình chính, và tự động dọn dẹp khi người dùng xem hoặc xóa thông báo.
 */
class DynamicNotificationService : NotificationListenerService() {

    private val TAG = "DynamicHyper_Service"
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: PreferencesManager
    private lateinit var idleIslandManager: IdleIslandManager
    private lateinit var vpnIslandManager: VpnIslandManager
    private lateinit var chargingIslandManager: ChargingIslandManager
    private lateinit var ringerIslandManager: RingerIslandManager
    private lateinit var bluetoothIslandManager: BluetoothIslandManager
    private lateinit var callIslandManager: CallIslandManager
    private lateinit var mediaIslandManager: MediaIslandManager
    private lateinit var torchIslandManager: TorchIslandManager

    private val activeDynamicIslands = ConcurrentHashMap<String, Int>()
    private val keyToIslandId = ConcurrentHashMap<String, Int>()
    private val islandIdToSenderKey = ConcurrentHashMap<Int, String>()
    private val expandingNotificationKeys = ConcurrentHashMap.newKeySet<String>()
    private val messageHistoryByIslandId = ConcurrentHashMap<Int, java.util.ArrayDeque<String>>()
    private val messageHistoryUpdatedAt = ConcurrentHashMap<Int, Long>()
    private val lastClearedAtByIslandId = ConcurrentHashMap<Int, Long>()
    private val activeDismissJobs = ConcurrentHashMap<String, Job>()
    private val pendingOriginalCancelJobs = ConcurrentHashMap<String, Job>()
    private val lastNotificationContent = ConcurrentHashMap<String, String>()
    private val lastContentPerSender = ConcurrentHashMap<String, String>()
    private val lastSenderTimestamp = ConcurrentHashMap<String, Long>()
    private val lastPostedTimestamp = ConcurrentHashMap<String, Long>()
    // Key đang áp lại chính sách hiển thị (islandOnlyShade/hideOriginal): bỏ qua dedupe, không bung nổi lại.
    private val policyReapplyKeys = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val intentionallyRemovedKeys = ConcurrentHashMap<String, Long>()
    private val activeNativeMediaKeys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var activeRideKey: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    idleIslandManager.onScreenLockStateChanged(action)
                    reconcileActiveIslandsAndRestoreIdle(forceReassert = false)
                }
            }
        }
    }

    private val islandClickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                IslandTapActivity.ACTION_ISLAND_CLICKED -> {
                    val sbnKey = intent.getStringExtra(IslandTapActivity.EXTRA_SBN_KEY)
                    val islandId = intent.getIntExtra(IslandTapActivity.EXTRA_ISLAND_ID, -1)
                    val isPersistentInteractive = intent.getBooleanExtra(IslandTapActivity.EXTRA_IS_MEDIA, false)
                    if (isPersistentInteractive) {
                        Log.d(TAG, "Người dùng chạm mở trình phát nhạc/video/báo thức -> giữ đảo (key=$sbnKey)")
                        return
                    }
                    Log.i(TAG, "Người dùng đã nhấn xem thông báo trên Đảo (key=$sbnKey, id=$islandId) -> Dọn đảo & khôi phục Đảo Chờ")
                    dismissIslandAndCancelOriginals(sbnKey = sbnKey, islandId = islandId, cancelOwnIsland = true)
                }
                ACTION_ISLAND_DISMISSED -> {
                    val sbnKey = intent.getStringExtra(IslandTapActivity.EXTRA_SBN_KEY)
                    val islandId = intent.getIntExtra(IslandTapActivity.EXTRA_ISLAND_ID, -1)
                    val cancelOwn = intent.getBooleanExtra(EXTRA_CANCEL_OWN_ISLAND, true)
                    Log.i(TAG, "Người dùng xóa trên Đảo (cancelOwn=$cancelOwn, key=$sbnKey, id=$islandId) -> Xóa luôn thông báo gốc & khôi phục Đảo Chờ")
                    dismissIslandAndCancelOriginals(sbnKey = sbnKey, islandId = islandId, cancelOwnIsland = cancelOwn)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "DynamicNotificationService onCreate")
        prefs = PreferencesManager(this)
        FocusProtocolHelper.setupChannel(this)
        idleIslandManager = IdleIslandManager(this, serviceScope, prefs)
        vpnIslandManager = VpnIslandManager(this)
        chargingIslandManager = ChargingIslandManager(this, serviceScope, prefs)
        ringerIslandManager = RingerIslandManager(this, serviceScope, prefs)
        bluetoothIslandManager = BluetoothIslandManager(this, serviceScope, prefs)
        callIslandManager = CallIslandManager(this, serviceScope, prefs)
        mediaIslandManager = MediaIslandManager(this, serviceScope, prefs)
        torchIslandManager = TorchIslandManager(this, serviceScope, prefs)

        // Mọi tính năng Đảo đều chạy/ngừng thật sự theo công tắc + trạng thái PRO.
        bindIslandLifecycle(prefs.isChargingIslandEnabled, requiresPro = false,
            onStart = { chargingIslandManager.startListening() },
            onStop = { chargingIslandManager.stopListening() })
        bindIslandLifecycle(prefs.isRingerIslandEnabled, requiresPro = false,
            onStart = { ringerIslandManager.startListening() },
            onStop = { ringerIslandManager.stopListening() })
        bindIslandLifecycle(prefs.isBluetoothIslandEnabled, requiresPro = true,
            onStart = { bluetoothIslandManager.startListening() },
            onStop = { bluetoothIslandManager.stopListening() })
        bindIslandLifecycle(prefs.isMediaIslandEnabled, requiresPro = false,
            onStart = { mediaIslandManager.startListening() },
            onStop = { mediaIslandManager.stopListening() })
        bindIslandLifecycle(prefs.isTorchIslandEnabled, requiresPro = false,
            onStart = { torchIslandManager.startListening() },
            onStop = { torchIslandManager.stopListening() })
        bindIslandLifecycle(prefs.isVpnIslandEnabled, requiresPro = true,
            onStart = { vpnIslandManager.startListening() },
            onStop = { vpnIslandManager.stopListening() })
        // Các Đảo chỉ xuất hiện khi có sự kiện: khi tắt công tắc hoặc mất PRO thì ẩn ngay.
        bindIslandLifecycle(prefs.isCallIslandEnabled, requiresPro = true,
            onStart = {},
            onStop = { callIslandManager.hideCallIsland() })
        bindIslandLifecycle(prefs.isScreenRecordingIslandEnabled, requiresPro = true,
            onStart = {},
            onStop = { ScreenRecordingIslandManager.hideRecordingIsland(this) })
        bindIslandLifecycle(prefs.isRideIslandEnabled, requiresPro = false,
            onStart = {},
            onStop = { RideIslandManager.hideRideIsland(this) })
        bindIslandLifecycle(prefs.isBankIslandEnabled, requiresPro = true,
            onStart = {},
            onStop = { BankIslandManager.hideBankIsland(this) })

        serviceScope.launch {
            prefs.isMessageIslandEnabled.collect { enabled ->
                if (!enabled) clearDynamicMessageIslands()
            }
        }

        serviceScope.launch {
            prefs.isNavIslandEnabled.collect { enabled ->
                if (!enabled) {
                    NavigationIslandManager.hideNavIsland(this@DynamicNotificationService)
                    IdleIslandManager.setBlockerStatic("nav", false)
                }
            }
        }

        // Nếu PRO hết hạn/bị thu hồi trong lúc đang chạy: trả appops full-screen call về mặc định.
        serviceScope.launch {
            var wasPro = com.ltm.dynamichyper.billing.LicenseManager.isProActive
            com.ltm.dynamichyper.billing.LicenseManager.state.collect {
                val nowPro = com.ltm.dynamichyper.billing.LicenseManager.isProActive
                if (wasPro && !nowPro) {
                    withContext(Dispatchers.IO) {
                        try { ShizukuEngine.blockAllFullScreenCalls(false) } catch (_: Throwable) {}
                    }
                }
                wasPro = nowPro
            }
        }

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        registerReceiver(screenReceiver, screenFilter)

        val islandActionFilter = IntentFilter().apply {
            addAction(IslandTapActivity.ACTION_ISLAND_CLICKED)
            addAction(ACTION_ISLAND_DISMISSED)
        }
        // Khi đổi "Chỉ hiện thông báo gốc"/"Ẩn thông báo gốc bị trùng" (hoặc PRO): áp lại cho thông báo đang hiện.
        serviceScope.launch {
            var first = true
            combine(
                prefs.isIslandOnlyShade,
                prefs.isHideOriginalNotification,
                com.ltm.dynamichyper.billing.LicenseManager.state
            ) { onlyShade, hideOriginal, _ ->
                val effectiveOnlyShade = onlyShade && com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                    com.ltm.dynamichyper.billing.ProFeature.ISLAND_ONLY_SHADE
                )
                Pair(effectiveOnlyShade, hideOriginal)
            }.distinctUntilChanged().collect {
                if (first) { first = false; return@collect }
                reapplyMessageNotificationPolicy()
            }
        }

        ContextCompat.registerReceiver(
            this,
            islandClickReceiver,
            islandActionFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    /**
     * Bật/tắt thật sự một tính năng Đảo: theo dõi công tắc và trạng thái PRO,
     * gọi onStart/onStop tương ứng (đăng ký/hủy receiver, callback, ẩn đảo).
     */
    private fun bindIslandLifecycle(
        enabledFlow: Flow<Boolean>,
        requiresPro: Boolean,
        onStart: () -> Unit,
        onStop: () -> Unit
    ) {
        serviceScope.launch {
            combine(
                enabledFlow,
                com.ltm.dynamichyper.billing.LicenseManager.state
            ) { enabled, _ ->
                enabled && (!requiresPro || com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                    com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
                ))
            }.distinctUntilChanged().collect { shouldRun ->
                if (shouldRun) onStart() else onStop()
            }
        }
    }

    /** Áp lại chính sách hiển thị (gốc/cầu nối) cho các thông báo app đang được theo dõi. */
    private fun reapplyMessageNotificationPolicy() {
        val trackedKeys = activeDynamicIslands.keys.toSet()
        if (trackedKeys.isEmpty()) return
        val current = try { activeNotifications } catch (_: Throwable) { null } ?: return
        for (sbn in current) {
            if (sbn.key !in trackedKeys) continue
            if (sbn.packageName == packageName) continue
            policyReapplyKeys.add(sbn.key)
            lastNotificationContent.remove(sbn.key)
            val normalizedTitle = normalizeConversationKey(
                sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            )
            lastContentPerSender.remove("${sbn.packageName}|$normalizedTitle")
            try { onNotificationPosted(sbn) } catch (e: Exception) { Log.w(TAG, "reapply policy: ${e.message}") }
        }
    }

    /** Ẩn toàn bộ Đảo tin nhắn của app, KHÔNG xóa thông báo gốc của người dùng. */
    private fun clearDynamicMessageIslands() {
        val nm = NotificationManagerCompat.from(this)
        val islandIds = activeDynamicIslands.values.toSet()
        for (id in islandIds) {
            IslandProbe.cancelTrack(id)
            ShizukuEngine.clearPostedActiveId(id)
            try { nm.cancel(id) } catch (_: Throwable) {}
        }
        activeDynamicIslands.clear()
        keyToIslandId.clear()
        islandIdToSenderKey.clear()
        expandingNotificationKeys.clear()
        activeDismissJobs.values.forEach { it.cancel() }
        activeDismissJobs.clear()
        pendingOriginalCancelJobs.values.forEach { it.cancel() }
        pendingOriginalCancelJobs.clear()
        lastNotificationContent.clear()
        lastContentPerSender.clear()
        lastPostedTimestamp.clear()
        idleIslandManager.onEventCountChanged(0)
        idleIslandManager.reassert(force = true)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "NotificationListener Connected successfully")
        ListenerWatchdog.isListenerConnected = true
        ListenerWatchdog.start(this, serviceScope)
        // Làm nóng XMSF ngay khi listener sống để lần gửi đảo đầu tiên không bị trễ.
        serviceScope.launch {
            ShizukuEngine.prewarmXmsfBypass(applicationContext)
        }
        // Dọn sạch các thẻ thông báo mồ côi (id >= 20000) còn sót từ phiên trước khi app bị kill/cập nhật
        cleanupOrphanOwnNotifications()
        idleIslandManager.isShowing = false
        IdleIslandManager.resetCache()
        idleIslandManager.reassert(force = true)
    }

    private fun cleanupOrphanOwnNotifications() {
        try {
            expandingNotificationKeys.clear()
            val trackedIds = activeDynamicIslands.values.toSet()
            val ownNotifs = activeNotifications?.filter { it.packageName == packageName && it.id >= 20000 } ?: emptyList()
            val nm = NotificationManagerCompat.from(this)
            for (n in ownNotifs) {
                if (n.id !in trackedIds) {
                    IslandProbe.cancelTrack(n.id)
                    ShizukuEngine.clearPostedActiveId(n.id)
                    try { nm.cancel(n.id) } catch (_: Throwable) {}
                }
            }
            idleIslandManager.onEventCountChanged(0)
        } catch (_: Throwable) {}
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "NotificationListener Disconnected!")
        ListenerWatchdog.isListenerConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        AppLogger.d(TAG, "Bắt thông báo từ gói: ${sbn.packageName} (id=${sbn.id})")

        // Xử lý trình phát nhạc (EXTRA_MEDIA_SESSION):
        // Nếu người dùng bật "Trình Phát Nhạc Động" -> chạy Đảo Đĩa Quay + Sóng Âm của Dynamic Hyper;
        // Nếu tắt -> nhường chỗ cho Đảo Nhạc mặc định của hệ thống Xiaomi.
        val hasNativeMediaSession = sbn.notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
        if (hasNativeMediaSession) {
            serviceScope.launch {
                if (prefs.isMediaIslandEnabled.first()) {
                    mediaIslandManager.handleMediaNotification(sbn)
                } else {
                    activeNativeMediaKeys.add(sbn.key)
                    IdleIslandManager.setBlockerStatic("native_media", true)
                }
            }
            return
        }

        val focusParam = sbn.notification.extras?.getString("miui.focus.param")
        if (focusParam != null) {
            val yieldMs = NativeIslandTracker.calculateYieldMs(
                hasFocusParam = true,
                focusParam = focusParam,
                isMediaPlayer = false
            )
            if (yieldMs != null) {
                NativeIslandTracker.note(sbn.key, yieldMs)
                IdleIslandManager.setBlockerStatic("native", true)
            }
            return
        }

        if (NavigationIslandManager.isNavNotification(sbn)) {
            serviceScope.launch {
                if (prefs.isNavIslandEnabled.first()) {
                    val title = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
                    val content = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
                    IdleIslandManager.setBlockerStatic("nav", true)
                    NavigationIslandManager.showNavIsland(this@DynamicNotificationService, title, content, sbn)
                } else {
                    IdleIslandManager.setBlockerStatic("nav", false)
                }
            }
            return
        }

        if (CallIslandManager.isCallNotification(sbn)) {
            Log.i(TAG, "Incoming call detected from ${sbn.packageName}")
            serviceScope.launch {
                if (prefs.isCallIslandEnabled.first() && com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                        com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
                    )
                ) {
                    mediaIslandManager.pauseTemporarilyForNotification(15000L)
                    IdleIslandManager.setBlockerStatic("call", true)
                    callIslandManager.handleCallNotification(sbn)
                }
            }
            return
        }

        if (ScreenRecordingIslandManager.isScreenRecordingNotification(sbn)) {
            serviceScope.launch {
                if (prefs.isScreenRecordingIslandEnabled.first() && com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                        com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
                    )
                ) {
                    IdleIslandManager.setBlockerStatic("record", true)
                    ScreenRecordingIslandManager.showRecordingIsland(this@DynamicNotificationService, sbn)
                }
            }
            return
        }

        serviceScope.launch {
            handleIncomingNotification(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        handleNotificationRemoved(sbn, -1)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        handleNotificationRemoved(sbn, reason)
    }

    private fun handleNotificationRemoved(sbn: StatusBarNotification?, reason: Int) {
        sbn ?: return

        if (sbn.packageName == packageName) {
            when (sbn.id) {
                IdleIslandManager.IDLE_ISLAND_ID -> {
                    idleIslandManager.isShowing = false
                    IdleIslandManager.resetCache()
                    serviceScope.launch {
                        if (prefs.isPersistentMode.first()) {
                            Log.i(TAG, "Idle Island (9999) was removed. Auto-restoring immediately...")
                            delay(150L)
                            idleIslandManager.reassert(force = true)
                        }
                    }
                }
                CallIslandManager.CALL_ISLAND_ID -> {
                    serviceScope.launch {
                        delay(150L)
                        idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
                    }
                }
                MediaIslandManager.MEDIA_ISLAND_ID -> {
                    IdleIslandManager.setBlockerStatic("media", false)
                }
                ChargingIslandManager.CHARGING_NOTIFICATION_ID,
                RingerIslandManager.RINGER_NOTIFICATION_ID,
                BluetoothIslandManager.BLUETOOTH_NOTIFICATION_ID,
                ScreenRecordingIslandManager.RECORDING_NOTIFICATION_ID,
                VpnIslandManager.VPN_NOTIFICATION_ID,
                NavigationIslandManager.NAV_ISLAND_ID,
                DebuggingIslandManager.DEBUGGING_ISLAND_ID -> {
                    serviceScope.launch {
                        delay(150L)
                        idleIslandManager.reassert(force = true)
                    }
                }
                else -> {
                    val isUserAction = (reason == REASON_CANCEL || reason == REASON_CANCEL_ALL || reason == REASON_CLICK)
                    val isAppSelfCancel = (reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL)
                    if (isUserAction) {
                        Log.i(TAG, "Người dùng chạm/gạt xóa thẻ Đảo (id=${sbn.id}, reason=$reason) -> Xóa thông báo gốc & ghi mốc đã đọc")
                        dismissIslandAndCancelOriginals(sbnKey = null, islandId = sbn.id, cancelOwnIsland = false)
                    } else if (isAppSelfCancel) {
                        // Chính app tự thu gọn Focus Island sau 5.5s -> chỉ dọn blocker, GIỮ NGUYÊN messageHistoryByIslandId
                        val matchingKeys = activeDynamicIslands.entries.filter { it.value == sbn.id }.map { it.key }
                        for (k in matchingKeys) {
                            expandingNotificationKeys.remove(k)
                            activeDismissJobs.remove(k)?.cancel()
                        }
                        idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
                    } else {
                        val matchingKeys = activeDynamicIslands.entries.filter { it.value == sbn.id }.map { it.key }
                        if (matchingKeys.isNotEmpty()) {
                            for (k in matchingKeys) {
                                activeDynamicIslands.remove(k)
                                expandingNotificationKeys.remove(k)
                                activeDismissJobs.remove(k)?.cancel()
                                lastNotificationContent.remove(k)
                                intentionallyRemovedKeys.remove(k)
                            }
                            idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
                        }
                    }
                }
            }
            return
        }

        if (mediaIslandManager.isActiveKey(sbn.key)) {
            mediaIslandManager.onMediaNotificationRemoved(sbn.key)
        }

        if (activeNativeMediaKeys.remove(sbn.key)) {
            IdleIslandManager.setBlockerStatic("native_media", activeNativeMediaKeys.isNotEmpty())
        }

        if (NativeIslandTracker.remove(sbn.key)) {
            IdleIslandManager.setBlockerStatic("native", NativeIslandTracker.hasFresh())
        }

        if (NavigationIslandManager.isNavNotification(sbn)) {
            IdleIslandManager.setBlockerStatic("nav", false)
            NavigationIslandManager.hideNavIsland(this)
        }

        if (sbn.key == activeRideKey) {
            activeRideKey = null
            IdleIslandManager.setBlockerStatic("ride", false)
            RideIslandManager.hideRideIsland(this)
        }

        if (sbn.key == callIslandManager.getCurrentCallKey()) {
            callIslandManager.hideCallIsland()
            IdleIslandManager.setBlockerStatic("call", false)
        }

        if (ScreenRecordingIslandManager.isScreenRecordingNotification(sbn)) {
            IdleIslandManager.setBlockerStatic("record", false)
            ScreenRecordingIslandManager.hideRecordingIsland(this)
        }

        // QUAN TRỌNG: Không dùng `.remove(sbn.key)` tại đây!
        // Khi Messenger/Zalo bắn thông báo liên hoàn (x2, x4 trong 1 giây) và `isHideOriginalNotification == true`,
        // hệ thống có thể gọi `onNotificationRemoved` nhiều lần cho cùng một `sbn.key`.
        // Nếu xóa khỏi `intentionallyRemovedKeys` ngay lần đầu, lần gọi thứ 2 và hàm `reconcileActiveIslandsAndRestoreIdle`
        // sẽ thấy `intentionallyRemovedKeys[sbn.key] == null` và TỰ TAY HỦY MẤT ĐẢO MESSENGER vừa tạo!
        if (intentionallyRemovedKeys.containsKey(sbn.key)) {
            return
        }

        val activeId = activeDynamicIslands.remove(sbn.key)
        val trackedId = keyToIslandId.remove(sbn.key)
        val dynamicIslandId = activeId ?: trackedId
        expandingNotificationKeys.remove(sbn.key)
        lastNotificationContent.remove(sbn.key)
        if (dynamicIslandId != null) {
            activeDismissJobs.remove(sbn.key)?.cancel()
            // Khi app gốc (VD: Messenger/Zalo) xóa thông báo do người dùng ĐÃ ĐỌC tin:
            // xóa sạch lịch sử cũ và ghi mốc lastClearedAt để tin mới sau này chỉ hiện tin CHƯA ĐỌC.
            val stillReferenced = activeDynamicIslands.values.any { it == dynamicIslandId }
            if (!stillReferenced) {
                messageHistoryByIslandId.remove(dynamicIslandId)
                messageHistoryUpdatedAt.remove(dynamicIslandId)
                lastClearedAtByIslandId[dynamicIslandId] = System.currentTimeMillis()
                islandIdToSenderKey.remove(dynamicIslandId)?.let { sk ->
                    lastContentPerSender.remove(sk)
                    lastSenderTimestamp.remove(sk)
                }
                IslandProbe.cancelTrack(dynamicIslandId)
                ShizukuEngine.clearPostedActiveId(dynamicIslandId)
                try {
                    NotificationManagerCompat.from(this).cancel(dynamicIslandId)
                } catch (_: Exception) {}
            }
            idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
        }

        serviceScope.launch {
            delay(200L)
            reconcileActiveIslandsAndRestoreIdle()
        }
    }

    private fun reconcileActiveIslandsAndRestoreIdle(forceReassert: Boolean = false) {
        try {
            val currentNotifs = try { activeNotifications } catch (_: Exception) { null } ?: return
            val liveExternalKeys = currentNotifs.filter { it.packageName != packageName }.map { it.key }.toSet()
            val liveOwnIds = currentNotifs.filter { it.packageName == packageName }.map { it.id }.toSet()

            activeNativeMediaKeys.retainAll(liveExternalKeys)
            IdleIslandManager.setBlockerStatic("native_media", activeNativeMediaKeys.isNotEmpty())

            val now = System.currentTimeMillis()
            val iterator = activeDynamicIslands.entries.iterator()
            while (iterator.hasNext()) {
                val (key, islandId) = iterator.next()
                val removedAt = intentionallyRemovedKeys[key]
                val externalAlive = liveExternalKeys.contains(key)
                val ownIslandAlive = liveOwnIds.contains(islandId) || (removedAt != null && now - removedAt < 4000L)
                if ((!externalAlive && removedAt == null) || (removedAt != null && !ownIslandAlive)) {
                    iterator.remove()
                    expandingNotificationKeys.remove(key)
                    intentionallyRemovedKeys.remove(key)
                    activeDismissJobs.remove(key)?.cancel()
                    lastNotificationContent.remove(key)
                    val stillReferenced = activeDynamicIslands.values.any { it == islandId }
                    if (!stillReferenced) {
                        messageHistoryByIslandId.remove(islandId)
                        messageHistoryUpdatedAt.remove(islandId)
                        IslandProbe.cancelTrack(islandId)
                        ShizukuEngine.clearPostedActiveId(islandId)
                        try {
                            NotificationManagerCompat.from(this).cancel(islandId)
                        } catch (_: Exception) {}
                    }
                }
            }

            if (expandingNotificationKeys.isEmpty()) {
                idleIslandManager.onEventCountChanged(0)
            }
            // Dọn TTL các map chống trùng lặp nếu chạy 24/7 dài ngày
            pruneStaleCaches(now)
            val isLocked = IdleIslandManager.isPhoneLocked || FocusProtocolHelper.isKeyguardLocked(this)
            if (forceReassert && !IdleIslandManager.shouldSuppressIdle(onLockscreen = isLocked)) {
                idleIslandManager.reassert(force = true, delayMs = 150L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "reconcileActiveIslands error: ${e.message}")
        }
    }

    private suspend fun handleIncomingNotification(sbn: StatusBarNotification) {
        val notif = sbn.notification ?: return
        val now = System.currentTimeMillis()
        val hideOriginal = prefs.isHideOriginalNotification.first()
        // "Chỉ hiện thông báo gốc" là tính năng PRO — không có license thì luôn coi như tắt.
        val islandOnlyShade = prefs.isIslandOnlyShade.first() &&
            com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ISLAND_ONLY_SHADE
            )
        val suppressBubble = prefs.isSuppressChatBubble.first()

        // 1. Lọc & Dọn dẹp Group Summary (đặc biệt cho Zalo & Messenger để không còn thẻ bóng ma trùng lặp trên Trung tâm thông báo)
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            val group = notif.group
            val hasLiveChild = if (!group.isNullOrBlank()) {
                try {
                    activeNotifications?.any {
                        it.packageName == sbn.packageName &&
                            it.key != sbn.key &&
                            (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                            it.notification.group == group
                    } == true
                } catch (_: Exception) { false }
            } else false

            // Nếu đây là thẻ Group Summary của ứng dụng nhắn tin (Zalo, Messenger...) hoặc đã có thông báo con đang được xử lý trên Đảo
            val hasActiveIslandForPkg = activeDynamicIslands.keys.any { it.contains("|${sbn.packageName}|") } ||
                intentionallyRemovedKeys.entries.any { it.key.contains("|${sbn.packageName}|") && now - it.value < 5000L }

            if (hasLiveChild || hasActiveIslandForPkg || isMessagingApp(sbn)) {
                if (hideOriginal && !islandOnlyShade && !hasLiveChild && !isDeviceLockedOrScreenOff()) {
                    // Thông báo con vừa được ẩn, xóa luôn thẻ Group Summary mồ côi của Zalo/Messenger để không bị trùng trên Trung tâm thông báo
                    try {
                        intentionallyRemovedKeys[sbn.key] = now
                        cancelNotification(sbn.key)
                    } catch (_: Exception) {}
                }
                return
            }
        }

        val extras = notif.extras ?: return
        var title = (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG))?.toString()?.trim() ?: ""
        var text = extractBestNotificationText(extras)

        // Fallback trích xuất văn bản & đồng hồ đếm từ custom RemoteViews nếu EXTRA_TITLE và EXTRA_TEXT bị rỗng
        if (title.isBlank() && text.isBlank()) {
            val extractedRv = RemoteViewsExtractor.extract(this, sbn)
            if (extractedRv != null) {
                title = extractedRv.title
                text = extractedRv.text
            }
        }

        if (title.isBlank() && text.isBlank()) return
        if (title.equals(sbn.packageName, ignoreCase = true) || text.equals(sbn.packageName, ignoreCase = true)) return

        // 2. Chặn tuyệt đối thông báo dịch vụ "Bong bóng chat đang hoạt động" (Chat heads active)
        if (isChatHeadServiceStatusNotification(sbn, title, text)) {
            return
        }

        // 2b. Đảo Đặt Xe & Giao Đồ Ăn (Grab, Be, Xanh SM, ShopeeFood, Ahamove, TADA, Gojek, Lalamove)
        if (prefs.isRideIslandEnabled.first() && RideTrackerParser.isSupportedRidePackage(sbn.packageName)) {
            val rideState = RideTrackerParser.parseFromNotification(sbn.packageName, title, text)
            if (rideState != null) {
                activeRideKey = sbn.key
                RideIslandManager.showRideIsland(this, rideState, sbn.packageName, notif.contentIntent)
                return
            }
        }

        // 2c. Đảo Biến Động Số Dư Ngân Hàng (PRO — OTP vẫn đi qua luồng sao chép OTP miễn phí)
        if (prefs.isBankIslandEnabled.first() &&
            com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
            ) &&
            com.ltm.dynamichyper.core.SmartActionsExtractor.findOtpCode("$title $text") == null
        ) {
            val maskBal = prefs.isMaskBankBalance.first()
            val bankEv = BankTransactionParser.parse(sbn.packageName, title, text, maskBalance = maskBal)
            if (bankEv != null) {
                BankIslandManager.showBankIsland(this, bankEv, notif.contentIntent)
                return
            }
        }

        // 3. Nhận diện thông báo gắn với cửa sổ Bong bóng chat (Android Bubble FLAG_BUBBLE / bubbleMetadata / Messenger id 20000..20999)
        val isBubbleAttached = isBubbleAttachedNotification(sbn)
        if (isBubbleAttached && suppressBubble) {
            val normBubbleTitle = normalizeConversationKey(title)
            val senderKey = "${sbn.packageName}|$normBubbleTitle"
            val bubbleContentKey = "${sbn.packageName}|$normBubbleTitle|$text|-1"
            val lastContentForSender = lastContentPerSender[senderKey]
            val lastTimeForSender = lastSenderTimestamp[senderKey] ?: 0L
            val isMessengerSecondaryBubble = (sbn.packageName == "com.facebook.orca" && sbn.id in 20000..20999)
            val isBubbleExpandedOrSuppressed = try {
                notif.bubbleMetadata?.isNotificationSuppressed == true || notif.bubbleMetadata?.autoExpandBubble == true
            } catch (_: Throwable) { false }

            val hasActiveIslandForSender = islandIdToSenderKey.values.any { it == senderKey }
            if (isBubbleExpandedOrSuppressed || lastContentForSender == bubbleContentKey || (isMessengerSecondaryBubble && (hasActiveIslandForSender || now - lastTimeForSender < 15_000L))) {
                return
            }
        }

        val isMessaging = isMessagingApp(sbn)
        val isMedia = isMediaApp(sbn)
        val isAlarm = isAlarmNotification(sbn)
        val progressPercent = extractProgressPercent(extras)

        // Lọc thông báo hệ thống chạy ngầm & dịch vụ ongoing / foreground service không phải nhạc/báo thức/tiến trình tải
        if (sbn.packageName in IGNORED_SYSTEM_PACKAGES) return
        val isForegroundServiceStatus = (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            notif.category == Notification.CATEGORY_SERVICE
        if ((sbn.isOngoing || isForegroundServiceStatus) && !isMedia && !isAlarm && progressPercent == null) return

        val disabledApps = prefs.disabledPackages.first()
        if (!prefs.isPackageAllowed(sbn.packageName, disabledApps)) return
        if (isMedia && !prefs.isMediaIslandEnabled.first()) return
        if (!isMedia && !isAlarm && !prefs.isMessageIslandEnabled.first()) return

        // 4. Chống trùng lặp xuyên suốt theo Người gửi (packageName + normalizedTitle) trên Zalo, Messenger & mọi app nhắn tin:
        // Messenger/Telegram/WhatsApp thường đổi tiêu đề thành "Tên (2 tin nhắn)" hoặc bắn 2 thông báo ID khác nhau cho cùng 1 tin!
        val normalizedTitle = normalizeConversationKey(title)
        val senderKey = "${sbn.packageName}|$normalizedTitle"
        val contentKey = "${sbn.packageName}|$normalizedTitle|$text|${progressPercent ?: -1}"
        val isPolicyReapply = policyReapplyKeys.remove(sbn.key)
        val lastAt = lastPostedTimestamp[contentKey] ?: 0L
        val isSameContentByKey = (lastNotificationContent[sbn.key] == contentKey)
        val isSameContentBySender = (!isMedia && !isAlarm && progressPercent == null && lastContentPerSender[senderKey] == contentKey)

        if (!isPolicyReapply && isSameContentByKey && (isMedia || now - lastAt < 1500L)) return
        if (!isPolicyReapply && isSameContentBySender && (isBubbleAttached || now - lastAt < 15000L)) {
            // Nếu Zalo/Messenger gửi thông báo thứ 2 có cùng nội dung tin nhắn đó mà KHÔNG phải Bubble -> ẩn thông báo gốc trùng lặp rồi thoát
            if (hideOriginal && !islandOnlyShade && !isBubbleAttached && !sbn.isOngoing && !isDeviceLockedOrScreenOff()) {
                cancelOriginalAndEmptyGroupSummary(sbn)
            }
            return
        }

        lastPostedTimestamp[contentKey] = now
        val isNewMessage = !isPolicyReapply && !isSameContentByKey && !isSameContentBySender && !isMedia
        lastNotificationContent[sbn.key] = contentKey
        lastContentPerSender[senderKey] = contentKey
        lastSenderTimestamp[senderKey] = now

        // Gom chung ID theo gói ứng dụng + tên hội thoại đã chuẩn hóa (không bị tách ID khi có "(2 tin nhắn)")
        val dynamicIslandId = computeSafeIslandId("${sbn.packageName}|${normalizedTitle.ifBlank { sbn.key }}")
        activeDynamicIslands[sbn.key] = dynamicIslandId
        keyToIslandId[sbn.key] = dynamicIslandId
        islandIdToSenderKey[dynamicIslandId] = senderKey
        expandingNotificationKeys.add(sbn.key)
        activeDismissJobs.remove(sbn.key)?.cancel()
        mediaIslandManager.pauseTemporarilyForNotification(6000L)
        idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)

        // Lưu & gộp lịch sử tối đa 5 tin nhắn MỚI CHƯA ĐỌC (lọc bỏ tin cũ trước mốc đã đọc lastClearedAt).
        // Với MessagingStyle (Messenger, WhatsApp, Telegram...), EXTRA_MESSAGES là nguồn chuẩn các tin chưa đọc hiện tại
        // nên thay mới history để không dính tin cũ khi người dùng đã mở app đọc trực tiếp.
        val inboxLines: List<String> = if (!isMedia && !isAlarm && progressPercent == null && text.isNotBlank()) {
            val minTs = lastClearedAtByIslandId[dynamicIslandId] ?: 0L
            val (extractedBatch, fromMessagingStyle) = extractRecentNotificationMessages(extras, text, minTimestampMs = minTs)
            val history = messageHistoryByIslandId.computeIfAbsent(dynamicIslandId) { java.util.ArrayDeque() }
            messageHistoryUpdatedAt[dynamicIslandId] = now
            synchronized(history) {
                if (fromMessagingStyle) {
                    replaceRecentMessages(history, extractedBatch, maxCount = 5)
                } else {
                    mergeRecentMessages(history, extractedBatch, maxCount = 5)
                }
            }
        } else {
            emptyList()
        }

        // QUY TẮC CHỐNG TRÙNG LẶP TRÊN TRUNG TÂM THÔNG BÁO, GIỮ ÂM THANH GỐC & BẢO VỆ CUỘC GỌI 100%:
        val isCallOrFullScreen = notif.category == Notification.CATEGORY_CALL ||
            notif.fullScreenIntent != null ||
            CallIslandManager.isCallNotification(sbn)
        // Khi máy đang khoá / màn hình tắt: GIỮ NGUYÊN thông báo gốc để nó hiện trên màn hình khoá
        // với âm thanh, rung và quyền lockscreen của chính app gốc (tránh lỡ thông báo).
        val lockedNow = isDeviceLockedOrScreenOff()
        val suppressFloat = !isAlarm && shouldSuppressFloatForDndOrLandscape()
        val willCancelOriginal = !islandOnlyShade &&
            !sbn.isOngoing &&
            !isCallOrFullScreen &&
            !isMedia &&
            !isAlarm &&
            progressPercent == null &&
            hideOriginal &&
            !isBubbleAttached &&
            !lockedNow
        // Island-only-shade: ẩn thẻ cầu nối của DynamicHyper khỏi Trung tâm thông báo
        // (thông báo gốc của app vẫn được giữ nguyên và hiển thị bình thường).
        val showInNotificationShade = NotificationPayloadBuilder.shouldShowBridgeInShade(
            islandOnlyShade = islandOnlyShade,
            willCancelOriginal = willCancelOriginal,
            isAlarm = isAlarm
        )
        AppLogger.i(TAG, "Notif ${sbn.packageName}: locked=$lockedNow, suppressFloat=$suppressFloat, cancelOriginal=$willCancelOriginal, shade=$showInNotificationShade")
        val preserveOriginalSound = prefs.isIslandSoundEnabled.first()

        val hasAdvancedPro = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
            com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
        )
        val isPaletteEnabled = hasAdvancedPro && prefs.isPaletteColorEnabled.first()
        val isGradientGlow = hasAdvancedPro && prefs.isNotificationGradientGlow.first()
        val isLiquidStyle = hasAdvancedPro && prefs.isLiquidNotificationStyle.first()
        val displayTitle = title.ifBlank { sbn.packageName.substringAfterLast('.') }
        val notification = NotificationPayloadBuilder.buildAppFocusNotification(
            context = this,
            sbn = sbn,
            title = displayTitle,
            text = text,
            isMedia = isMedia,
            isAlarm = isAlarm,
            progressPercent = progressPercent,
            isNewMessage = isNewMessage,
            isPaletteEnabled = isPaletteEnabled,
            isGradientGlow = isGradientGlow,
            dynamicIslandId = dynamicIslandId,
            showInNotificationShade = showInNotificationShade,
            suppressFloat = suppressFloat,
            inboxLines = inboxLines,
            isLiquidStyle = isLiquidStyle
        )

        FocusProtocolHelper.postNotificationSafely(this, dynamicIslandId, notification, scope = serviceScope)
        val otpForBus = if (!isMedia && !isAlarm) com.ltm.dynamichyper.core.SmartActionsExtractor.findOtpCode("$title $text") else null
        com.ltm.dynamichyper.feature.islands.LiquidIslandStateBus.publish(
            com.ltm.dynamichyper.feature.islands.LiquidIslandStateBus.IslandSnapshot(
                kind = com.ltm.dynamichyper.feature.islands.LiquidIslandStateBus.IslandKind.NOTIFICATION,
                title = title.ifBlank { sbn.packageName.substringAfterLast('.') },
                subtitle = text,
                badgeText = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { "Thông báo" },
                packageName = sbn.packageName,
                otpCode = otpForBus,
                contentIntent = sbn.notification.contentIntent
            )
        )
        com.ltm.dynamichyper.feature.islands.IslandTapInterceptor.sync(this)

        if (willCancelOriginal) {
            pendingOriginalCancelJobs.remove(sbn.key)?.cancel()
            if (preserveOriginalSound && isNewMessage) {
                intentionallyRemovedKeys[sbn.key] = now
                pendingOriginalCancelJobs[sbn.key] = serviceScope.launch {
                    delay(1200L)
                    pendingOriginalCancelJobs.remove(sbn.key)
                    if (!callIslandManager.isCallActive && !CallIslandManager.isCallNotification(sbn)) {
                        cancelOriginalAndEmptyGroupSummary(sbn, forceCancel = true)
                    }
                }
            } else {
                cancelOriginalAndEmptyGroupSummary(sbn, forceCancel = true)
            }
        }
        AppLogger.i(TAG, "Đã gửi thông báo Focus cho ${sbn.packageName} (id=$dynamicIslandId, media=$isMedia, bubble=$isBubbleAttached, sound=$preserveOriginalSound)")

        // Cơ chế collapseToAppropriateState cho thông báo:
        // Sau khi thông báo bung Đảo lớn xong (5.5s), chỉ gỡ khỏi expandingNotificationKeys để nhả blocker "notif"
        // giúp Đảo Chờ 24/7 luôn sống lại đúng hẹn, đồng thời GIỮ mapping activeDynamicIslands để nếu app gốc xóa
        // thông báo (ví dụ đọc trên máy tính) thì thẻ Focus vẫn được dọn sạch, không mồ côi.
        val isPersistent = prefs.isPersistentNotificationIsland.first()
        if (!isMedia && !isAlarm) {
            val dismissJob = serviceScope.launch {
                delay(5500L)
                expandingNotificationKeys.remove(sbn.key)
                activeDismissJobs.remove(sbn.key)
                // Với thông báo tiến trình tải: chỉ nhả blocker sau 5.5s (không kẹt Đảo Chờ), vẫn giữ thẻ tiến trình đến khi tải xong
                if (progressPercent == null && !isPersistent) {
                    if (willCancelOriginal) {
                        // Thẻ gốc đã ẩn -> chuyển thẻ thành Notification thuần (KHÔNG gắn miui.focus.param)
                        // để vẫn giữ nguyên tin nhắn trong Trung tâm thông báo, đồng thời giải phóng 100% slot Đảo cho Đảo Chờ 24/7!
                        val shadeOnly = withContext(Dispatchers.Default) {
                            NotificationPayloadBuilder.buildShadeOnlyNotification(
                                context = this@DynamicNotificationService,
                                sbn = sbn,
                                title = displayTitle,
                                text = text,
                                dynamicIslandId = dynamicIslandId,
                                inboxLines = inboxLines
                            )
                        }
                        try {
                            IslandProbe.cancelTrack(dynamicIslandId)
                            NotificationManagerCompat.from(this@DynamicNotificationService).notify(dynamicIslandId, shadeOnly)
                        } catch (_: Exception) {}
                    } else {
                        activeDynamicIslands.remove(sbn.key)
                        intentionallyRemovedKeys.remove(sbn.key)
                        val stillReferenced = activeDynamicIslands.values.any { it == dynamicIslandId }
                        if (!stillReferenced) {
                            IslandProbe.cancelTrack(dynamicIslandId)
                            ShizukuEngine.clearPostedActiveId(dynamicIslandId)
                            try {
                                NotificationManagerCompat.from(this@DynamicNotificationService).cancel(dynamicIslandId)
                            } catch (_: Exception) {}
                        }
                    }
                }
                idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
            }
            activeDismissJobs[sbn.key] = dismissJob
        }
    }

    /**
     * Dọn thẻ Đảo và đồng bộ xóa toàn bộ thông báo gốc liên kết (khi người dùng chạm xem hoặc gạt xóa trên Đảo).
     * Tự động bỏ qua cuộc gọi đang đổ chuông & bong bóng chat đang mở để tránh tác dụng phụ.
     */
    private fun dismissIslandAndCancelOriginals(sbnKey: String?, islandId: Int, cancelOwnIsland: Boolean) {
        val keysToCancel = LinkedHashSet<String>()
        if (sbnKey != null) keysToCancel.add(sbnKey)
        if (islandId != -1) {
            activeDynamicIslands.entries.filter { it.value == islandId }.forEach { keysToCancel.add(it.key) }
        }

        val liveMap = try {
            activeNotifications?.associateBy { it.key } ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        val affectedPackages = LinkedHashSet<String>()
        for (k in keysToCancel) {
            activeDynamicIslands.remove(k)
            expandingNotificationKeys.remove(k)
            intentionallyRemovedKeys.remove(k)
            activeDismissJobs.remove(k)?.cancel()
            pendingOriginalCancelJobs.remove(k)?.cancel()
            lastNotificationContent.remove(k)

            val origSbn = liveMap[k]
            if (origSbn != null) {
                val isCall = origSbn.notification?.category == Notification.CATEGORY_CALL ||
                    origSbn.notification?.fullScreenIntent != null ||
                    CallIslandManager.isCallNotification(origSbn)
                val isBubble = isBubbleAttachedNotification(origSbn)
                if (!isCall && !isBubble && !origSbn.isOngoing) {
                    affectedPackages.add(origSbn.packageName)
                    try {
                        cancelNotification(k)
                    } catch (_: Exception) {}
                }
            } else {
                try {
                    cancelNotification(k)
                } catch (_: Exception) {}
            }
        }

        // Dọn Group Summary mồ côi của các app gốc vừa bị xóa thông báo con
        for (pkg in affectedPackages) {
            sweepOrphanGroupSummaries(pkg, "")
        }

        if (islandId != -1) {
            messageHistoryByIslandId.remove(islandId)
            messageHistoryUpdatedAt.remove(islandId)
            lastClearedAtByIslandId[islandId] = System.currentTimeMillis()
            islandIdToSenderKey.remove(islandId)?.let { sk ->
                lastContentPerSender.remove(sk)
                lastSenderTimestamp.remove(sk)
            }
            IslandProbe.cancelTrack(islandId)
            ShizukuEngine.clearPostedActiveId(islandId)
            if (cancelOwnIsland) {
                try {
                    NotificationManagerCompat.from(this).cancel(islandId)
                } catch (_: Exception) {}
            }
        }
        idleIslandManager.onEventCountChanged(expandingNotificationKeys.size)
    }

    private fun isDeviceLockedOrScreenOff(): Boolean {
        val interactive = try {
            (getSystemService(POWER_SERVICE) as? android.os.PowerManager)?.isInteractive ?: true
        } catch (_: Exception) { true }
        return !interactive ||
            IdleIslandManager.isPhoneLocked ||
            FocusProtocolHelper.isKeyguardLocked(this)
    }

    private fun shouldSuppressFloatForDndOrLandscape(): Boolean {
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape) return true
        val nm = getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val filter = nm?.currentInterruptionFilter ?: android.app.NotificationManager.INTERRUPTION_FILTER_ALL
        return filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    private fun computeSafeIslandId(seed: String): Int {
        val positive = (seed.hashCode() and 0x7FFFFFFF)
        return 20000 + (positive % 900000)
    }

    private fun pruneStaleCaches(now: Long) {
        if (lastPostedTimestamp.size > 150) {
            lastPostedTimestamp.entries.removeIf { now - it.value > 120_000L }
        }
        if (lastSenderTimestamp.size > 150) {
            val expired = lastSenderTimestamp.entries.filter { now - it.value > 300_000L }.map { it.key }
            expired.forEach {
                lastSenderTimestamp.remove(it)
                lastContentPerSender.remove(it)
            }
        }
        if (intentionallyRemovedKeys.size > 100) {
            intentionallyRemovedKeys.entries.removeIf { now - it.value > 60_000L && !activeDynamicIslands.containsKey(it.key) }
        }
        if (messageHistoryByIslandId.size > 80) {
            val staleIds = messageHistoryUpdatedAt.entries
                .filter { now - it.value > 1_800_000L }
                .map { it.key }
            staleIds.forEach { id ->
                messageHistoryByIslandId.remove(id)
                messageHistoryUpdatedAt.remove(id)
            }
        }
    }

    private fun cancelOriginalAndEmptyGroupSummary(sbn: StatusBarNotification, forceCancel: Boolean = false) {
        val now = System.currentTimeMillis()
        val lastRemoved = intentionallyRemovedKeys[sbn.key] ?: 0L
        intentionallyRemovedKeys[sbn.key] = now
        if (!forceCancel && now - lastRemoved < 350L) return
        try {
            cancelNotification(sbn.key)
        } catch (e: Exception) {
            intentionallyRemovedKeys.remove(sbn.key)
            Log.w("DynamicNotif", "Không thể cancelNotification: ${e.message}")
            return
        }

        // Nếu app gốc (Zalo, Messenger, Telegram...) có thông báo tóm tắt nhóm (FLAG_GROUP_SUMMARY)
        // mà không còn thông báo con nào khác, xóa luôn thẻ summary ngay lập tức VÀ kiểm tra bồi sau 250ms
        // (bắt gọn cả trường hợp Zalo sinh FLAG_GROUP_SUMMARY trễ vài chục ms sau khi thông báo con bị xóa)
        sweepOrphanGroupSummaries(sbn.packageName, sbn.key)
        serviceScope.launch {
            delay(250L)
            sweepOrphanGroupSummaries(sbn.packageName, sbn.key)
        }
    }

    private fun sweepOrphanGroupSummaries(targetPkg: String, excludedKey: String) {
        try {
            val current = activeNotifications ?: return
            val pkgNotifs = current.filter { it.packageName == targetPkg && it.key != excludedKey }
            val summaries = pkgNotifs.filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 }
            if (summaries.isEmpty()) return

            val now = System.currentTimeMillis()
            for (summary in summaries) {
                val grp = summary.notification?.group
                val hasLiveChildren = pkgNotifs.any { child ->
                    (child.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                        !intentionallyRemovedKeys.containsKey(child.key) &&
                        (grp.isNullOrBlank() || child.notification?.group == grp)
                }
                if (!hasLiveChildren) {
                    intentionallyRemovedKeys[summary.key] = now
                    try {
                        cancelNotification(summary.key)
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Kiểm tra xem thông báo có phải là thông báo dịch vụ trạng thái "Bong bóng chat đang bật / đang hoạt động"
     * (không phải nội dung tin nhắn thật) hay không — chặn 4 tầng (channelId, cụm từ, CATEGORY_SERVICE, FLAG_FOREGROUND_SERVICE).
     */
    private fun isChatHeadServiceStatusNotification(sbn: StatusBarNotification, title: String, text: String): Boolean {
        val notif = sbn.notification
        val channelId = try { notif?.channelId } catch (_: Throwable) { null }
        if (matchesChatHeadServiceStatus(title, text, channelId)) {
            return true
        }
        if (sbn.packageName == "com.facebook.orca") {
            val isServiceFlag = notif != null && (
                notif.category == Notification.CATEGORY_SERVICE ||
                    (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
                )
            if (isServiceFlag || (sbn.id == 10000 && sbn.isOngoing)) {
                return true
            }
        }
        return false
    }

    /**
     * Nhận diện thông báo đang gắn trực tiếp với cửa sổ Bong bóng chat (Android 11+ Bubble / Messenger Chat Head):
     * - Cờ `Notification.FLAG_BUBBLE` (0x1000) đang bật
     * - `bubbleMetadata` đánh dấu đang mở rộng / ẩn thông báo trong khay
     * - Hoặc thông báo bong bóng phụ của `com.facebook.orca` (`id in 20000..20999`) để tránh hủy nhầm gây vòng lặp hiện bong bóng liên tục.
     * Lưu ý: Tin nhắn Messenger thông thường (ngoài dải `20000..20999` và không bật `FLAG_BUBBLE`) vẫn được xử lý & xếp thẻ gọn như Zalo.
     */
    private fun isBubbleAttachedNotification(sbn: StatusBarNotification): Boolean {
        val notif = sbn.notification ?: return false
        if ((notif.flags and Notification.FLAG_BUBBLE) != 0) return true
        val bm = try { notif.bubbleMetadata } catch (_: Throwable) { null }
        if (bm != null && (bm.isNotificationSuppressed || bm.autoExpandBubble)) return true
        if (sbn.packageName == "com.facebook.orca" && sbn.id in 20000..20999) return true
        return false
    }

    private fun extractRecentNotificationMessages(
        extras: android.os.Bundle,
        fallbackText: String,
        minTimestampMs: Long = 0L
    ): Pair<List<String>, Boolean> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val msgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (!msgs.isNullOrEmpty()) {
                val parsed = ArrayList<Pair<String, Long>>(msgs.size)
                for (raw in msgs) {
                    val b = raw as? android.os.Bundle ?: continue
                    val msgText = b.getCharSequence("text")?.toString()?.trim()
                    if (msgText.isNullOrBlank()) continue
                    val msgTime = b.getLong("time", 0L)
                    val personName = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            @Suppress("DEPRECATION")
                            (b.getParcelable<android.app.Person>("sender_person"))?.name?.toString()?.trim()
                        } else null
                    } catch (_: Throwable) { null }
                    val sender = personName?.takeIf { it.isNotBlank() }
                        ?: b.getCharSequence("sender")?.toString()?.trim()
                    val formatted = if (!sender.isNullOrBlank() && !msgText.startsWith(sender)) {
                        "$sender: $msgText"
                    } else {
                        msgText
                    }
                    parsed.add(formatted to msgTime)
                }
                val unread = filterUnreadMessages(parsed, minTimestampMs, maxCount = 5)
                if (unread.isNotEmpty()) return unread to true
            }
        }
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) {
            val result = ArrayList<String>(5)
            for (line in lines.takeLast(5)) {
                val s = line?.toString()?.trim()
                if (!s.isNullOrBlank() && !s.contains("tin nhắn mới", ignoreCase = true)) {
                    result.add(s)
                }
            }
            if (result.isNotEmpty()) return result to false
        }
        return (if (fallbackText.isNotBlank()) listOf(fallbackText) else emptyList()) to false
    }

    private fun extractBestNotificationText(extras: android.os.Bundle): String {
        val baseText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val msgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (!msgs.isNullOrEmpty()) {
                val lastBundle = msgs.last() as? android.os.Bundle
                val msgText = lastBundle?.getCharSequence("text")?.toString()?.trim()
                val personName = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        @Suppress("DEPRECATION")
                        (lastBundle?.getParcelable<android.app.Person>("sender_person"))?.name?.toString()?.trim()
                    } else null
                } catch (_: Throwable) { null }
                val sender = personName?.takeIf { it.isNotBlank() }
                    ?: lastBundle?.getCharSequence("sender")?.toString()?.trim()
                if (!msgText.isNullOrBlank()) {
                    return if (!sender.isNullOrBlank() && !msgText.startsWith(sender)) "$sender: $msgText" else msgText
                }
            }
        }
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) {
            val lastLine = lines.lastOrNull()?.toString()?.trim()
            if (!lastLine.isNullOrBlank() && (baseText.isBlank() || baseText.contains("tin nhắn mới", true))) {
                return lastLine
            }
        }
        return if (bigText.length > baseText.length && baseText.isNotBlank()) bigText else baseText.ifBlank { bigText }
    }

    private fun extractProgressPercent(extras: android.os.Bundle): Int? {
        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        if (max > 0 && progress in 0..max && !indeterminate) {
            return ((progress * 100f) / max).toInt().coerceIn(0, 100)
        }
        return null
    }

    private fun isAlarmNotification(sbn: StatusBarNotification): Boolean {
        val notif = sbn.notification ?: return false
        if (notif.category == Notification.CATEGORY_ALARM) return true
        val pkg = sbn.packageName.lowercase()
        return pkg in ALARM_PACKAGES && (notif.actions?.isNotEmpty() == true || notif.fullScreenIntent != null)
    }

    private fun isMessagingApp(sbn: StatusBarNotification): Boolean {
        val cat = sbn.notification?.category
        if (cat == Notification.CATEGORY_MESSAGE || cat == Notification.CATEGORY_SOCIAL || cat == Notification.CATEGORY_EMAIL) {
            return true
        }
        val pkg = sbn.packageName.lowercase()
        return MESSAGING_KEYWORDS.any { pkg.contains(it) }
    }

    private fun isMediaApp(sbn: StatusBarNotification): Boolean {
        val notif = sbn.notification ?: return false
        val template = notif.extras?.getString(Notification.EXTRA_TEMPLATE) ?: ""
        if (template.contains("MediaStyle") || notif.category == Notification.CATEGORY_TRANSPORT) {
            return true
        }
        // QUAN TRỌNG: Các ứng dụng nhắn tin (như com.zing.zalo, com.facebook.orca, org.telegram.messenger...)
        // KHÔNG BAO GIỜ được nhận diện là trình phát nhạc qua tên gói!
        // (Sửa lỗi "com.zing.zalo" chứa từ khóa "zing" khiến tin nhắn Zalo bị biến thành thẻ nhạc media=true gây trùng lặp).
        if (isMessagingApp(sbn)) {
            return false
        }
        val pkg = sbn.packageName.lowercase()
        return MEDIA_KEYWORDS.any { pkg.contains(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        mediaIslandManager.stopListening()
        torchIslandManager.stopListening()
        vpnIslandManager.stopListening()
        chargingIslandManager.stopListening()
        ringerIslandManager.stopListening()
        bluetoothIslandManager.stopListening()
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(islandClickReceiver) } catch (_: Exception) {}
        serviceScope.cancel()
    }

    companion object {
        const val ACTION_ISLAND_DISMISSED = "com.ltm.dynamichyper.ACTION_ISLAND_DISMISSED"
        const val EXTRA_CANCEL_OWN_ISLAND = "cancel_own_island"
        private val UNREAD_COUNT_SUFFIX_REGEX = Regex("\\s*[(\\[（]\\s*\\d+[^)\\]）]*[)\\]）]\\s*$")

        /**
         * Chuẩn hóa tiêu đề cuộc hội thoại để gom chung lịch sử 5 tin nhắn ngay cả khi
         * Messenger/Telegram/WhatsApp gắn thêm "(2 tin nhắn)", "(3)", "[4]" ở cuối tên.
         */
        internal fun normalizeConversationKey(rawTitle: String): String {
            val trimmed = rawTitle.trim().replace(Regex("\\s+"), " ")
            return UNREAD_COUNT_SUFFIX_REGEX.replace(trimmed, "").trim().ifBlank { trimmed }
        }

        /**
         * Lọc danh sách tin nhắn từ MessagingStyle chỉ giữ các tin CHƯA ĐỌC (có timestamp > minTimestampMs).
         * Nếu toàn bộ tin không có timestamp hợp lệ hoặc đã cũ hơn mốc lọc, chỉ trả về đúng 1 tin mới nhất.
         */
        internal fun filterUnreadMessages(
            items: List<Pair<String, Long>>,
            minTimestampMs: Long,
            maxCount: Int = 5
        ): List<String> {
            if (items.isEmpty()) return emptyList()
            if (minTimestampMs <= 0L) return items.takeLast(maxCount).map { it.first }
            val filtered = items.filter { (_, ts) -> ts == 0L || ts > minTimestampMs }
            return if (filtered.isNotEmpty()) {
                filtered.takeLast(maxCount).map { it.first }
            } else {
                listOf(items.last().first)
            }
        }

        /**
         * Thay mới danh sách tin nhắn chưa đọc từ nguồn chuẩn `MessagingStyle` (`EXTRA_MESSAGES`),
         * đảm bảo khi người dùng mở Messenger/WhatsApp đọc trực tiếp trong app thì tin mới không bị dính tin cũ.
         */
        internal fun replaceRecentMessages(
            history: java.util.ArrayDeque<String>,
            incoming: List<String>,
            maxCount: Int = 5
        ): List<String> {
            val cleaned = incoming.map { it.trim() }.filter { it.isNotBlank() }.takeLast(maxCount)
            if (cleaned.isEmpty()) return history.toList()
            history.clear()
            for (line in cleaned) {
                history.addLast(line)
            }
            return history.toList()
        }

        /**
         * Gộp danh sách tin nhắn mới vào hàng đợi tối đa [maxCount] tin bằng khớp hậu tố (suffix-overlap):
         * Chống trùng lặp 100% khi Messenger/WhatsApp/Zalo gửi mảng cộng dồn [m1] -> [m1, m2] -> [m1, m2, m3].
         */
        internal fun mergeRecentMessages(
            history: java.util.ArrayDeque<String>,
            incoming: List<String>,
            maxCount: Int = 5
        ): List<String> {
            val cleanedIncoming = incoming.map { it.trim() }.filter { it.isNotBlank() }
            if (cleanedIncoming.isEmpty()) return history.toList()

            val existingList = history.toList()
            // Tìm độ dài khớp dài nhất giữa phần đuôi của existingList và phần đầu của cleanedIncoming
            var overlap = 0
            val maxPossible = minOf(existingList.size, cleanedIncoming.size)
            for (k in maxPossible downTo 1) {
                var match = true
                for (i in 0 until k) {
                    if (existingList[existingList.size - k + i] != cleanedIncoming[i]) {
                        match = false
                        break
                    }
                }
                if (match) {
                    overlap = k
                    break
                }
            }

            val toAppend = cleanedIncoming.drop(overlap)
            for (line in toAppend) {
                if (history.peekLast() != line) {
                    if (history.size >= maxCount) history.removeFirst()
                    history.addLast(line)
                }
            }
            return history.toList()
        }
        private val IGNORED_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.lbe.security.miui",
            "com.miui.securitycenter",
            "com.xiaomi.xmsf",
            "com.miui.screenshot",
            "com.miui.screenrecorder"
        )
        private val MESSAGING_KEYWORDS = listOf(
            "zalo", "orca", "messenger", "whatsapp", "telegram", "viber",
            "discord", "instagram", "mms", "messaging", "messages", "wechat", "line", "skype"
        )
        private val ALARM_PACKAGES = setOf(
            "com.android.deskclock",
            "com.google.android.deskclock",
            "com.miui.clock"
        )
        private val MEDIA_KEYWORDS = listOf(
            "spotify", "music", "zing.mp3", "youtube", "soundcloud", "apple", "audio", "podcast",
            "tiktok", "netflix", "vlc", "mxtech", "bilibili", "video", "player"
        )
        private val CHAT_BUBBLE_STATUS_PHRASES = listOf(
            "bong bóng chat đang bật",
            "bong bóng chat đang hoạt động",
            "bong bóng đang bật",
            "chat heads active",
            "chat head active",
            "chat heads are active",
            "chat head is active",
            "bubbles are active",
            "đang hiển thị trên các ứng dụng khác",
            "nhấn để quản lý bong bóng"
        )

        private val CHAT_BUBBLE_CHANNEL_KEYWORDS = listOf(
            "chathead",
            "chat_head",
            "bubble_active",
            "bubble_service"
        )

        internal fun matchesChatHeadServiceStatus(title: String, text: String, channelId: String?): Boolean {
            val ch = channelId?.lowercase().orEmpty()
            if (ch.isNotEmpty() && CHAT_BUBBLE_CHANNEL_KEYWORDS.any { ch.contains(it) }) {
                return true
            }
            val combined = "$title $text".lowercase()
            return CHAT_BUBBLE_STATUS_PHRASES.any { combined.contains(it) }
        }
    }
}
