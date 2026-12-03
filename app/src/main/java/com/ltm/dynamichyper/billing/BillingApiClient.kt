package com.ltm.dynamichyper.billing

import com.google.gson.Gson
import com.ltm.dynamichyper.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object BillingApiClient {

    private val gson = Gson()
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 12_000

    private fun baseUrl(): String = BuildConfig.BILLING_BASE_URL.trimEnd('/')

    suspend fun fetchPlans(): Result<PlansResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = request("GET", "${baseUrl()}/v1/plans", null)
            gson.fromJson(raw, PlansResponse::class.java) ?: PlansResponse()
        }
    }

    suspend fun startTrial(deviceHash: String): Result<TokenResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val body = gson.toJson(mapOf("deviceHash" to deviceHash))
            val raw = request("POST", "${baseUrl()}/v1/trial/start", body)
            gson.fromJson(raw, TokenResponse::class.java) ?: TokenResponse(error = "Phản hồi rỗng")
        }
    }

    suspend fun createOrder(deviceHash: String, planType: String): Result<OrderInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = gson.toJson(mapOf("deviceHash" to deviceHash, "planType" to planType))
            val raw = request("POST", "${baseUrl()}/v1/orders/create", body)
            gson.fromJson(raw, OrderInfo::class.java) ?: OrderInfo(error = "Phản hồi rỗng")
        }
    }

    suspend fun checkOrderStatus(orderCode: String, deviceHash: String): Result<OrderStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedHash = java.net.URLEncoder.encode(deviceHash, "UTF-8")
            val raw = request("GET", "${baseUrl()}/v1/orders/$orderCode/status?deviceHash=$encodedHash", null)
            gson.fromJson(raw, OrderStatusResponse::class.java) ?: OrderStatusResponse(error = "Phản hồi rỗng")
        }
    }

    /**
     * Chuẩn hóa mã License Key khi người dùng copy-paste từ Zalo/Messenger:
     * xóa khoảng trắng/ký tự ẩn, chuyển dấu gạch dài (– — _) thành '-', viết hoa.
     */
    fun normalizeLicenseKey(raw: String): String {
        return raw
            .replace(Regex("[\\u200B-\\u200D\\uFEFF\\s]+"), "")
            .replace('–', '-')
            .replace('—', '-')
            .replace('_', '-')
            .uppercase()
    }

    suspend fun activateKey(licenseKey: String, deviceHash: String): Result<TokenResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = normalizeLicenseKey(licenseKey)
            val body = gson.toJson(mapOf("licenseKey" to cleanKey, "deviceHash" to deviceHash))
            val raw = request("POST", "${baseUrl()}/v1/license/activate", body)
            gson.fromJson(raw, TokenResponse::class.java) ?: TokenResponse(error = "Phản hồi rỗng")
        }
    }

    suspend fun refreshLicense(deviceHash: String): Result<TokenResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val body = gson.toJson(mapOf("deviceHash" to deviceHash))
            val raw = request("POST", "${baseUrl()}/v1/license/refresh", body)
            gson.fromJson(raw, TokenResponse::class.java) ?: TokenResponse(error = "Phản hồi rỗng")
        }
    }

    private fun request(method: String, urlStr: String, jsonBody: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "DynamicHyper-Android/${BuildConfig.VERSION_NAME}")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("Không thể kết nối máy chủ. Kiểm tra lại Wi-Fi / 4G rồi thử lại.", e)
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("Kết nối máy chủ quá thời gian chờ. Vui lòng thử lại.", e)
        } catch (e: java.net.ConnectException) {
            throw IllegalStateException("Không kết nối được tới máy chủ bản quyền. Vui lòng thử lại sau.", e)
        } finally {
            conn.disconnect()
        }
    }
}
