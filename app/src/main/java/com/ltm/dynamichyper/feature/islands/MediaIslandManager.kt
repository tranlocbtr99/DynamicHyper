package com.ltm.dynamichyper.feature.islands

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.IslandProbe
import com.ltm.dynamichyper.core.PaletteHelper
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Quản lý Đảo Đĩa Quay Phát Nhạc (Vinyl Spinning Disc + Equalizer) cho Spotify, Zing MP3, YouTube Music, Apple Music...
 * - Tự đọc MediaController từ EXTRA_MEDIA_SESSION để biết chính xác PLAYING / PAUSED.
 * - Cache sẵn 8 frame đĩa Vinyl xoay + 4 frame sóng âm màu theo bìa nhạc (PaletteHelper).
 * - Nhịp xoay bảo thủ 1.5s/frame, chỉ chạy khi đang phát + màn hình sáng + không có thông báo ưu tiên đang bung.
 * - Tự động nhả blocker "media" để trả về Đảo Chờ 24/7 khi đóng trình phát nhạc.
 */
class MediaIslandManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: PreferencesManager
) {
    companion object {
        const val MEDIA_ISLAND_ID = 8899
        private const val TAG = "DynamicHyper_Media"
        private const val ACTION_MEDIA_CONTROL = "com.ltm.dynamichyper.ACTION_MEDIA_CONTROL"
        private const val EXTRA_CMD = "media_cmd"
        private const val CMD_PREV = "prev"
        private const val CMD_PLAY_PAUSE = "play_pause"
        private const val CMD_NEXT = "next"
        private const val PIC_VINYL = "media_vinyl"
        private const val PIC_WAVE = "media_wave"
        private const val FRAME_COUNT = 12
        private const val SPIN_INTERVAL_MS = 400L
    }

    private var activeSbnKey: String? = null
    private var activePackage: String? = null
    private var activeContentIntent: PendingIntent? = null
    private var mediaController: MediaController? = null
    private var controllerCallback: MediaController.Callback? = null

    private var currentTrackKey: String = ""
    private var currentTitle: String = ""
    private var currentArtist: String = ""
    private var currentAccentHex: String = "#BF5AF2"
    private var isPlaying: Boolean = false
    private var vinylFrames: List<Bitmap> = emptyList()
    private var waveFrames: List<Bitmap> = emptyList()
    private var frameIndex: Int = 0
    private var spinJob: Job? = null
    @Volatile
    private var pausedUntilMs: Long = 0L

    private var receiverRegistered = false
    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != ACTION_MEDIA_CONTROL) return
            val cmd = intent.getStringExtra(EXTRA_CMD) ?: return
            val ctrl = mediaController ?: return
            try {
                when (cmd) {
                    CMD_PREV -> ctrl.transportControls.skipToPrevious()
                    CMD_NEXT -> ctrl.transportControls.skipToNext()
                    CMD_PLAY_PAUSE -> {
                        if (isPlaying) ctrl.transportControls.pause()
                        else ctrl.transportControls.play()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Media control error: ${e.message}")
            }
        }
    }

    fun startListening() {
        if (receiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                context,
                controlReceiver,
                IntentFilter(ACTION_MEDIA_CONTROL),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        } catch (_: Exception) {}
    }

    fun stopListening() {
        hideMediaIsland()
        if (receiverRegistered) {
            try { context.unregisterReceiver(controlReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
    }

    fun isActiveKey(sbnKey: String): Boolean = activeSbnKey == sbnKey

    /** Tạm nhường 6s khi có tin nhắn/cuộc gọi đến để không tranh chấp rate-limit của HyperOS. */
    fun pauseTemporarilyForNotification(durationMs: Long = 6000L) {
        pausedUntilMs = System.currentTimeMillis() + durationMs
    }

    fun handleMediaNotification(sbn: StatusBarNotification) {
        scope.launch {
            if (!prefs.isMediaIslandEnabled.first()) {
                hideMediaIsland()
                return@launch
            }
            val token = extractSessionToken(sbn.notification) ?: return@launch
            val paletteEnabled = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
            ) && prefs.isPaletteColorEnabled.first()

            withContext(Dispatchers.Default) {
                attachControllerIfNeeded(sbn, token)
                val extras = sbn.notification.extras
                val meta = mediaController?.metadata
                val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                    ?: extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

                if (title.isBlank() && artist.isBlank()) return@withContext

                isPlaying = inferIsPlaying(sbn, mediaController)
                activeSbnKey = sbn.key
                activePackage = sbn.packageName
                activeContentIntent = sbn.notification.contentIntent

                val trackKey = "${sbn.packageName}|$title|$artist|$paletteEnabled"
                if (trackKey != currentTrackKey || vinylFrames.isEmpty()) {
                    currentTrackKey = trackKey
                    currentTitle = title.ifBlank { "Đang phát nhạc" }
                    currentArtist = artist.ifBlank { sbn.packageName.substringAfterLast('.') }
                    val artBmp = extractAlbumArt(sbn, meta)
                    currentAccentHex = if (paletteEnabled && artBmp != null) {
                        boostColor(PaletteHelper.extractDominantColorHex(artBmp))
                    } else {
                        "#BF5AF2"
                    }
                    vinylFrames = buildVinylFrames(artBmp, currentAccentHex)
                    waveFrames = buildWaveFrames(currentAccentHex)
                    frameIndex = 0
                }

                IdleIslandManager.setBlockerStatic("media", true)
                LiquidIslandStateBus.publish(
                    LiquidIslandStateBus.IslandSnapshot(
                        kind = LiquidIslandStateBus.IslandKind.MEDIA,
                        title = currentTitle,
                        subtitle = currentArtist,
                        accentHex = currentAccentHex,
                        packageName = activePackage ?: "",
                        artwork = vinylFrames.firstOrNull(),
                        isPlaying = isPlaying,
                        contentIntent = activeContentIntent,
                        onMediaPrev = { try { mediaController?.transportControls?.skipToPrevious() } catch (_: Throwable) {} },
                        onMediaPlayPause = {
                            try {
                                val tc = mediaController?.transportControls
                                if (isPlaying) tc?.pause() else tc?.play()
                            } catch (_: Throwable) {}
                        },
                        onMediaNext = { try { mediaController?.transportControls?.skipToNext() } catch (_: Throwable) {} }
                    )
                )
                IslandTapInterceptor.sync(context)
                dispatchCurrentFrame(skipProbe = false)
                restartSpinLoopIfNeeded()
            }
        }
    }

    private fun publishMediaSnapshot() {
        LiquidIslandStateBus.publish(
            LiquidIslandStateBus.IslandSnapshot(
                kind = LiquidIslandStateBus.IslandKind.MEDIA,
                title = currentTitle,
                subtitle = currentArtist,
                accentHex = currentAccentHex,
                packageName = activePackage ?: "",
                artwork = vinylFrames.firstOrNull(),
                isPlaying = isPlaying,
                contentIntent = activeContentIntent,
                onMediaPrev = { try { mediaController?.transportControls?.skipToPrevious() } catch (_: Throwable) {} },
                onMediaPlayPause = {
                    try {
                        val tc = mediaController?.transportControls
                        if (isPlaying) tc?.pause() else tc?.play()
                    } catch (_: Throwable) {}
                },
                onMediaNext = { try { mediaController?.transportControls?.skipToNext() } catch (_: Throwable) {} }
            )
        )
    }

    private fun inferIsPlaying(sbn: StatusBarNotification, ctrl: MediaController?): Boolean {
        val pbState = ctrl?.playbackState?.state
        if (pbState != null) {
            return pbState == PlaybackState.STATE_PLAYING || pbState == PlaybackState.STATE_BUFFERING
        }
        // Fallback nếu MediaController chưa kịp đồng bộ playbackState: kiểm tra nút "Tạm dừng / Pause" trong thông báo gốc
        val actions = sbn.notification.actions
        if (!actions.isNullOrEmpty()) {
            val hasPauseAction = actions.any { act ->
                val t = act.title?.toString()?.lowercase() ?: ""
                t.contains("pause") || t.contains("tạm dừng") || t.contains("dừng")
            }
            if (hasPauseAction) return true
        }
        return true
    }

    fun onMediaNotificationRemoved(sbnKey: String) {
        if (activeSbnKey == sbnKey) {
            hideMediaIsland()
        }
    }

    fun hideMediaIsland() {
        spinJob?.cancel()
        spinJob = null
        detachController()
        activeSbnKey = null
        activePackage = null
        activeContentIntent = null
        currentTrackKey = ""
        isPlaying = false
        IslandProbe.cancelTrack(MEDIA_ISLAND_ID)
        ShizukuEngine.clearPostedActiveId(MEDIA_ISLAND_ID)
        try {
            NotificationManagerCompat.from(context).cancel(MEDIA_ISLAND_ID)
        } catch (_: Exception) {}
        LiquidIslandStateBus.clear(LiquidIslandStateBus.IslandKind.MEDIA)
        IdleIslandManager.setBlockerStatic("media", false)
        IslandTapInterceptor.sync(context)
    }

    private fun attachControllerIfNeeded(sbn: StatusBarNotification, token: MediaSession.Token) {
        if (mediaController?.sessionToken == token) return
        detachController()
        try {
            val ctrl = MediaController(context, token)
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    val nowPlaying = state?.state == PlaybackState.STATE_PLAYING ||
                        state?.state == PlaybackState.STATE_BUFFERING
                    if (nowPlaying != isPlaying) {
                        isPlaying = nowPlaying
                        scope.launch(Dispatchers.Default) {
                            if (activeSbnKey != null) {
                                publishMediaSnapshot()
                                dispatchCurrentFrame(skipProbe = true)
                                restartSpinLoopIfNeeded()
                            }
                        }
                    }
                }
            }
            // BẮT BUỘC truyền Handler(Looper.getMainLooper()) vì attachControllerIfNeeded chạy trên Dispatchers.Default!
            ctrl.registerCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
            mediaController = ctrl
            controllerCallback = cb
        } catch (e: Exception) {
            Log.w(TAG, "Cannot attach MediaController: ${e.message}")
        }
    }

    private fun detachController() {
        try {
            val cb = controllerCallback
            if (cb != null) mediaController?.unregisterCallback(cb)
        } catch (_: Exception) {}
        mediaController = null
        controllerCallback = null
    }

    private fun restartSpinLoopIfNeeded() {
        spinJob?.cancel()
        if (!isPlaying || activeSbnKey == null) return
        spinJob = scope.launch(Dispatchers.Default) {
            while (isActive && isPlaying && activeSbnKey != null) {
                delay(SPIN_INTERVAL_MS)
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null && !pm.isInteractive) continue
                if (System.currentTimeMillis() < pausedUntilMs) continue
                if (vinylFrames.isEmpty()) continue
                frameIndex = (frameIndex + 1) % vinylFrames.size
                dispatchCurrentFrame(skipProbe = true)
            }
        }
    }

    private fun dispatchCurrentFrame(skipProbe: Boolean) {
        val frames = vinylFrames
        val waves = waveFrames
        if (frames.isEmpty() || waves.isEmpty()) return
        val discIdx = frameIndex % frames.size
        val waveIdx = if (isPlaying) frameIndex % (waves.size - 1) else (waves.size - 1)
        val discBmp = frames[discIdx]
        val waveBmp = waves[waveIdx]

        // QUAN TRỌNG: Đổi tên key ảnh theo từng frame (media_vinyl_0..11, media_wave_0..3)
        // để HyperOS FocusPlugin thấy chuỗi JSON miui.focus.param thay đổi và BẮT BUỘC vẽ lại frame xoay mới!
        val vinylKey = "${PIC_VINYL}_$discIdx"
        val waveKey = "${PIC_WAVE}_$waveIdx"

        val isLocked = FocusProtocolHelper.isKeyguardLocked(context)
        val actionsMap = mutableMapOf<String, Any>()
        val textButtons = JSONArray()

        fun addBtn(cmd: String, label: String, color: String) {
            val pi = PendingIntent.getBroadcast(
                context,
                cmd.hashCode(),
                Intent(ACTION_MEDIA_CONTROL).apply {
                    setPackage(context.packageName)
                    putExtra(EXTRA_CMD, cmd)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val key = "miui.focus.action_media_$cmd"
            actionsMap[key] = Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_stat_dynamic_hyper),
                label,
                pi
            ).build()
            textButtons.put(JSONObject().apply {
                put("type", 1)
                put("actionTitle", label)
                put("action", key)
                put("actionIntent", key)
                put("actionIntentType", 1)
                put("actionTitleColor", color)
            })
        }

        addBtn(CMD_PREV, "Trước", "#E2E8F0")
        addBtn(CMD_PLAY_PAUSE, if (isPlaying) "Tạm dừng" else "Phát", currentAccentHex)
        addBtn(CMD_NEXT, "Tiếp", "#E2E8F0")

        val paramIsland = JSONObject().apply {
            put("islandProperty", if (isLocked) 0 else 1)
            put("islandPriority", 4)
            put("islandTimeout", 86400000)
            put("islandOrder", false)
            put("dismissIsland", false)
            put("maxSize", false)
            put("needCloseAnimation", true)
            put("expandedTime", 0)
            put("highlightColor", currentAccentHex)
            put("bigIslandArea", JSONObject().apply {
                put("imageTextInfoLeft", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$vinylKey")
                    })
                    put("textInfo", JSONObject().apply {
                        put("title", "")
                        put("content", "")
                        put("showHighlightColor", false)
                    })
                })
                put("imageTextInfoRight", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$waveKey")
                    })
                    put("textInfo", JSONObject().apply {
                        put("title", "")
                        put("content", "")
                        put("showHighlightColor", false)
                    })
                })
            })
            put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$vinylKey")
                })
            })
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 1)
            put("business", "media_disc")
            put("updatable", true)
            put("ticker", "$currentTitle • $currentArtist")
            put("timeout", 86400000)
            put("enableFloat", false)
            put("isShowNotification", false)
            put("islandFirstFloat", false)
            put("reopen", false)
            put("param_island", paramIsland)
            put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$vinylKey")
                })
                put("title", currentTitle)
                put("content", currentArtist)
            })
            put("iconTextInfo", JSONObject().apply {
                put("title", currentTitle)
                put("content", currentArtist)
            })
            put("textButton", textButtons)
        }

        val jsonParam = JSONObject().apply {
            put("param_v2", paramV2)
            put("isShowNotification", true)
        }.toString()

        val notif = FocusProtocolHelper.buildFocusNotification(
            context = context,
            title = currentTitle,
            content = currentArtist,
            smallIconRes = R.drawable.ic_stat_dynamic_hyper,
            jsonParam = jsonParam,
            pics = mapOf(vinylKey to discBmp, waveKey to waveBmp),
            isOngoing = true,
            onlyAlertOnce = true,
            isSilent = true,
            contentIntent = activeContentIntent,
            actionsMap = actionsMap,
            enablePromotedLiveUpdate = false,
            largeIcon = discBmp,
            keepIslandOnLockscreen = true,
            notificationId = MEDIA_ISLAND_ID
        )

        FocusProtocolHelper.postNotificationSafely(
            context = context,
            id = MEDIA_ISLAND_ID,
            notification = notif,
            scope = scope,
            shouldCancel = { activeSbnKey == null },
            skipProbe = skipProbe
        )
        if (!skipProbe) {
            AppLogger.i(TAG, "Đã bật Đảo Đĩa Quay: $currentTitle ($currentArtist, playing=$isPlaying, frame=$discIdx)")
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSessionToken(notif: Notification): MediaSession.Token? {
        val extras = notif.extras ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
        }
    }

    @Suppress("DEPRECATION")
    private fun extractAlbumArt(sbn: StatusBarNotification, meta: MediaMetadata?): Bitmap? {
        meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?.let { return it }
        meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)?.let { return it }
        val extras = sbn.notification.extras
        return when (val obj = extras?.get(Notification.EXTRA_LARGE_ICON)
            ?: extras?.get(Notification.EXTRA_LARGE_ICON_BIG)) {
            is Bitmap -> obj
            is Icon -> {
                val d = obj.loadDrawable(context) ?: return null
                if (d is BitmapDrawable) d.bitmap else {
                    Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { bmp ->
                        val c = Canvas(bmp)
                        d.setBounds(0, 0, 96, 96)
                        d.draw(c)
                    }
                }
            }
            else -> null
        }
    }

    private fun buildVinylFrames(albumArt: Bitmap?, accentHex: String): List<Bitmap> {
        val size = 96
        val base = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(base)
        val cx = size / 2f
        val cy = size / 2f

        // Nền đĩa than đen bóng
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, 46f,
                intArrayOf(Color.parseColor("#2A2A2E"), Color.parseColor("#0D0D10"), Color.parseColor("#1C1C20")),
                floatArrayOf(0.45f, 0.82f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, 45f, discPaint)

        // Rãnh đĩa than đồng tâm
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = Color.parseColor("#38FFFFFF")
        }
        canvas.drawCircle(cx, cy, 39f, groovePaint)
        canvas.drawCircle(cx, cy, 34f, groovePaint)

        // Nhãn bìa album tròn ở giữa đĩa
        val artRadius = 26f
        if (albumArt != null) {
            val artBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val artCanvas = Canvas(artBmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            artCanvas.drawCircle(cx, cy, artRadius, p)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            artCanvas.drawBitmap(albumArt, null, RectF(cx - artRadius, cy - artRadius, cx + artRadius, cy + artRadius), p)
            canvas.drawBitmap(artBmp, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        } else {
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = try { Color.parseColor(accentHex) } catch (_: Exception) { Color.parseColor("#BF5AF2") }
            }
            canvas.drawCircle(cx, cy, artRadius, fallbackPaint)
        }

        // Vệt sáng nhẹ giúp nhìn rõ chuyển động xoay
        val highlightArc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#88FFFFFF")
        }
        canvas.drawArc(RectF(8f, 8f, size - 8f, size - 8f), -50f, 36f, false, highlightArc)

        // Lỗ trục giữa đĩa
        canvas.drawCircle(cx, cy, 6.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0C10") })
        canvas.drawCircle(cx, cy, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E2E8F0") })

        return List(FRAME_COUNT) { idx ->
            if (idx == 0) base else {
                val angle = idx * (360f / FRAME_COUNT)
                val rotated = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val rc = Canvas(rotated)
                rc.rotate(angle, cx, cy)
                rc.drawBitmap(base, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                rotated
            }
        }
    }

    private fun buildWaveFrames(accentHex: String): List<Bitmap> {
        val color = try { Color.parseColor(accentHex) } catch (_: Exception) { Color.parseColor("#BF5AF2") }
        val heightsList = listOf(
            floatArrayOf(0.35f, 0.85f, 0.55f, 0.90f),
            floatArrayOf(0.80f, 0.45f, 0.95f, 0.40f),
            floatArrayOf(0.55f, 0.95f, 0.40f, 0.75f),
            floatArrayOf(0.28f, 0.28f, 0.28f, 0.28f) // Frame cuối cho trạng thái PAUSED
        )
        return heightsList.map { bars ->
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                strokeCap = Paint.Cap.ROUND
            }
            val barWidth = 10f
            val gap = 10f
            val totalWidth = bars.size * barWidth + (bars.size - 1) * gap
            val startX = (size - totalWidth) / 2f
            val maxH = 54f
            bars.forEachIndexed { i, ratio ->
                val h = (maxH * ratio).coerceAtLeast(12f)
                val left = startX + i * (barWidth + gap)
                val top = (size - h) / 2f
                canvas.drawRoundRect(RectF(left, top, left + barWidth, top + h), barWidth / 2f, barWidth / 2f, paint)
            }
            bmp
        }
    }

    private fun boostColor(hex: String): String {
        return try {
            val c = Color.parseColor(hex)
            val hsv = FloatArray(3)
            Color.colorToHSV(c, hsv)
            if (hsv[2] < 0.75f) hsv[2] = 0.85f
            if (hsv[1] < 0.40f) hsv[1] = 0.60f
            String.format("#%06X", 0xFFFFFF and Color.HSVToColor(hsv))
        } catch (_: Exception) {
            "#BF5AF2"
        }
    }
}
