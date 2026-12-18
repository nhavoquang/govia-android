package com.nhavo.govia.android.notify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** One broadcast announcement fetched from the static JSON feed on GitHub (`assets-store`). */
data class AnnouncementItem(
    val id: String,
    val title: String,
    val body: String,
    val imageUrl: String? = null,
    val channel: String = "all",
    val actionUrl: String? = null,
    val actionLabel: String? = null,
    val minVersionCode: Int? = null,
    val maxVersionCode: Int? = null,
)

/**
 * Pure-Kotlin parser and filter for `govia-announcements.json`.
 *
 * Accepts any of:
 * - a single JSON object `{ "id": "...", "title": "...", "body": "..." }`
 * - a top-level JSON array `[ { ... }, { ... } ]`
 * - an envelope object `{ "announcements": [ { ... } ] }`
 */
object AnnouncementFeedParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String, vietnamese: Boolean): List<AnnouncementItem> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
        val objects: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> {
                val list = root["announcements"] as? JsonArray
                if (list != null) list.mapNotNull { it as? JsonObject } else listOf(root)
            }
            else -> emptyList()
        }
        return objects.mapNotNull { obj -> parseOne(obj, vietnamese) }
    }

    private fun parseOne(obj: JsonObject, vietnamese: Boolean): AnnouncementItem? {
        val id = obj.str("id") ?: return null
        val titleVi = obj.str("title")
        val titleEn = obj.str("title_en")
        val bodyVi = obj.str("body")
        val bodyEn = obj.str("body_en")

        val title = (if (vietnamese) titleVi ?: titleEn else titleEn ?: titleVi).orEmpty()
        val body = (if (vietnamese) bodyVi ?: bodyEn else bodyEn ?: bodyVi).orEmpty()
        if (title.isEmpty() && body.isEmpty()) return null

        val imageUrl = obj.str("imageUrl")?.takeIf { it.startsWith("https://", ignoreCase = true) }
        val channel = obj.str("channel")?.lowercase() ?: "all"
        val actionUrl = obj.str("actionUrl")?.takeIf { it.startsWith("https://", ignoreCase = true) }
        val actionLabelVi = obj.str("actionLabel")
        val actionLabelEn = obj.str("actionLabel_en")
        val actionLabel = if (vietnamese) actionLabelVi ?: actionLabelEn else actionLabelEn ?: actionLabelVi

        return AnnouncementItem(
            id = id,
            title = title,
            body = body,
            imageUrl = imageUrl,
            channel = channel,
            actionUrl = actionUrl,
            actionLabel = actionLabel,
            minVersionCode = obj.int("minVersionCode"),
            maxVersionCode = obj.int("maxVersionCode"),
        )
    }

    /**
     * Picks the first (newest) announcement eligible for this device:
     * - not already in [seenIds]
     * - channel matches (`all`, or `beta` when [includeBeta] is true)
     * - [versionCode] falls within optional [minVersionCode]..[maxVersionCode]
     */
    fun pickNext(
        items: List<AnnouncementItem>,
        seenIds: Set<String>,
        includeBeta: Boolean,
        versionCode: Int,
    ): AnnouncementItem? {
        return items.firstOrNull { item ->
            if (item.id in seenIds) return@firstOrNull false
            val channelOk = item.channel == "all" || (includeBeta && item.channel == "beta")
            if (!channelOk) return@firstOrNull false
            val minOk = item.minVersionCode == null || versionCode >= item.minVersionCode
            val maxOk = item.maxVersionCode == null || versionCode <= item.maxVersionCode
            minOk && maxOk
        }
    }

    private fun JsonObject.str(key: String): String? {
        val el: JsonElement = this[key] ?: return null
        val prim = el as? JsonPrimitive ?: return null
        if (!prim.isString) return null
        return prim.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.int(key: String): Int? {
        val el: JsonElement = this[key] ?: return null
        val prim = el as? JsonPrimitive ?: return null
        return prim.intOrNull
    }
}
