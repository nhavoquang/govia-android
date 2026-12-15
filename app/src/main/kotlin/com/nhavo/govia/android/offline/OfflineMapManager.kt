package com.nhavo.govia.android.offline

import android.content.Context
import android.text.format.Formatter
import com.nhavo.govia.android.L
import com.nhavo.govia.core.model.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Downloads, updates and deletes the Vietnam offline routing regions (North, Central & Highlands, South):
 * Valhalla tile extracts from the govia-tiles release, kept in `noBackupFilesDir/Valhalla` (port of iOS
 * `OfflineMapManager`; iOS keeps them in Application Support, excluded from backup).
 */
class OfflineMapManager private constructor(private val context: Context) {
    enum class Region(val raw: String, val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double) {
        // Overlapping bounds matching the build script so border trips stay covered.
        NORTH("north", 19.2, 23.6, 102.0, 109.6),
        CENTRAL("central", 11.5, 20.0, 102.0, 109.6),
        SOUTH("south", 8.3, 12.6, 102.0, 109.6);

        val displayName: String
            get() = when (this) {
                NORTH -> L("Miền Bắc", "Northern Vietnam")
                CENTRAL -> L("Miền Trung & Tây Nguyên", "Central & Highlands")
                SOUTH -> L("Miền Nam", "Southern Vietnam")
            }

        val defaultSubtitle: String
            get() = when (this) {
                NORTH -> L("Hà Nội, Hải Phòng, Quảng Ninh, Thanh Hóa…", "Hanoi, Hai Phong, Quang Ninh, Thanh Hoa…")
                CENTRAL -> L("Đà Nẵng, Huế, Nha Trang, Đà Lạt…", "Da Nang, Hue, Nha Trang, Da Lat…")
                SOUTH -> L("TP.HCM, Bình Dương, Vũng Tàu, Cần Thơ…", "HCMC, Binh Duong, Vung Tau, Can Tho…")
            }

        fun contains(c: LatLon) = c.lat in minLat..maxLat && c.lon in minLon..maxLon
    }

    /** [placesUrl] / [placesSizeBytes]: the region's place-search file (OfflinePlaces); null in older manifests. */
    data class RegionInfo(
        val id: String, val name: String, val subtitle: String?, val sizeBytes: Long, val url: String,
        val placesUrl: String? = null, val placesSizeBytes: Long = 0,
    )
    /** [placesRelease]: Overture release the place files were built from; a newer one is downloaded for installed regions. */
    data class Manifest(val version: String, val regions: List<RegionInfo>, val placesRelease: String? = null)

    sealed class RegionState {
        data object NotInstalled : RegionState()
        data object Checking : RegionState()
        data class Downloading(val progress: Double, val written: Long, val total: Long) : RegionState()
        data class Installed(val version: String, val sizeBytes: Long) : RegionState()
        data class Failed(val message: String) : RegionState()
    }

