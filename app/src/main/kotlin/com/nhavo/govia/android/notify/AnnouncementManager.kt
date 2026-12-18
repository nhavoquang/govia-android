package com.nhavo.govia.android.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nhavo.govia.android.BuildConfig
import com.nhavo.govia.android.L
import com.nhavo.govia.android.L10n
import com.nhavo.govia.android.MainActivity
import com.nhavo.govia.android.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class AnnouncementUiState(
    val enabled: Boolean = true,
    val betaChannel: Boolean = BuildConfig.DEBUG,
    val status: String = "idle",
    val lastCheckMs: Long = 0L,
    val isChecking: Boolean = false,
    val activeAnnouncement: AnnouncementItem? = null,
    val activeBitmap: Bitmap? = null,
    val isLoadingImage: Boolean = false,
)

/**
 * Zero-server, zero-Firebase broadcast announcements for GoVia Android.
 *
 * - Reads a tiny public JSON file from GitHub (`assets-store/main/govia-announcements.json`).
 * - Polls periodically in the background via AndroidX [WorkManager] (every 6 hours when online)
 *   and lightly when the app opens (throttled to 30 min).
 * - Downloads the optional HTTPS banner image with a local disk cache, posts a rich
 *   [NotificationCompat.BigPictureStyle] notification, and opens [AnnouncementSheet] on tap.
 */
object AnnouncementManager {
    const val FEED_URL = "https://govia-android-announcements.voquangnhaute.workers.dev/govia-announcements.json"
    private const val PREFS_NAME = "govia_announcements"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BETA = "beta_channel"
    private const val KEY_SEEN_IDS = "seen_ids"
    private const val KEY_STATUS = "status"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val WORK_NAME = "govia-announcements-sync"
    private const val FOREGROUND_THROTTLE_MS = 30L * 60L * 1000L
    private const val MAX_JSON_BYTES = 128 * 1024
    private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
    private const val MAX_IMAGE_PX = 1080
    private const val MAX_SEEN_IDS = 50

    const val ACTION_OPEN_ANNOUNCEMENT = "com.nhavo.govia.android.OPEN_ANNOUNCEMENT"
    private const val EXTRA_ID = "ann_id"
    private const val EXTRA_TITLE = "ann_title"
    private const val EXTRA_BODY = "ann_body"
    private const val EXTRA_IMAGE_URL = "ann_image_url"
    private const val EXTRA_ACTION_URL = "ann_action_url"
    private const val EXTRA_ACTION_LABEL = "ann_action_label"

