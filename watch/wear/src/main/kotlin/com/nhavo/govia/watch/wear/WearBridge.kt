package com.nhavo.govia.watch.wear

/**
 * The few calls the transport needs from the Wear Engine SDK. The Android adapter (flavor `huawei`) implements it;
 * tests use a fake. Every call returns a Wear Engine result code (0 / 207 = ok) and may suspend for a long time:
 * the transport puts its own timeout around each one, so an SDK callback that never fires cannot freeze the app.
 */
interface WearBridge {
    /** False when this build has no Wear Engine SDK. */
    val sdkAvailable: Boolean

    /** True when Huawei Health already lets this app use the watch (permission DEVICE_MANAGER granted). */
    suspend fun isAuthorized(): Boolean

    /** Opens Huawei Health's permission page. [Pair.first] = granted, [Pair.second] = result code. */
    suspend fun authorize(): Pair<Boolean, Int>

    /** Name of the connected paired watch (the preferred one when it is connected), or null with the reason code (0 = none paired). */
    suspend fun findWatch(): Pair<String?, Int>

    /** Names of all paired watches seen by the last [findWatch]. */
    fun watchNames(): List<String> = emptyList()

    /** The watch [findWatch] picks from now on, when it is connected (null = the first connected one). */
    fun setPreferredWatch(name: String?) {}

    /** Asks whether the GoVia watch app is installed / open. */
    suspend fun pingWatchApp(): Int

    /** Sends one text message (<= 900 bytes) to the watch app, which has [watchFingerprint]. */
    suspend fun send(text: String, watchFingerprint: String): Int

    /** Detailed lines for the connection log (signing SHA-256, Huawei app versions, SDK error messages). May block. */
    fun details(): List<String> = emptyList()

    /** Listens for messages from the watch app until the process ends. Returns the registration code. */
    suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit): Int
}