    private val sp = context.getSharedPreferences("govia", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = java.util.concurrent.ConcurrentHashMap<Region, Job>()

    private val _states = MutableStateFlow(Region.entries.associateWith { diskState(it) })
    val states: StateFlow<Map<Region, RegionState>> = _states.asStateFlow()

    private val _manifest = MutableStateFlow<Manifest?>(null)
    val manifest: StateFlow<Manifest?> = _manifest.asStateFlow()

    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError.asStateFlow()

    private val _preferOffline = MutableStateFlow(sp.getBoolean(PREFER_KEY, true))
    val preferOffline: StateFlow<Boolean> = _preferOffline.asStateFlow()

    fun setPreferOffline(on: Boolean) {
        sp.edit().putBoolean(PREFER_KEY, on).apply()
        _preferOffline.value = on
    }

    val directory: File get() = File(context.noBackupFilesDir, "Valhalla")
    fun tarFile(region: Region) = File(directory, "vietnam-${region.raw}.tar")
    fun placesFile(region: Region) = File(directory, "places-${region.raw}.sqlite")
    private val placesDownloading = java.util.concurrent.ConcurrentHashMap.newKeySet<Region>()
    private fun placesKey(region: Region) = "offline.places.${region.raw}.release"

    fun isInstalledOnDisk(region: Region): Boolean = tarFile(region).let { it.isFile && it.length() > 1_000_000 }
    val hasAnyInstalledRegion: Boolean get() = Region.entries.any { isInstalledOnDisk(it) }

    /** The installed region extract that covers both [start] and [end], or null. */
    fun tarCovering(start: LatLon, end: LatLon): File? =
        Region.entries.firstOrNull { isInstalledOnDisk(it) && it.contains(start) && it.contains(end) }?.let(::tarFile)

    fun info(region: Region): RegionInfo? = _manifest.value?.regions?.firstOrNull { it.id == region.raw }

    fun hasUpdate(region: Region): Boolean {
        val st = _states.value[region] as? RegionState.Installed ?: return false
        val remote = _manifest.value?.version?.takeIf { it.isNotEmpty() } ?: return false
        return remote != st.version
    }

    private fun versionKey(region: Region) = "offline.valhalla.${region.raw}.version"

    private fun diskState(region: Region): RegionState =
        if (isInstalledOnDisk(region)) {
            RegionState.Installed(sp.getString(versionKey(region), null) ?: L("Đã tải", "Downloaded"), tarFile(region).length())
        } else {
            RegionState.NotInstalled
        }

    private fun set(region: Region, state: RegionState) = _states.update { it + (region to state) }

    private fun refresh(region: Region) {
        if (jobs[region]?.isActive == true) return
        set(region, diskState(region))
    }

    suspend fun fetchCatalog() = withContext(Dispatchers.IO) {
        _catalogError.value = null
        try {
            val conn = (URL(MANIFEST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 20_000; useCaches = false
            }
            try {
                if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
                val root = JSONObject(conn.inputStream.bufferedReader().readText())
                val arr = root.getJSONArray("regions")
                val regions = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    RegionInfo(
                        o.getString("id"), o.getString("name"), o.optString("subtitle").ifEmpty { null }, o.getLong("sizeBytes"), o.getString("url"),
                        o.optString("placesUrl").ifEmpty { null }, o.optLong("placesSizeBytes", 0),
                    )
                }
                _manifest.value = Manifest(root.getString("version"), regions, root.optString("placesRelease").ifEmpty { null })
                updatePlaces()
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            _catalogError.value = L(
                "Dữ liệu bản đồ đang được chuẩn bị. Vui lòng thử lại sau ít phút.",
                "Offline map data is being prepared. Please try again shortly.",
            )
        }
    }

    fun startDownload(region: Region) {
        if (jobs[region]?.isActive == true) return
        set(region, RegionState.Checking)
        jobs[region] = scope.launch {
            if (info(region) == null) fetchCatalog()
            val item = info(region)
            if (item == null) {
                set(region, RegionState.Failed(_catalogError.value ?: L(
                    "Không thể tải dữ liệu khu vực này lúc này. Vui lòng thử lại sau.",
                    "Unable to download this region right now. Please try again later.",
                )))
                return@launch
            }
            set(region, RegionState.Downloading(0.0, 0, item.sizeBytes))
            val staging = File(context.cacheDir, "vietnam-region-${UUID.randomUUID()}.tar")
            try {
                download(item, staging, region)
                finish(region, staging)
            } catch (e: kotlinx.coroutines.CancellationException) {
                staging.delete()
                set(region, diskState(region))
                throw e
            } catch (e: Exception) {
                staging.delete()
                set(region, RegionState.Failed(L(
                    "Tải bị gián đoạn. Vui lòng kiểm tra mạng và thử lại.",
                    "Download interrupted. Please check your connection and retry.",
                )))
            }
        }
    }

    private suspend fun download(item: RegionInfo, dest: File, region: Region) {
        val conn = (URL(item.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000; readTimeout = 60_000; instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val expected = conn.contentLengthLong.takeIf { it > 0 } ?: item.sizeBytes
            // The file is written to the cache first and then moved: refuse early when the phone has no room for it.
            if (context.cacheDir.usableSpace < expected + 50_000_000L) throw java.io.IOException("not enough free space")
            var written = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (written - lastReport >= 2_000_000) {
                            lastReport = written
                            val p = if (expected > 0) (written.toDouble() / expected).coerceIn(0.0, 1.0) else 0.0
                            set(region, RegionState.Downloading(p, written, expected))
                        }
                    }
                }
            }
            // A connection that ended early must not be installed as a (broken) map.
            if (conn.contentLengthLong > 0 && written != conn.contentLengthLong) throw java.io.IOException("incomplete download")
        } finally {
            conn.disconnect()
        }
    }

