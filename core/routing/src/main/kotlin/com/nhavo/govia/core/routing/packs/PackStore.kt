package com.nhavo.govia.core.routing.packs

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.OfflineMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.zip.GZIPInputStream
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * The installed packs on disk (port of iOS `PackStore`).
 *
 * Valhalla reads one tar file, and tiles of one build fit together, so the road tiles of all installed packs of a
 * version are kept in ONE tar: neighbouring provinces become one road network, and a tile two provinces share is
 * stored once. Tiles of different versions must never be mixed, so each version has its own folder:
 *
 *     packs/2026.12.16.7/catalog.json         the catalogue of that version
 *                        installed.json       which packs are in, and the name of the tar with their tiles
 *                        tiles-1a2b3c4d.tar
 *                        places-ha-noi.sqlite
 *
 * A change writes a new tar, then replaces installed.json, then deletes the old tar: if the app is stopped half-way,
 * the old map still works. [onChange] runs when the files in use change (close the routing engine and place files).
 * Changes run one at a time, on the caller's thread (call from a background thread).
 */
class PackStore(private val root: File, private val onChange: () -> Unit = {}) {
    /** What is installed of one version. */
    class PackSet(val directory: File, val catalog: PackCatalog, val packs: List<String>, val tarName: String) {
        /** Tiles in the tar, and all tiles the provinces have together. */
        val tiles: Set<Long> = packs.flatMap { catalog.pack(it)?.tiles ?: emptyList() }.toHashSet()
        val known: Set<Long> = (listOf(catalog.mainRoads) + catalog.provinces).flatMap { it.tiles }.toHashSet()
        val version: String get() = catalog.version
        val tarFile: File get() = File(directory, tarName)
    }

    enum class Coverage { NONE, WITH_GAPS, COMPLETE }

    private val work = Any()
    @Volatile private var loaded: List<PackSet> = load(root)

    /** Installed versions, the newest first (two only while an update is not finished). */
    val sets: List<PackSet> get() = loaded

    /** Version of an installed pack, or null. */
    fun version(id: String): String? = sets.firstOrNull { id in it.packs }?.version

    /** Place files of the installed provinces, each once. */
    val placeFiles: List<Pair<String, File>>
        get() {
            val seen = HashSet<String>()
            return sets.flatMap { set ->
                set.packs.filter { it != PackCatalog.MAIN_ROADS_ID && seen.add(it) }.map { it to placesFile(it, set.directory) }
                    .filter { it.second.isFile }
            }
        }

    /** Bytes used on the phone. */
    val bytesOnDisk: Long get() = sets.sumOf { set -> set.directory.listFiles()?.sumOf { it.length() } ?: 0L }

    fun maps(start: LatLon, end: LatLon, wanted: Coverage): List<OfflineMap> =
        sets.filter { coverage(it, start, end) == wanted }.map { OfflineMap(it.tarFile.path, hasGaps = true) }

    // Changes

    /** Adds a downloaded pack. [file] is deleted. */
    fun install(id: String, file: File, catalog: PackCatalog) = synchronized(work) {
        try {
            installNow(id, file, catalog)
        } finally {
            file.delete()
        }
    }

    fun remove(id: String) = synchronized(work) { removeNow(id) }

