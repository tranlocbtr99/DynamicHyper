package com.ltm.dynamichyper.core

import android.content.Context
import android.os.IBinder
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentHashMap
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Móc nối trực tiếp vào Binder hệ thống (IConnectivityManager / INetworkManagementService /
 * INetworkPolicyManager / IActivityManager) thông qua ShizukuBinderWrapper để:
 * 1. Khóa tường lửa riêng trên `OEM_DENY_CHAIN = 9` (KHÔNG động vào `FIREWALL_CHAIN_STANDBY = 3` của hệ thống để tránh ảnh hưởng mạng nền app khác)
 * 2. Ghi chính sách cấm mạng nền bền vững xuống `/data/system/netpolicy.xml` qua `INetworkPolicyManager`
 * 3. Buộc dừng (`forceStopPackage`) tiến trình `com.xiaomi.xmsf` để đóng mọi kết nối TCP đang mở,
 *    đảm bảo Đảo Động vẫn hoạt động 24/7 ngay cả khi người dùng tắt hoàn toàn Tùy chọn nhà phát triển.
 */
object ShizukuHook {
    private const val TAG = "DynamicHyper:ShizukuHook"
    private const val OEM_DENY_CHAIN = 9
    private const val LEGACY_STANDBY_CHAIN = 3
    private const val POLICY_NONE = 0
    private const val POLICY_REJECT_METERED_BACKGROUND = 1

    private data class ServiceBackend(
        val serviceName: String,
        val stubClassName: String,
        val label: String
    )

    private val serviceBackends = listOf(
        ServiceBackend(
            serviceName = Context.CONNECTIVITY_SERVICE,
            stubClassName = "android.net.IConnectivityManager\$Stub",
            label = "ConnectivityManager"
        ),
        ServiceBackend(
            serviceName = "network_management",
            stubClassName = "android.os.INetworkManagementService\$Stub",
            label = "NetworkManagementService"
        )
    )

    private val hookedServiceCache = ConcurrentHashMap<String, Any>()

    data class FirewallHookResult(
        val firewallChainOk: Boolean,
        val netPolicyOk: Boolean,
        val forceStopOk: Boolean,
        val backendUsed: String
    )

    fun setPackageNetworkingEnabled(uid: Int, enabled: Boolean): Boolean {
        val res = setPackageNetworkingDetailed(uid, enabled)
        return res.firewallChainOk || res.netPolicyOk
    }