    private fun finish(region: Region, staging: File) {
        try {
            directory.mkdirs()
            ValhallaEngine.get(context).close()
            val dest = tarFile(region)
            if (dest.exists()) dest.delete()
            if (!staging.renameTo(dest)) {
                staging.copyTo(dest, overwrite = true)
                staging.delete()
            }
            val version = _manifest.value?.version ?: SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date())
            sp.edit().putString(versionKey(region), version).apply()
            set(region, diskState(region))
            updatePlaces()
        } catch (e: Exception) {
            staging.delete()
            set(region, RegionState.Failed(L(
                "Lưu bản đồ thất bại. Kiểm tra dung lượng trống trên máy.",
                "Could not save map. Please check available device storage.",
            )))
        }
    }

    fun cancelDownload(region: Region) {
        jobs.remove(region)?.cancel()
        refresh(region)
    }

    fun deleteRegion(region: Region) {
        cancelDownload(region)
        ValhallaEngine.get(context).close()
        tarFile(region).delete()
        OfflinePlacesStore.get(context).close()
        placesFile(region).delete()
        sp.edit().remove(versionKey(region)).remove(placesKey(region)).apply()
        set(region, RegionState.NotInstalled)
    }

    /**
     * Downloads the place file of every installed region that has none or an older one. Quietly: the map works
     * without it, and the next catalog check tries again.
     */
    private fun updatePlaces() {
        val manifest = _manifest.value ?: return
        for (region in Region.entries) {
            if (!isInstalledOnDisk(region) || !placesDownloading.add(region)) continue
            val url = info(region)?.placesUrl
            val release = manifest.placesRelease ?: manifest.version
            val current = placesFile(region).let { it.isFile && it.length() > 1_000_000 } && sp.getString(placesKey(region), null) == release
            if (url == null || current) { placesDownloading.remove(region); continue }
            scope.launch {
                try {
                    downloadPlaces(region, url, release)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Quiet: searching still works with Photon and Nominatim.
                } finally {
                    placesDownloading.remove(region)
                }
            }
        }
    }

    private fun downloadPlaces(region: Region, url: String, release: String) {
        val staging = File(context.cacheDir, "places-${region.raw}-${UUID.randomUUID()}.sqlite")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000; readTimeout = 60_000; instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode != 200) return
            val expected = conn.contentLengthLong
            if (context.cacheDir.usableSpace < maxOf(expected, 0L) * 2 + 50_000_000L) return
            var written = 0L
            conn.inputStream.use { input -> staging.outputStream().use { out -> written = input.copyTo(out) } }
            if (expected > 0 && written != expected) return
            // Only a real SQLite file replaces the old one.
            val head = ByteArray(16)
            staging.inputStream().use { if (it.read(head) != 16) return }
            if (String(head, Charsets.ISO_8859_1) != "SQLite format 3\u0000") return
            directory.mkdirs()
            OfflinePlacesStore.get(context).close()
            val dest = placesFile(region)
            if (dest.exists()) dest.delete()
            if (!staging.renameTo(dest)) staging.copyTo(dest, overwrite = true)
            sp.edit().putString(placesKey(region), release).apply()
        } finally {
            conn.disconnect()
            staging.delete()
        }
    }

    fun formatBytes(bytes: Long): String = Formatter.formatFileSize(context, bytes)

    companion object {
        const val MANIFEST_URL = "https://github.com/nhavoquang/govia-tiles/releases/download/offline-tiles-latest/manifest.json"
        private const val PREFER_KEY = "offline.valhalla.preferOffline"

        @Volatile private var instance: OfflineMapManager? = null
        fun get(context: Context): OfflineMapManager =
            instance ?: synchronized(this) { instance ?: OfflineMapManager(context.applicationContext).also { instance = it } }
    }
}
