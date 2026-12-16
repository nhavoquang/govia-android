package com.nhavo.govia.android.offline

import android.content.Context
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.core.routing.packs.PackCatalog
import com.nhavo.govia.core.routing.packs.PackStore
import com.nhavo.govia.core.routing.packs.VietnamProvinces
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Downloads, updates and deletes the offline packs: one per province, and the main roads of the whole country
 * (port of iOS `OfflinePackManager`). [store] keeps them on disk. ([OfflineMapManager] still looks after the three big
 * region maps of earlier versions.)
 */
class OfflinePackManager private constructor(private val context: Context) {
    sealed class State {
        data object NotInstalled : State()
        data object Waiting : State()
        data class Downloading(val written: Long, val total: Long) : State()
        data object Unpacking : State()
        data class Installed(val version: String) : State()
        data class Failed(val message: String) : State()
    }

    data class Update(val packs: List<String>, val bytes: Long)

    val store = PackStore(File(context.noBackupFilesDir, "Valhalla/packs")) {
        ValhallaEngine.get(context).close()
        OfflinePlacesStore.get(context).close()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Two downloads at a time; the others wait. */
    private val slots = Semaphore(MAX_DOWNLOADS)
    private val jobs = ConcurrentHashMap<String, Job>()
    /** The version each running download gets. */
    private val jobCatalogs = ConcurrentHashMap<String, PackCatalog>()
    /** Failed packs, so "Retry" asks for the same version again. */
    private val failed = ConcurrentHashMap<String, PackCatalog>()

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    /** Only packs that are busy or failed; the rest comes from [store] (see [state]). */
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()

    /** The newest catalogue on the server. */
    private val _catalog = MutableStateFlow<PackCatalog?>(null)
    val catalog: StateFlow<PackCatalog?> = _catalog.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val isCheckingCatalog: StateFlow<Boolean> = _checking.asStateFlow()

    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError: StateFlow<String?> = _catalogError.asStateFlow()

    private val _bytesOnDisk = MutableStateFlow(0L)
    val bytesOnDisk: StateFlow<Long> = _bytesOnDisk.asStateFlow()

    init {
        refreshDiskUse()
    }

    // For the screens

    fun state(id: String, states: Map<String, State> = _states.value): State =
        states[id] ?: store.version(id)?.let { State.Installed(it) } ?: State.NotInstalled

    fun isInstalled(id: String): Boolean = store.version(id) != null

    val installedCount: Int get() = VietnamProvinces.all.count { isInstalled(it.id) }

    /** Sizes of a pack in the version that a download would get now. */
    fun info(id: String): PackCatalog.Pack? = downloadCatalog?.pack(id)

    /** Installed packs that have a newer version on the server. */
    val update: Update?
        get() {
            val catalog = _catalog.value ?: return null
            val ids = (listOf(PackCatalog.MAIN_ROADS_ID) + VietnamProvinces.all.map { it.id }).filter { id ->
                val version = store.version(id) ?: return@filter false
                !isBusy(id) && PackCatalog.isNewer(catalog.version, version) && catalog.pack(id) != null
            }
            return if (ids.isEmpty()) null else Update(ids, ids.sumOf { catalog.pack(it)?.sizeBytes ?: 0L })
        }

    // Actions

    suspend fun fetchCatalog() = withContext(Dispatchers.IO) {
        if (!_checking.compareAndSet(false, true)) return@withContext
        _catalogError.value = null
        try {
            val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 20_000; useCaches = false; instanceFollowRedirects = true
            }
            val text = try {
                if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
                conn.inputStream.bufferedReader().readText()
            } finally {
                conn.disconnect()
            }
            val new = PackCatalog.parse(text)
            if (new.schema != 1) {
                _catalogError.value = L(
                    "Dữ liệu bản đồ mới cần phiên bản GoVia mới hơn. Hãy cập nhật app.",
                    "The new map data needs a newer GoVia. Please update the app.",
                )
                return@withContext
            }
            _catalog.value = new
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _catalogError.value = L(
                "Chưa lấy được danh sách bản đồ. Hãy kiểm tra mạng rồi thử lại.",
                "Could not get the list of maps. Check your connection and try again.",
            )
        } finally {
            _checking.value = false
        }
    }

    fun download(id: String) {
        if (isBusy(id) || (isInstalled(id) && !failed.containsKey(id))) return
        set(id, State.Waiting)
        start(id) {
            if (!failed.containsKey(id) && downloadCatalog == null) fetchCatalog()
            val catalog = failed[id] ?: downloadCatalog
            if (catalog?.pack(id) == null) {
                set(id, State.Failed(_catalogError.value ?: L(
                    "Tỉnh này chưa có dữ liệu. Vui lòng thử lại sau.", "No data for this province yet. Please try again later.",
                )))
            } else {
                get(id, catalog)
            }
        }
    }