    private fun installNow(id: String, file: File, catalog: PackCatalog) {
        val pack = catalog.pack(id) ?: throw BadPackFile("unknown pack")
        val dir = File(root, catalog.version)
        if (!dir.isDirectory && !dir.mkdirs()) throw java.io.IOException("mkdir")
        val old = sets.firstOrNull { it.version == catalog.version }

        // The new tar: a copy of the old one with the new tiles after it.
        val tar = File(dir, "tiles-${UUID.randomUUID().toString().take(8)}.tar")
        val placesTemp = File(dir, "places.tmp")
        try {
            if (old != null) old.tarFile.copyTo(tar) else tar.createNewFile()
            val have = HashSet(old?.tiles ?: emptySet())
            FileOutputStream(tar, true).use { fos ->
                val out = fos.buffered(1 shl 20)
                RandomAccessFile(file, "r").use { input ->
                    for (entry in TarFile.entries(input)) {
                        if (entry.name == "places.sqlite.gz") {
                            input.seek(entry.offset)
                            GZIPInputStream(BoundedInput(input, entry.size.toLong())).use { gz ->
                                placesTemp.outputStream().use { gz.copyTo(it, 1 shl 16) }
                            }
                        } else if (entry.name.endsWith(".gph.gz")) {
                            val name = entry.name.dropLast(3)
                            val tile = TarFile.tileNumber(name) ?: throw BadPackFile("tile name")
                            if (!have.add(tile)) continue
                            TarFile.append(name, TarFile.gunzip(TarFile.read(entry, input)), out)
                        }
                    }
                }
                out.flush()
                fos.fd.sync()
            }
            if (!have.containsAll(pack.tiles)) throw BadPackFile("missing tiles")

            if (placesTemp.isFile) {
                onChange()
                val places = placesFile(id, dir)
                places.delete()
                if (!placesTemp.renameTo(places)) throw java.io.IOException("rename places")
            }
            if (old == null) writeAtomically(File(dir, "catalog.json"), catalog.raw)
            val packs = (old?.packs ?: emptyList()).filter { it != id } + id
            commit(PackSet(dir, old?.catalog ?: catalog, packs, tar.name))
        } catch (e: Exception) {
            tar.delete()
            placesTemp.delete()
            if (old == null) dir.deleteRecursively()
            throw e
        }
        old?.tarFile?.delete()
        dropReplacedVersions()
    }

    private fun removeNow(id: String) {
        for (set in sets.filter { id in it.packs }) {
            val left = set.packs.filter { it != id }
            if (left.isEmpty()) {
                drop(set)
                continue
            }
            val keep = left.flatMap { set.catalog.pack(it)?.tiles ?: emptyList() }.toHashSet()
            var tarName = set.tarName
            if (keep != set.tiles) {
                tarName = "tiles-${UUID.randomUUID().toString().take(8)}.tar"
                val tar = File(set.directory, tarName)
                try {
                    FileOutputStream(tar).buffered(1 shl 20).use { out ->
                        RandomAccessFile(set.tarFile, "r").use { input ->
                            for (entry in TarFile.entries(input)) {
                                val tile = TarFile.tileNumber(entry.name) ?: continue
                                if (tile in keep) TarFile.append(entry.name, TarFile.read(entry, input), out)
                            }
                        }
                    }
                } catch (e: Exception) {
                    tar.delete()
                    throw e
                }
            }
            commit(PackSet(set.directory, set.catalog, left, tarName))
            if (tarName != set.tarName) set.tarFile.delete()
            onChange()
            placesFile(id, set.directory).delete()
        }
        dropReplacedVersions()
    }

