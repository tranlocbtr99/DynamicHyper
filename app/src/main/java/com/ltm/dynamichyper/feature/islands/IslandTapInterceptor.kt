package com.ltm.dynamichyper.feature.islands

import android.content.Context

/**
 * Giữ stub sạch (không dùng quyền Trợ năng hay Overlay đè thanh trạng thái theo yêu cầu người dùng).
 * Mọi thẻ hoạt ảnh toàn thẻ 60/120fps được mở mượt qua `contentIntent` khi chạm thẻ Đảo hoặc từ Trang Chủ.
 */
object IslandTapInterceptor {
    fun sync(context: Context) {
        // Không gắn overlay/trợ năng xâm lấn
    }

    fun detachNow(context: Context) {
        // No-op
    }
}
