package com.nhavo.govia.watch.wear

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Identities for the Wear Engine link (iOS `WearEngineConfig`). The Android phone app is identified to Huawei by
 * its package name + signing certificate (no client secret like iOS); the watch app by [watchPackage] + [watchFingerprint].
 */
@OptIn(ExperimentalEncodingApi::class)
data class WearConfig(
    val watchFingerprint: String,
    val phonePackage: String = PHONE_PACKAGE,
    val watchPackage: String = WATCH_PACKAGE,
) {
    /** Names of the settings that are still empty. */
    val missing: List<String> get() = if (watchFingerprint.isBlank()) listOf("watch app fingerprint") else emptyList()

    /**
     * Ways of writing the watch fingerprint. Huawei does not say whether it wants upper- or lower-case hex or colons,
     * so the link tries each and keeps the one that works. 130 hex digits = the signing key's raw EC point
     * (04 + X + Y): the lite-wearable fingerprint is "<package>_<Base64 of that point>" (Wear Engine docs).
     */
    val fingerprintVariants: List<String>
        get() {
            val hex = watchFingerprint.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
            if (hex.length == 130) {
                val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val spki = byteArrayOf(
                    0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01,
                    0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00,
                )
                val b64 = Base64.encode(bytes)
                val b64spki = Base64.encode(spki + bytes)
                return listOf("${watchPackage}_$b64", "${watchPackage}_$b64spki", b64, b64spki)
            }
            if (hex.length != 64) return listOf(watchFingerprint)
            val upper = hex.uppercase()
            val pairs = upper.chunked(2)
            return listOf(upper, hex.lowercase(), pairs.joinToString(":")).distinct()
        }

    companion object {
        const val PHONE_PACKAGE = "com.nhavo.govia.android"
        const val WATCH_PACKAGE = "com.nhavo.govia"
    }
}
