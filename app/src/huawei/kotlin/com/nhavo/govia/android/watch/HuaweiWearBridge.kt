package com.nhavo.govia.android.watch

import android.content.Context
import com.huawei.hmf.tasks.Task
import com.huawei.wearengine.HiWear
import com.huawei.wearengine.auth.AuthCallback
import com.huawei.wearengine.auth.Permission
import com.huawei.wearengine.WearEngineException
import com.huawei.wearengine.device.Device
import com.huawei.wearengine.p2p.Message
import com.huawei.wearengine.p2p.PingCallback
import com.huawei.wearengine.p2p.Receiver
import com.huawei.wearengine.p2p.SendCallback
import com.nhavo.govia.watch.wear.WearBridge
import com.nhavo.govia.watch.wear.WearConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Adapter between [WearBridge] and the Huawei Wear Engine SDK (com.huawei.hms:wearengine 5.0.1.302).
 * Every call returns a Wear Engine result code (0 / 207 = ok); SDK exceptions are turned into their error code.
 * UNVERIFIED on a real phone + watch: it needs Huawei's approval of app 120170551 and a build signed with a
 * registered certificate (SHA-256 3C:08:1B:19... local .jks, or the Play App Signing key 2A:4E:3A:74...; DB:60:8F:FB... is the old one).
 */
class HuaweiWearBridge(context: Context) : WearBridge {
    private val authClient = HiWear.getAuthClient(context)
    private val deviceClient = HiWear.getDeviceClient(context)
    private val p2pClient = HiWear.getP2pClient(context).apply { setPeerPkgName(WearConfig.WATCH_PACKAGE) }

    @Volatile private var device: Device? = null
    @Volatile private var names: List<String> = emptyList()
    /** Watch picked by the user when several are paired (iOS `govia.preferredWatchName`). */
    private val prefs = context.getSharedPreferences("govia-wear", Context.MODE_PRIVATE)
    @Volatile private var receiver: Receiver? = null

    override val sdkAvailable = true

    private val appContext = context.applicationContext
    /** Recent SDK failures with Huawei's own message (the log on iOS shows these from the SDK itself). */
    private val errors = java.util.concurrent.ConcurrentLinkedDeque<String>()

    private fun codeOf(e: Exception?, where: String = "?"): Int {
        val code = (e as? WearEngineException)?.errorCode ?: -1
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        errors.addLast("$t $where: mã $code ${e?.javaClass?.simpleName ?: ""} ${e?.message ?: ""}".trim())
        while (errors.size > 20) errors.pollFirst()
        return code
    }

    /** Suspends until the SDK task ends: (value, 0) on success, (null, error code) on failure. */
    private suspend fun <T> Task<T>.awaitResult(where: String): Pair<T?, Int> = suspendCancellableCoroutine { c ->
        addOnSuccessListener { v -> if (c.isActive) c.resume(v to 0) }
        addOnFailureListener { e -> if (c.isActive) c.resume(null to codeOf(e, where)) }
    }

    override suspend fun isAuthorized(): Boolean =
        authClient.checkPermission(Permission.DEVICE_MANAGER).awaitResult("checkPermission").first == true

    override suspend fun authorize(): Pair<Boolean, Int> = suspendCancellableCoroutine { c ->
        val cb = object : AuthCallback {
            override fun onOk(permissions: Array<out Permission>?) { if (c.isActive) c.resume(true to 0) }
            override fun onCancel() { if (c.isActive) c.resume(false to 0) }
        }
        authClient.requestPermission(cb, Permission.DEVICE_MANAGER)
            .addOnFailureListener { e -> if (c.isActive) c.resume(false to codeOf(e, "requestPermission")) }
    }

    override suspend fun findWatch(): Pair<String?, Int> {
        val (list, code) = deviceClient.bondedDevices.awaitResult("getBondedDevices")
        if (list == null) return null to code
        names = list.mapNotNull { it.name }.distinct()
        val preferred = prefs.getString(PREFERRED, null)
        val d = list.firstOrNull { it.isConnected && it.name == preferred } ?: list.firstOrNull { it.isConnected }
        device = d
        return d?.name to 0
    }

    override fun watchNames(): List<String> = names

    override fun setPreferredWatch(name: String?) {
        prefs.edit().putString(PREFERRED, name).apply()
    }

    override suspend fun pingWatchApp(): Int {
        val d = device ?: return 4
        return suspendCancellableCoroutine { c ->
            p2pClient.ping(d, PingCallback { code -> if (c.isActive) c.resume(code) })
                .addOnFailureListener { e -> if (c.isActive) c.resume(codeOf(e, "ping")) }
        }
    }

