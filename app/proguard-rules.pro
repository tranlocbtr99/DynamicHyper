# ProGuard / R8 Hardening Rules for DynamicHyper
# Copyright (c) 2026 Tran Minh Loc. All rights reserved.

-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'
-mergeinterfacesaggressively

# Giữ đúng các thành phần bắt buộc của Android Manifest & AIDL
-keep public class * extends android.app.Application
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.service.notification.NotificationListenerService
-keep public class * extends android.service.quicksettings.TileService
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider

# Giữ AIDL & Shizuku privileged IPC
-keep class com.ltm.dynamichyper.core.PrivilegedServiceImpl { *; }
-keep class com.ltm.dynamichyper.core.IPrivilegedService { *; }
-keep class com.ltm.dynamichyper.core.IPrivilegedService$* { *; }

# Giữ đúng các class được đánh dấu @Keep (Gson DTOs)
-keep @androidx.annotation.Keep class * { *; }

# Thư viện bên thứ ba cần giữ reflection
-keep class io.github.d4viddf.hyperisland_kit.** { *; }
-keep class com.google.gson.** { *; }
-keep class dev.chrisbanes.haze.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn dev.chrisbanes.haze.**

# Gỡ bỏ Log.v và Log.d trong bản Release để hạn chế rò rỉ luồng chạy
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
