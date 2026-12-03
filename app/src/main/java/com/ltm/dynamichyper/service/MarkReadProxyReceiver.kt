package com.ltm.dynamichyper.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Proxy nội bộ cho nút "Đã đọc" (Mark as Read) trên thẻ Đảo Động:
 * 1. Thực thi PendingIntent gốc của Messenger/Zalo/Telegram để đánh dấu đã đọc thật sự.
 * 2. Gửi ngay ACTION_ISLAND_DISMISSED về DynamicNotificationService để xóa sạch thẻ Đảo + Trung tâm thông báo
 *    và ghi mốc lastClearedAt, tuyệt đối không để thẻ bị kẹt lại sau khi đã bấm Đã đọc.
 */
class MarkReadProxyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_MARK_READ_PROXY) return
        val origPi: PendingIntent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_ORIGINAL_ACTION_PI, PendingIntent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_ORIGINAL_ACTION_PI)
        }
        try {
            origPi?.send()
        } catch (_: Throwable) {}

        val dismissIntent = Intent(DynamicNotificationService.ACTION_ISLAND_DISMISSED).apply {
            setPackage(context.packageName)
            putExtra(IslandTapActivity.EXTRA_SBN_KEY, intent.getStringExtra(IslandTapActivity.EXTRA_SBN_KEY))
            putExtra(IslandTapActivity.EXTRA_ISLAND_ID, intent.getIntExtra(IslandTapActivity.EXTRA_ISLAND_ID, -1))
            putExtra(IslandTapActivity.EXTRA_TARGET_PKG, intent.getStringExtra(IslandTapActivity.EXTRA_TARGET_PKG))
            putExtra(DynamicNotificationService.EXTRA_CANCEL_OWN_ISLAND, true)
        }
        try {
            context.sendBroadcast(dismissIntent)
        } catch (_: Throwable) {}
    }

    companion object {
        const val ACTION_MARK_READ_PROXY = "com.ltm.dynamichyper.ACTION_MARK_READ_PROXY"
        const val EXTRA_ORIGINAL_ACTION_PI = "orig_action_pi"
    }
}