    /** From here on the app uses [set] in place of what its version had before. */
    private fun commit(set: PackSet) {
        val state = buildJsonObject {
            putJsonArray("packs") { set.packs.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            put("tar", set.tarName)
        }
        writeAtomically(File(set.directory, "installed.json"), state.toString())
        loaded = (loaded.filter { it.version != set.version } + set).sortedWith(newestFirst)
        onChange()
    }

    /** An older version goes once the newest one has all its packs. */
    private fun dropReplacedVersions() {
        val newest = sets.firstOrNull() ?: return
        for (set in sets.drop(1)) if (newest.packs.containsAll(set.packs)) drop(set)
    }

    private fun drop(set: PackSet) {
        loaded = loaded.filter { it.version != set.version }
        onChange()
        // installed.json first: without it the folder counts as not installed, also if the rest is not deleted.
        File(set.directory, "installed.json").delete()
        set.directory.deleteRecursively()
    }

    /** A view of [length] bytes of [file] from where it stands now. */
    private class BoundedInput(private val file: RandomAccessFile, private var left: Long) : java.io.InputStream() {
        override fun read(): Int = if (left <= 0) -1 else file.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = file.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    companion object {
        private val newestFirst = Comparator<PackSet> { a, b ->
            when {
                PackCatalog.isNewer(a.version, b.version) -> -1
                PackCatalog.isNewer(b.version, a.version) -> 1
                else -> 0
            }
        }

        fun placesFile(id: String, directory: File) = File(directory, "places-$id.sqlite")

        /** Number of the road tile that holds [c]. Levels: 0 main roads (4 degrees), 1 (1 degree), 2 all streets (0.25). */
        fun tile(level: Int, c: LatLon): Long {
            val perDegree = doubleArrayOf(0.25, 1.0, 4.0)[level]
            val row = ((c.lat + 90) * perDegree).toLong()
            val column = ((c.lon + 180) * perDegree).toLong()
            return level.toLong() or ((row * (360 * perDegree).toLong() + column) shl 3)
        }

        /**
         * COMPLETE: every street is there at both ends, and the main roads all the way between (a band of about 25 km
         * around the straight line); then routes are the same as with the map of the whole country. WITH_GAPS: both
         * ends are there, but main roads between are missing, so the best road may be one the phone does not know.
         */
        fun coverage(set: PackSet, start: LatLon, end: LatLon): Coverage {
            if (tile(2, start) !in set.tiles || tile(2, end) !in set.tiles) return Coverage.NONE
            val dy = end.lat - start.lat
            val dx = end.lon - start.lon
            val length = sqrt(dx * dx + dy * dy)
            val steps = maxOf(1, ceil(length / 0.05).toInt())
            val sides = if (length > 0) doubleArrayOf(0.0, -0.12, 0.12) else doubleArrayOf(0.0)
            for (i in 0..steps) {
                val t = i.toDouble() / steps
                for (side in sides) {
                    val offLat = if (length > 0) side * dx / length else 0.0
                    val offLon = if (length > 0) -side * dy / length else 0.0
                    val at = LatLon(start.lat + dy * t + offLat, start.lon + dx * t + offLon)
                    for (level in 0..1) {
                        val id = tile(level, at)
                        // A tile no pack has is sea or abroad: nothing is missing there.
                        if (id in set.known && id !in set.tiles) return Coverage.WITH_GAPS
                    }
                }
            }
            return Coverage.COMPLETE
        }

        private fun writeAtomically(file: File, text: String) {
            val temp = File(file.parentFile, file.name + ".tmp")
            FileOutputStream(temp).use { it.write(text.toByteArray()); it.fd.sync() }
            if (!temp.renameTo(file)) throw java.io.IOException("rename ${file.name}")
        }

        /** Reads what is installed, and deletes what a stopped change left behind. */
        private fun load(root: File): List<PackSet> {
            val sets = ArrayList<PackSet>()
            for (dir in root.listFiles()?.filter { it.isDirectory } ?: emptyList()) {
                val set = runCatching {
                    val state = Json.parseToJsonElement(File(dir, "installed.json").readText()).jsonObject
                    val packs = state.getValue("packs").jsonArray.map { it.jsonPrimitive.content }
                    val tar = state.getValue("tar").jsonPrimitive.content
                    val catalog = PackCatalog.parse(File(dir, "catalog.json").readText())
                    if (packs.isEmpty() || !File(dir, tar).isFile) null else PackSet(dir, catalog, packs, tar)
                }.getOrNull()
                if (set == null) {
                    dir.deleteRecursively()
                    continue
                }
                sets.add(set)
                dir.listFiles()?.forEach { f ->
                    if (f.name.endsWith(".tmp") || (f.name.endsWith(".tar") && f.name != set.tarName)) f.delete()
                }
            }
            return sets.sortedWith(newestFirst)
        }
    }
}
