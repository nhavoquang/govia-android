package com.nhavo.govia.android.offline

import android.content.Context
import android.os.Build
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.OfflineEngine
import com.nhavo.govia.core.routing.RoutingException
import com.valhalla.config.ValhallaConfigBuilder
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.config.ValhallaConfigManager
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Runs Valhalla's C++ routing engine on the phone against a downloaded region extract (valhalla-mobile,
 * the same library and version as iOS). One engine at a time, reused while the same `.tar` is asked for.
 * The library needs Android 7 (API 24) and an arm64 phone; anywhere else [isAvailable] is false and
 * routing stays online.
 */
class ValhallaEngine private constructor(private val context: Context) : OfflineEngine {
    private val offline get() = OfflineMapManager.get(context)
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "govia-valhalla") }.asCoroutineDispatcher()
    private val lock = Any()
    private var engine: Valhalla? = null
    private var loadedTar: String? = null

    /** False once the native library failed to load (unsupported phone): never tried again. */
    @Volatile private var usable = Build.VERSION.SDK_INT >= 24

    override val isAvailable: Boolean
        get() = usable && offline.preferOffline.value && offline.hasAnyInstalledRegion

    override fun tarCovering(start: LatLon, end: LatLon): String? = offline.tarCovering(start, end)?.absolutePath

    override suspend fun route(requestJson: String, tarPath: String): String = withContext(thread) {
        ensureEngine(tarPath).routeRaw(requestJson)
    }

    private fun ensureEngine(tarPath: String): Valhalla {
        synchronized(lock) {
            engine?.let { if (loadedTar == tarPath) return it }
        }
        close()
        if (!File(tarPath).isFile) throw RoutingException.NoRoute()
        val created = try {
            val config = ValhallaConfigBuilder().withTileExtract(tarPath).build()
            // Own config file per extract, so a new engine never rewrites the one in use.
            val manager = ValhallaConfigManager(
                context, com.valhalla.valhalla.files.ValhallaFile(context, "valhalla-${File(tarPath).nameWithoutExtension}.json"),
            )
            Valhalla(context, config, manager)
        } catch (e: LinkageError) {
            // Native library missing for this CPU, or failed to load: stay online from now on.
            usable = false
            throw RoutingException.NoRoute()
        }
        synchronized(lock) {
            engine?.let { existing ->
                if (loadedTar == tarPath) {
                    created.close()
                    return existing
                }
            }
            engine = created
            loadedTar = tarPath
        }
        return created
    }

    /** Frees the engine (before a region file is replaced or deleted). */
    fun close() {
        val old = synchronized(lock) {
            val o = engine
            engine = null
            loadedTar = null
            o
        }
        old?.close()
    }

    companion object {
        @Volatile private var instance: ValhallaEngine? = null
        fun get(context: Context): ValhallaEngine =
            instance ?: synchronized(this) { instance ?: ValhallaEngine(context.applicationContext).also { instance = it } }
    }
}