    private const val CHANNEL_ID = "govia-announcements"
    private const val NOTIF_ID = 2001

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AnnouncementUiState())
    val state: StateFlow<AnnouncementUiState> = _state.asStateFlow()

    @Volatile private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val sp = prefs(context)
            val enabled = sp.getBoolean(KEY_ENABLED, true)
            val beta = sp.getBoolean(KEY_BETA, BuildConfig.DEBUG)
            val status = sp.getString(KEY_STATUS, "idle") ?: "idle"
            val lastCheck = sp.getLong(KEY_LAST_CHECK, 0L)
            _state.update {
                it.copy(enabled = enabled, betaChannel = beta, status = status, lastCheckMs = lastCheck)
            }
            initialized = true
        }
    }

    /** Called once onboarding is complete: schedules WorkManager and runs a throttled check. */
    fun startIfReady(context: Context) {
        val app = context.applicationContext
        init(app)
        scheduleWork(app)
        if (_state.value.enabled) {
            checkInBackground(app, force = false)
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        init(app)
        prefs(app).edit().putBoolean(KEY_ENABLED, enabled).apply()
        val newStatus = if (enabled) "enabled" else "disabled"
        prefs(app).edit().putString(KEY_STATUS, newStatus).apply()
        _state.update { it.copy(enabled = enabled, status = newStatus) }
        scheduleWork(app)
        if (enabled) {
            checkInBackground(app, force = true)
        }
    }

    fun setBetaChannel(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        init(app)
        prefs(app).edit().putBoolean(KEY_BETA, enabled).apply()
        _state.update { it.copy(betaChannel = enabled) }
    }

    fun clearSeenHistory(context: Context) {
        val app = context.applicationContext
        init(app)
        prefs(app).edit().remove(KEY_SEEN_IDS).putString(KEY_STATUS, "seen-cleared").apply()
        _state.update { it.copy(status = "seen-cleared") }
    }

    fun checkInBackground(context: Context, force: Boolean) {
        val app = context.applicationContext
        init(app)
        scope.launch { checkSync(app, force = force) }
    }

    fun dismissSheet() {
        _state.update { it.copy(activeAnnouncement = null, activeBitmap = null, isLoadingImage = false) }
    }

    fun openAnnouncement(context: Context, item: AnnouncementItem) {
        val app = context.applicationContext
        init(app)
        val cached = item.imageUrl?.let { loadCachedBitmap(app, it) }
        _state.update {
            it.copy(
                activeAnnouncement = item,
                activeBitmap = cached,
                isLoadingImage = cached == null && !item.imageUrl.isNullOrBlank(),
            )
        }
        val url = item.imageUrl
        if (cached == null && !url.isNullOrBlank()) {
            scope.launch {
                val bmp = downloadAndCacheBitmap(app, url)
                _state.update { cur ->
                    if (cur.activeAnnouncement?.id == item.id) {
                        cur.copy(activeBitmap = bmp, isLoadingImage = false)
                    } else cur
                }
            }
        }
    }

    fun handleNotificationIntent(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_OPEN_ANNOUNCEMENT) return
        val id = intent.getStringExtra(EXTRA_ID)?.trim().orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE)?.trim().orEmpty()
        val body = intent.getStringExtra(EXTRA_BODY)?.trim().orEmpty()
        if (id.isEmpty() || (title.isEmpty() && body.isEmpty())) return
        val item = AnnouncementItem(
            id = id,
            title = title,
            body = body,
            imageUrl = intent.getStringExtra(EXTRA_IMAGE_URL)?.takeIf { it.isNotBlank() },
            actionUrl = intent.getStringExtra(EXTRA_ACTION_URL)?.takeIf { it.isNotBlank() },
            actionLabel = intent.getStringExtra(EXTRA_ACTION_LABEL)?.takeIf { it.isNotBlank() },
        )
        openAnnouncement(context, item)
    }

    /** Fires an immediate local test notification (with sample or cached banner) to verify permissions & sheet tap. */
    fun sendLocalTestNotification(context: Context) {
        val app = context.applicationContext
        init(app)
        val sample = AnnouncementItem(
            id = "local-test-${System.currentTimeMillis()}",
            title = L("Kiểm tra thông báo GoVia", "GoVia Notification Test"),
            body = L(
                "Thông báo trên Android đang hoạt động tốt. Bấm vào đây để xem màn hình chi tiết thông báo.",
                "Notifications on Android are working properly. Tap here to open the announcement detail view.",
            ),
            imageUrl = null,
            channel = "beta",
        )
        showNotification(app, sample, bitmap = null)
        recordStatus(app, "local-test-sent")
    }

    /** Runs synchronously on a background thread (used by both WorkManager and foreground checks). */
    suspend fun checkSync(context: Context, force: Boolean): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        init(app)
        val sp = prefs(app)
        if (!sp.getBoolean(KEY_ENABLED, true)) {
            recordStatus(app, "disabled")
            return@withContext true
        }
        val now = System.currentTimeMillis()
        val last = sp.getLong(KEY_LAST_CHECK, 0L)
        if (!force && now - last < FOREGROUND_THROTTLE_MS) {
            return@withContext true
        }

        _state.update { it.copy(isChecking = true) }
        try {
            val (code, raw) = httpGetText(FEED_URL)
            if (code !in 200..299 || raw == null) {
                recordStatus(app, if (code > 0) "http-$code" else "network-error", updateTimestamp = true)
                return@withContext code in 400..499
            }

            val savedLang = Prefs(app).language
            val vietnamese = when (savedLang) {
                "vi" -> true
                "en" -> false
                else -> L10n.vietnamese
            }
            val items = AnnouncementFeedParser.parse(raw, vietnamese = vietnamese)
            val seen = getSeenIds(sp)
            val includeBeta = sp.getBoolean(KEY_BETA, BuildConfig.DEBUG)
            val next = AnnouncementFeedParser.pickNext(
                items = items,
                seenIds = seen,
                includeBeta = includeBeta,
                versionCode = BuildConfig.VERSION_CODE,
            )

            if (next == null) {
                recordStatus(app, "ok (${items.size} in feed, 0 new)", updateTimestamp = true)
                return@withContext true
            }

            val bmp = next.imageUrl?.let { downloadAndCacheBitmap(app, it) }
            val posted = showNotification(app, next, bmp)
            if (posted) {
                markSeen(sp, next.id)
                recordStatus(app, "notified: ${next.id}", updateTimestamp = true)
            } else {
                recordStatus(app, "permission-off (${next.id})", updateTimestamp = true)
            }
            return@withContext true
        } catch (t: Throwable) {
            recordStatus(app, "err: ${t.javaClass.simpleName}", updateTimestamp = true)
            return@withContext false
        } finally {
            _state.update { it.copy(isChecking = false) }
        }
    }

    private fun scheduleWork(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (!_state.value.enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<AnnouncementWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    private fun showNotification(context: Context, item: AnnouncementItem, bitmap: Bitmap?): Boolean {
        val mgr = NotificationManagerCompat.from(context)
        if (!mgr.areNotificationsEnabled()) return false
        ensureChannel(context)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_ANNOUNCEMENT
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_ID, item.id)
            putExtra(EXTRA_TITLE, item.title)
            putExtra(EXTRA_BODY, item.body)
            item.imageUrl?.let { putExtra(EXTRA_IMAGE_URL, it) }
            item.actionUrl?.let { putExtra(EXTRA_ACTION_URL, it) }
            item.actionLabel?.let { putExtra(EXTRA_ACTION_LABEL, it) }
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(item.title)
            .setContentText(item.body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pending)

        if (bitmap != null) {
            builder.setLargeIcon(bitmap)
                .setStyle(
                    NotificationCompat.BigPictureStyle()
                        .bigPicture(bitmap)
                        .bigLargeIcon(null as Bitmap?)
                        .setSummaryText(item.body),
                )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
        }

        return runCatching {
            mgr.notify(NOTIF_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            L("Thông báo cập nhật GoVia", "GoVia Updates"),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = L(
                "Tin cập nhật tính năng và hướng dẫn mới từ GoVia",
                "Feature updates and tips from GoVia",
            )
        }
        nm.createNotificationChannel(ch)
    }

    private fun httpGetText(urlStr: String): Pair<Int, String?> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "GoVia-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code !in 200..299) return code to null
            val bytes = readBounded(conn.inputStream, MAX_JSON_BYTES) ?: return code to null
            code to bytes.toString(Charsets.UTF_8)
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadAndCacheBitmap(context: Context, urlStr: String): Bitmap? {
        if (!urlStr.startsWith("https://", ignoreCase = true)) return null
        loadCachedBitmap(context, urlStr)?.let { return it }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "GoVia-Android/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = readBounded(conn.inputStream, MAX_IMAGE_BYTES) ?: return null
            val bmp = decodeSampledBitmap(bytes, MAX_IMAGE_PX) ?: return null
            runCatching {
                val file = cacheFileFor(context, urlStr)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
                pruneImageCache(file.parentFile)
            }
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun loadCachedBitmap(context: Context, urlStr: String): Bitmap? {
        val file = cacheFileFor(context, urlStr)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { decodeSampledBitmap(file.readBytes(), MAX_IMAGE_PX) }.getOrNull()
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (w / sample > maxDim || h / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    private fun cacheFileFor(context: Context, urlStr: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(urlStr.toByteArray(Charsets.UTF_8))
        val name = digest.take(12).joinToString("") { "%02x".format(it) } + ".img"
        return File(File(context.cacheDir, "announcements"), name)
    }

    private fun pruneImageCache(dir: File?) {
        val files = dir?.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(8).forEach { runCatching { it.delete() } }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getSeenIds(sp: android.content.SharedPreferences): Set<String> =
        sp.getStringSet(KEY_SEEN_IDS, emptySet())?.toSet() ?: emptySet()

    private fun markSeen(sp: android.content.SharedPreferences, id: String) {
        val updated = LinkedHashSet<String>()
        updated.add(id)
        for (old in getSeenIds(sp)) {
            if (updated.size >= MAX_SEEN_IDS) break
            updated.add(old)
        }
        sp.edit().putStringSet(KEY_SEEN_IDS, updated).apply()
    }

    private fun recordStatus(context: Context, text: String, updateTimestamp: Boolean = false) {
        val now = if (updateTimestamp) System.currentTimeMillis() else _state.value.lastCheckMs
        val ed = prefs(context).edit().putString(KEY_STATUS, text)
        if (updateTimestamp) ed.putLong(KEY_LAST_CHECK, now)
        ed.apply()
        _state.update { it.copy(status = text, lastCheckMs = now) }
    }
}

class AnnouncementWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ok = AnnouncementManager.checkSync(applicationContext, force = true)
        return if (ok || runAttemptCount >= 2) Result.success() else Result.retry()
    }
}