    override suspend fun send(text: String, watchFingerprint: String): Int {
        val d = device ?: return 4
        p2pClient.setPeerFingerPrint(watchFingerprint)
        val msg = Message.Builder().setPayload(withPeer(text).toByteArray(Charsets.UTF_8)).build()
        return suspendCancellableCoroutine { c ->
            val cb = object : SendCallback {
                override fun onSendResult(resultCode: Int) { if (c.isActive) c.resume(resultCode) }
                override fun onSendProgress(progress: Long) {}
            }
            p2pClient.send(d, msg, cb).addOnFailureListener { e -> if (c.isActive) c.resume(codeOf(e, "send")) }
        }
    }

    /**
     * Which phone app this is for the watch (its PEERS list: 1 = local .jks 3C:08..., 2 = Play key 2A:4E...). Huawei does
     * not tell the watch who sent a message, so `cfg` says it and the watch answers this app (2026-12-17).
     */
    private val peerNo: Int by lazy {
        val shas = runCatching { signingSha256(appContext.packageName) }.getOrDefault(emptyList())
        when {
            shas.any { it.startsWith("3C:08:1B:19") } -> 1
            shas.any { it.startsWith("2A:4E:3A:74") } -> 2
            else -> -1
        }
    }

    private fun withPeer(text: String): String =
        if (peerNo >= 0 && text.startsWith(CFG)) text.replaceFirst(CFG, "$CFG\"pf\":$peerNo,") else text

    override suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit): Int {
        val d = device ?: return 4
        p2pClient.setPeerFingerPrint(watchFingerprint)
        receiver?.let { runCatching { p2pClient.unregisterReceiver(it) } }
        val r = Receiver { m -> m.data?.let { onMessage(String(it, Charsets.UTF_8)) } }
        receiver = r
        return p2pClient.registerReceiver(d, r).awaitResult("registerReceiver").second
    }

    override fun details(): List<String> {
        val out = mutableListOf<String>()
        val pm = appContext.packageManager
        val pkg = appContext.packageName
        fun version(p: String): String = runCatching {
            val i = pm.getPackageInfo(p, 0)
            @Suppress("DEPRECATION") val vc = if (android.os.Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
            "${i.versionName} ($vc)"
        }.getOrDefault("chưa cài")
        out += "app: $pkg ${version(pkg)}"
        out += "app ký bằng SHA-256: " + runCatching { signingSha256(pkg).joinToString(" | ") }.getOrElse { "lỗi ${it.message}" }
        out += "(AGC app 120170551 phải có đúng SHA-256 này)"
        out += "Huawei Health: ${version("com.huawei.health")}"
        out += "HMS Core: ${version("com.huawei.hwid")}"
        out += "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        out += "đồng hồ đã ghép: " + names.joinToString().ifEmpty { "(chưa đọc được)" } + ", đang dùng: ${device?.name ?: "-"}"
        out += "app trên đồng hồ: ${WearConfig.WATCH_PACKAGE}"
        out += "lỗi SDK gần đây:"
        out += errors.toList().ifEmpty { listOf("(không có)") }
        out += "log SDK (logcat của app):"
        out += sdkLogcat().ifEmpty { listOf("(không có)") }
        return out
    }

    private fun signingSha256(pkg: String): List<String> {
        val pm = appContext.packageManager
        val sigs: Array<android.content.pm.Signature> = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            (if (info == null) null else if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory) ?: emptyArray()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        }
        return sigs.map { s ->
            java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
                .joinToString(":") { "%02X".format(it) }
        }
    }

    /** This app's own logcat lines from the Wear Engine SDK (an app may read its own process's log). */
    private fun sdkLogcat(): List<String> = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}", "-t", "400")
            .redirectErrorStream(true).start()
        val lines = p.inputStream.bufferedReader().readLines()
        p.destroy()
        lines.filter { l -> SDK_TAGS.any { l.contains(it, ignoreCase = true) } }.takeLast(80)
    }.getOrElse { listOf("không đọc được logcat: ${it.message}") }

    private companion object {
        const val PREFERRED = "preferredWatchName"
        const val CFG = "{\"t\":\"cfg\","
        val SDK_TAGS = listOf("wearengine", "HiWear", "WearEngine", "P2p", "DeviceClient", "AuthClient", "hms", "Health")
    }
}