    /**
     * Gets the newest version of every installed pack. The old ones keep working until all of them are there: roads
     * of two versions cannot be joined.
     */
    fun updateAll() {
        val catalog = _catalog.value ?: return
        val update = update ?: return
        for (id in update.packs) {
            failed.remove(id)
            set(id, State.Waiting)
            start(id) { get(id, catalog) }
        }
    }

    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        failed.remove(id)
        clear(id)
    }

    fun delete(id: String) {
        cancel(id)
        set(id, State.Unpacking)
        scope.launch {
            try {
                store.remove(id)
                clear(id)
            } catch (e: Exception) {
                set(id, State.Failed(L(
                    "Chưa xóa được vì máy gần hết chỗ trống. Hãy dọn bớt rồi thử lại.",
                    "Could not delete: the phone is almost full. Free some space and try again.",
                )))
            }
            refreshDiskUse()
        }
    }

    fun formatBytes(bytes: Long): String = android.text.format.Formatter.formatFileSize(context, bytes)

    // Private

    /**
     * New packs join the newest installed version, so their roads fit the ones already there. (The server keeps the
     * last three versions.) With nothing installed: the newest version on the server.
     */
    private val downloadCatalog: PackCatalog?
        get() = store.sets.firstOrNull()?.catalog
            ?: jobCatalogs.values.firstOrNull()
            ?: _catalog.value

    private fun isBusy(id: String) = when (_states.value[id]) {
        State.Waiting, is State.Downloading, State.Unpacking -> true
        else -> false
    }

    private fun set(id: String, state: State) = _states.update { it + (id to state) }
    private fun clear(id: String) = _states.update { it - id }

    private fun fail(id: String, catalog: PackCatalog?, message: String) {
        if (catalog != null) failed[id] = catalog
        set(id, State.Failed(message))
    }

    private fun refreshDiskUse() {
        scope.launch { _bytesOnDisk.value = store.bytesOnDisk }
    }

    private fun start(id: String, body: suspend () -> Unit) {
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { body() }
        jobs[id] = job
        job.invokeOnCompletion {
            jobs.remove(id, job)
            jobCatalogs.remove(id)
        }
        job.start()
    }

    /** Waits for a free slot, downloads the pack, then adds it to the store. */
    private suspend fun get(id: String, catalog: PackCatalog) {
        val pack = catalog.pack(id) ?: return fail(id, catalog, L(
            "Tỉnh này chưa có dữ liệu. Vui lòng thử lại sau.", "No data for this province yet. Please try again later.",
        ))
        jobCatalogs[id] = catalog
        val file = File(context.cacheDir, "pack-${UUID.randomUUID()}.tar")
        try {
            slots.withPermit {
                // Room for the download, its unpacked tiles, and the copy of the joined tar made while adding it.
                val joined = store.sets.firstOrNull { it.version == catalog.version }?.tarFile?.length() ?: 0L
                val need = pack.sizeBytes + pack.unpackedBytes + joined + 50_000_000L
                if (context.noBackupFilesDir.usableSpace in 1 until need) {
                    val text = formatBytes(need - 50_000_000L)
                    return fail(id, catalog, L("Máy không đủ chỗ trống. Cần khoảng $text.", "Not enough free space. About $text is needed."))
                }
                set(id, State.Downloading(0, pack.sizeBytes))
                fetch(id, pack, file)
            }
            failed.remove(id)
            set(id, State.Unpacking)
            store.install(id, file, catalog)
            clear(id)
        } catch (e: CancellationException) {
            file.delete()
            throw e
        } catch (e: Exception) {
            file.delete()
            fail(id, catalog, if (e is com.nhavo.govia.core.routing.packs.BadPackFile || e is java.io.FileNotFoundException) {
                L("Gói tải về bị lỗi. Vui lòng thử lại.", "The download was damaged. Please try again.")
            } else {
                L("Tải bị gián đoạn. Vui lòng kiểm tra mạng và thử lại.", "Download interrupted. Please check your connection and retry.")
            })
        }
        refreshDiskUse()
    }

    private suspend fun fetch(id: String, pack: PackCatalog.Pack, dest: File) {
        val conn = (URL(pack.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000; readTimeout = 60_000; instanceFollowRedirects = true
        }
        try {
            // Anything but 200 is an error page, not a map.
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: pack.sizeBytes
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
                        if (written - lastReport >= 500_000) {
                            lastReport = written
                            set(id, State.Downloading(written, total))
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

    companion object {
        const val CATALOG_URL = "https://github.com/nhavoquang/govia-tiles/releases/download/offline-tiles-latest/provinces.json"
        private const val MAX_DOWNLOADS = 2

        fun name(id: String): String =
            if (id == PackCatalog.MAIN_ROADS_ID) L("Đường chính cả nước", "Main roads, whole country")
            else VietnamProvinces.province(id)?.displayName(L10n.vietnamese) ?: id

        @Volatile private var instance: OfflinePackManager? = null
        fun get(context: Context): OfflinePackManager =
            instance ?: synchronized(this) { instance ?: OfflinePackManager(context.applicationContext).also { instance = it } }
    }
}