    fun setPackageNetworkingDetailed(uid: Int, enabled: Boolean): FirewallHookResult {
        val rule = if (enabled) 0 else 2
        // Chỉ sử dụng OEM_DENY_CHAIN (9) khi khóa; khi mở lại (enabled=true) dọn cả LEGACY_STANDBY_CHAIN (3) cho máy từng dùng bản cũ
        val chains = if (enabled) listOf(OEM_DENY_CHAIN, LEGACY_STANDBY_CHAIN) else listOf(OEM_DENY_CHAIN)
        var firewallChainOk = false
        var netPolicyOk = false
        var forceStopOk = false
        val backends = mutableListOf<String>()
        val failures = mutableListOf<String>()

        // 1. Khóa/mở qua IConnectivityManager trên OEM_DENY_CHAIN (9)
        try {
            val cm = getHookedConnectivityManager()
            for (chain in chains) {
                try {
                    if (!enabled && chain == OEM_DENY_CHAIN) {
                        cm.javaClass.getMethod("setFirewallChainEnabled", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                            .invoke(cm, chain, true)
                    }
                    cm.javaClass.getMethod("setUidFirewallRule", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .invoke(cm, chain, uid, rule)
                    firewallChainOk = true
                    if ("IConnectivityManager" !in backends) backends += "IConnectivityManager"
                    Log.d(TAG, "Firewall chain $chain ${if (enabled) "restored" else "blocked"} for uid=$uid via IConnectivityManager")
                } catch (_: Throwable) {}
            }
        } catch (t: Throwable) {
            failures += "IConnectivityManager: ${t.message}"
        }

        // 2. Khóa/mở qua INetworkManagementService trên OEM_DENY_CHAIN (9) (ưu tiên trên Android 13 / HyperOS 1)
        try {
            val nm = getHookedNetworkManagementService()
            for (chain in chains) {
                try {
                    if (!enabled && chain == OEM_DENY_CHAIN) {
                        nm.javaClass.getMethod("setFirewallChainEnabled", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                            .invoke(nm, chain, true)
                    }
                    try {
                        nm.javaClass.getMethod("setUidFirewallRule", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                            .invoke(nm, chain, uid, rule)
                    } catch (_: Throwable) {
                        nm.javaClass.getMethod("setFirewallUidRule", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                            .invoke(nm, chain, uid, rule)
                    }
                    firewallChainOk = true
                    if ("INetworkManagementService" !in backends) backends += "INetworkManagementService"
                    Log.d(TAG, "Firewall chain $chain ${if (enabled) "restored" else "blocked"} for uid=$uid via INetworkManagementService")
                } catch (_: Throwable) {}
            }
        } catch (t: Throwable) {
            failures += "INetworkManagementService: ${t.message}"
        }

        // 3. Ghi bền vững xuống /data/system/netpolicy.xml qua INetworkPolicyManager (chặn mạng nền có tính phí)
        try {
            val netPolicy = getHookedService(
                ServiceBackend(
                    serviceName = "netpolicy",
                    stubClassName = "android.net.INetworkPolicyManager\$Stub",
                    label = "NetworkPolicyManager"
                )
            )
            val policy = if (enabled) POLICY_NONE else POLICY_REJECT_METERED_BACKGROUND
            callMethodResilient(netPolicy, listOf("setUidPolicy"), uid, policy)
            netPolicyOk = true
            Log.d(TAG, "Persistent netpolicy setUidPolicy(uid=$uid, policy=$policy) succeeded")
        } catch (t: Throwable) {
            failures += "INetworkPolicyManager: ${t.message}"
        }

        // 4. Fallback resilient method discovery nếu firewallChainOk chưa thành công
        if (!firewallChainOk) {
            for (backend in serviceBackends) {
                try {
                    val service = getHookedService(backend)
                    if (!enabled) {
                        callMethodResilient(service, listOf("setFirewallChainEnabled"), OEM_DENY_CHAIN, true)
                    }
                    callMethodResilient(
                        service,
                        listOf("setUidFirewallRule", "setFirewallUidRule"),
                        OEM_DENY_CHAIN,
                        uid,
                        rule
                    )
                    firewallChainOk = true
                    if (backend.label !in backends) backends += backend.label
                    break
                } catch (t: Throwable) {
                    failures += "${backend.label}: ${t.message}"
                }
            }
        }

        // 5. Nếu đang khóa (enabled = false), buộc dừng ngay tiến trình com.xiaomi.xmsf qua IActivityManager
        if (!enabled) {
            forceStopOk = forceStopPackageViaBinder("com.xiaomi.xmsf")
        }

        if (!firewallChainOk && !netPolicyOk) {
            Log.e(TAG, "No compatible firewall backend found for uid=$uid. ${failures.joinToString(" || ")}")
        }
        return FirewallHookResult(
            firewallChainOk = firewallChainOk,
            netPolicyOk = netPolicyOk,
            forceStopOk = forceStopOk,
            backendUsed = backends.joinToString("+").ifBlank { "none" }
        )
    }

    /**
     * Buộc dừng gói ứng dụng trực tiếp qua IActivityManager Binder (đóng lập tức mọi socket mạng đang mở).
     */
    fun forceStopPackageViaBinder(packageName: String): Boolean {
        return try {
            val am = getHookedService(
                ServiceBackend(
                    serviceName = Context.ACTIVITY_SERVICE,
                    stubClassName = "android.app.IActivityManager\$Stub",
                    label = "ActivityManager"
                )
            )
            callMethodResilient(am, listOf("forceStopPackage"), packageName, 0)
            Log.d(TAG, "✓ forceStopPackage($packageName) via IActivityManager binder succeeded")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "forceStopPackageViaBinder($packageName) failed: ${t.message}")
            false
        }
    }

    private fun getHookedConnectivityManager(): Any {
        return getHookedService(
            ServiceBackend(
                serviceName = Context.CONNECTIVITY_SERVICE,
                stubClassName = "android.net.IConnectivityManager\$Stub",
                label = "ConnectivityManager"
            )
        )
    }

    private fun getHookedNetworkManagementService(): Any {
        return getHookedService(
            ServiceBackend(
                serviceName = "network_management",
                stubClassName = "android.os.INetworkManagementService\$Stub",
                label = "NetworkManagementService"
            )
        )
    }

    private fun getHookedService(backend: ServiceBackend): Any {
        hookedServiceCache[backend.stubClassName]?.let { return it }

        return synchronized(this) {
            hookedServiceCache[backend.stubClassName]?.let { return@synchronized it }

            val originalBinder = SystemServiceHelper.getSystemService(backend.serviceName)
                ?: throw IllegalStateException("${backend.label} binder is null")

            val wrapper: IBinder = ShizukuBinderWrapper(originalBinder)
            val stubClass = Class.forName(backend.stubClassName)
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val hooked = asInterface.invoke(null, wrapper) ?: throw IllegalStateException(
                "${backend.label}.Stub.asInterface returned null"
            )

            hookedServiceCache[backend.stubClassName] = hooked
            Log.i(TAG, "Created hooked ${backend.label} binder wrapper")
            hooked
        }
    }

    private fun callMethodResilient(target: Any, methodNames: List<String>, vararg args: Any): String {
        val methods = target.javaClass.methods.filter {
            it.name in methodNames && it.parameterCount == args.size
        }
        if (methods.isEmpty()) {
            throw NoSuchMethodException(
                "Could not find any of ${methodNames.joinToString()} with ${args.size} args on ${target.javaClass.name}"
            )
        }

        var lastError: Throwable? = null
        for (method in methods) {
            try {
                invokeMethod(target, method, args)
                return method.name
            } catch (t: Throwable) {
                lastError = t
            }
        }

        throw lastError ?: NoSuchMethodException(
            "Methods ${methodNames.joinToString()} exist on ${target.javaClass.name} but none accepted the arguments"
        )
    }

    private fun invokeMethod(target: Any, method: java.lang.reflect.Method, args: Array<out Any>) {
        method.isAccessible = true
        val adaptedArgs = Array(args.size) { index ->
            val arg = args[index]
            when (val expected = method.parameterTypes[index]) {
                Int::class.javaPrimitiveType -> when (arg) {
                    is Int -> arg
                    is Boolean -> if (arg) 1 else 0
                    is Number -> arg.toInt()
                    else -> throw IllegalArgumentException("Unsupported arg $arg for int parameter")
                }

                Boolean::class.javaPrimitiveType -> when (arg) {
                    is Boolean -> arg
                    is Number -> arg.toInt() != 0
                    else -> throw IllegalArgumentException("Unsupported arg $arg for boolean parameter")
                }

                String::class.java -> arg.toString()

                else -> if (expected.isInstance(arg)) arg
                else throw IllegalArgumentException("Arg $arg does not match ${expected.name}")
            }
        }

        try {
            method.invoke(target, *adaptedArgs)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }
}
