package com.ltm.dynamichyper.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.feature.islands.IslandTapInterceptor

/**
 * Dịch vụ Trợ năng siêu nhẹ (KHÔNG đọc nội dung màn hình, canRetrieveWindowContent=false).
 * Mục đích duy nhất: cung cấp Window Context kiểu `TYPE_ACCESSIBILITY_OVERLAY` có Z-order nằm TRÊN
 * thanh trạng thái HyperOS, giúp nhấn 1 lần vào nốt ruồi bung thẳng thẻ hoạt ảnh 60/120fps.
 */
class IslandOverlayAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DynamicHyper:A11yOverlay"

        @Volatile
        var instance: IslandOverlayAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AppLogger.i(TAG, "IslandOverlayAccessibilityService đã kết nối (Bung 1-Chạm sẵn sàng)")
        IslandTapInterceptor.sync(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không xử lý hay đọc bất kỳ sự kiện màn hình nào (0% hao pin, 100% riêng tư)
    }

    override fun onInterrupt() {
        // Không cần xử lý
    }

    override fun onUnbind(intent: Intent?): Boolean {
        IslandTapInterceptor.detachNow(this)
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        IslandTapInterceptor.detachNow(this)
        instance = null
        super.onDestroy()
    }
}
