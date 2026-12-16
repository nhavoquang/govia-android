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
 * registered certificate (SHA-256 3C:08:1B:19... local .jks, or the Play App Signing key DB:60:8F:FB...).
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

    private fun codeOf(e: Exception?): Int = (e as? WearEngineException)?.errorCode ?: -1

    /** Suspends until the SDK task ends: (value, 0) on success, (null, error code) on failure. */
    private suspend fun <T> Task<T>.awaitResult(): Pair<T?, Int> = suspendCancellableCoroutine { c ->
        addOnSuccessListener { v -> if (c.isActive) c.resume(v to 0) }
        addOnFailureListener { e -> if (c.isActive) c.resume(null to codeOf(e)) }
    }

    override suspend fun isAuthorized(): Boolean =
        authClient.checkPermission(Permission.DEVICE_MANAGER).awaitResult().first == true

    override suspend fun authorize(): Pair<Boolean, Int> = suspendCancellableCoroutine { c ->
        val cb = object : AuthCallback {
            override fun onOk(permissions: Array<out Permission>?) { if (c.isActive) c.resume(true to 0) }
            override fun onCancel() { if (c.isActive) c.resume(false to 0) }
        }
        authClient.requestPermission(cb, Permission.DEVICE_MANAGER)
            .addOnFailureListener { e -> if (c.isActive) c.resume(false to codeOf(e)) }
    }

    override suspend fun findWatch(): Pair<String?, Int> {
        val (list, code) = deviceClient.bondedDevices.awaitResult()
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
                .addOnFailureListener { e -> if (c.isActive) c.resume(codeOf(e)) }
        }
    }

    override suspend fun send(text: String, watchFingerprint: String): Int {
        val d = device ?: return 4
        p2pClient.setPeerFingerPrint(watchFingerprint)
        val msg = Message.Builder().setPayload(text.toByteArray(Charsets.UTF_8)).build()
        return suspendCancellableCoroutine { c ->
            val cb = object : SendCallback {
                override fun onSendResult(resultCode: Int) { if (c.isActive) c.resume(resultCode) }
                override fun onSendProgress(progress: Long) {}
            }
            p2pClient.send(d, msg, cb).addOnFailureListener { e -> if (c.isActive) c.resume(codeOf(e)) }
        }
    }

    override suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit): Int {
        val d = device ?: return 4
        p2pClient.setPeerFingerPrint(watchFingerprint)
        receiver?.let { runCatching { p2pClient.unregisterReceiver(it) } }
        val r = Receiver { m -> m.data?.let { onMessage(String(it, Charsets.UTF_8)) } }
        receiver = r
        return p2pClient.registerReceiver(d, r).awaitResult().second
    }

    private companion object { const val PREFERRED = "preferredWatchName" }
}
