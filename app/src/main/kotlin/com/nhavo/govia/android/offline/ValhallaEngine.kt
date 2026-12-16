package com.nhavo.govia.android.offline

import android.content.Context
import android.os.Build
import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.OfflineEngine
import com.nhavo.govia.core.routing.OfflineMap
import com.nhavo.govia.core.routing.packs.PackStore
import com.nhavo.govia.core.routing.RoutingException
import com.valhalla.config.ValhallaConfigBuilder
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.config.ValhallaConfigManager
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Runs Valhalla's C++ routing engine on the phone against the downloaded maps: the joined province packs
 * ([PackStore]) or a region extract of earlier versions (valhalla-mobile, the same library and version as iOS).
 * One engine at a time, reused while the same `.tar` is asked for.
 * The library needs Android 7 (API 24) and an arm64 phone; anywhere else [isAvailable] is false and
 * routing stays online.
 */
class ValhallaEngine private constructor(private val context: Context) : OfflineEngine {
    private val offline get() = OfflineMapManager.get(context)
    private val packs get() = OfflinePackManager.get(context).store
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "govia-valhalla") }.asCoroutineDispatcher()
    private val lock = Any()
    private var engine: Valhalla? = null
    private var loadedMap: OfflineMap? = null

    /** False once the native library failed to load (unsupported phone): never tried again. */
    @Volatile private var usable = Build.VERSION.SDK_INT >= 24

    override val isAvailable: Boolean
        get() = usable && offline.preferOffline.value && (packs.sets.isNotEmpty() || offline.hasAnyInstalledRegion)

    /** iOS `OfflineMapManager.maps`: complete province packs first, then a region map that holds both ends. */
    override fun maps(start: LatLon, end: LatLon, withGaps: Boolean): List<OfflineMap> {
        if (withGaps) return packs.maps(start, end, PackStore.Coverage.WITH_GAPS)
        return packs.maps(start, end, PackStore.Coverage.COMPLETE) +
            listOfNotNull(offline.tarCovering(start, end)?.let { OfflineMap(it.absolutePath, hasGaps = false) })
    }

    override suspend fun route(requestJson: String, map: OfflineMap): String = withContext(thread) {
        ensureEngine(map).routeRaw(requestJson)
    }

    private fun ensureEngine(map: OfflineMap): Valhalla {
        synchronized(lock) {
            engine?.let { if (loadedMap == map) return it }
        }
        close()
        val tarPath = map.path
        if (!File(tarPath).isFile) throw RoutingException.NoRoute()
        val created = try {
            var config = ValhallaConfigBuilder().withTileExtract(tarPath).build()
            // Otherwise Valhalla refuses a trip between two packs that do not touch, also when main roads join them.
            if (map.hasGaps) config = config.copy(loki = config.loki?.copy(useConnectivity = false))
            // Own config file per region extract, so a new engine never rewrites the one in use. Pack tars get a new
            // name on every change: they share one file (the old engine is closed above).
            val name = if (map.hasGaps) "valhalla-packs.json" else "valhalla-${File(tarPath).nameWithoutExtension}.json"
            val manager = ValhallaConfigManager(context, com.valhalla.valhalla.files.ValhallaFile(context, name))
            Valhalla(context, config, manager)
        } catch (e: LinkageError) {
            // Native library missing for this CPU, or failed to load: stay online from now on.
            usable = false
            throw RoutingException.NoRoute()
        }
        synchronized(lock) {
            engine?.let { existing ->
                if (loadedMap == map) {
                    created.close()
                    return existing
                }
            }
            engine = created
            loadedMap = map
        }
        return created
    }

    /** Frees the engine (before a region file is replaced or deleted). */
    fun close() {
        val old = synchronized(lock) {
            val o = engine
            engine = null
            loadedMap = null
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
