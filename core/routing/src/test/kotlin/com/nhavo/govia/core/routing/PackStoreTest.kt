package com.nhavo.govia.core.routing

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.routing.packs.PackCatalog
import com.nhavo.govia.core.routing.packs.PackStore
import com.nhavo.govia.core.routing.packs.TarFile
import com.nhavo.govia.core.routing.packs.VietnamProvinces
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackStoreTest {
    private val hanoi = LatLon(21.0285, 105.8542)
    private val haiPhong = LatLon(20.8449, 106.6881)
    private val saigon = LatLon(10.7769, 106.7009)

    private fun name(tile: Long): String {
        val level = (tile and 7).toInt()
        val id = (tile shr 3).toString().padStart(9, '0')
        return "$level/${id.substring(0, 3)}/${id.substring(3, 6)}/${id.substring(6)}.gph"
    }

    private fun gz(data: ByteArray): ByteArray =
        ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(data) } }.toByteArray()

    /** A pack file as govia-tiles makes it: gzipped tiles (+ a gzipped place file). */
    private fun packFile(dir: File, tiles: List<Long>, places: ByteArray?): File {
        val file = File(dir, "pack-${tiles.hashCode()}.tar")
        file.outputStream().use { out ->
            for (t in tiles) TarFile.append(name(t) + ".gz", gz("tile $t".toByteArray()), out)
            if (places != null) TarFile.append("places.sqlite.gz", gz(places), out)
            out.write(ByteArray(1024))
        }
        return file
    }

    private fun catalogJson(version: String, packs: Map<String, List<Long>>, main: List<Long>): String {
        fun pack(id: String?, tiles: List<Long>) = buildString {
            append("{")
            if (id != null) append("\"id\":\"$id\",")
            append("\"url\":\"https://x/$id.tar\",\"sizeBytes\":10,\"tilesBytes\":20,\"placesBytes\":5,\"tiles\":${tiles.joinToString(",", "[", "]")}}")
        }
        return "{\"schema\":1,\"version\":\"$version\",\"mainRoads\":${pack(null, main)},\"provinces\":" +
            packs.entries.joinToString(",", "[", "]") { pack(it.key, it.value) } + "}"
    }

    private fun tilesAround(vararg points: LatLon): List<Long> = points.flatMap { p -> (0..2).map { PackStore.tile(it, p) } }.distinct()

    @Test fun catalogAndVersions() {
        val c = PackCatalog.parse(catalogJson("2026.12.16.6", mapOf("ha-noi" to listOf(1L, 2L)), listOf(3L)))
        assertEquals(1, c.schema)
        assertEquals(listOf(1L, 2L), c.pack("ha-noi")!!.tiles)
        assertEquals(listOf(3L), c.pack(PackCatalog.MAIN_ROADS_ID)!!.tiles)
        assertEquals(25L, c.pack("ha-noi")!!.unpackedBytes)
        assertTrue(PackCatalog.isNewer("2026.12.16.8", "2026.12.16.7"))
        assertTrue(PackCatalog.isNewer("2026.12.16.10", "2026.12.16.9"))
        assertFalse(PackCatalog.isNewer("2026.12.16.7", "2026.12.16.7"))
        assertFalse(PackCatalog.isNewer("2026.12.6.9", "2026.12.16.1"))
    }

    @Test fun tarAndTileNames() {
        assertEquals(2L or (581466L shl 3), TarFile.tileNumber("2/000/581/466.gph"))
        assertNull(TarFile.tileNumber("places.sqlite"))
        assertNull(TarFile.tileNumber("3/000/000/001.gph"))
        val dir = Files.createTempDirectory("tar").toFile()
        val f = File(dir, "a.tar")
        f.outputStream().use { TarFile.append("1/000/000/007.gph", ByteArray(700) { it.toByte() }, it) }
        RandomAccessFile(f, "r").use { r ->
            val e = TarFile.entries(r).single()
            assertEquals("1/000/000/007.gph", e.name)
            assertEquals(700, TarFile.read(e, r).size)
            assertEquals(5.toByte(), TarFile.read(e, r)[5])
        }
        dir.deleteRecursively()
    }

    @Test fun provincesFromTheApp() {
        assertEquals(34, VietnamProvinces.all.size)
        assertEquals(3, VietnamProvinces.regions.size)
        assertEquals("ha-noi", VietnamProvinces.provinceAt(hanoi)?.id)
        assertEquals("north", VietnamProvinces.provinceAt(haiPhong)?.region)
        assertEquals("south", VietnamProvinces.provinceAt(saigon)?.region)
        assertNull(VietnamProvinces.provinceAt(LatLon(48.85, 2.35)))
        val ninhBinh = VietnamProvinces.province("ninh-binh")!!
        assertTrue(ninhBinh.matches("nam dinh"))
        assertEquals("Gồm Hà Nam, Nam Định cũ", ninhBinh.formerNote(true))
        assertEquals("Includes former Ha Nam, Nam Dinh", ninhBinh.formerNote(false))
    }

    @Test fun installJoinRemoveAndReload() {
        val dir = Files.createTempDirectory("packs").toFile()
        val root = File(dir, "packs")
        val a = tilesAround(hanoi)
        val shared = PackStore.tile(0, hanoi) // level 0 is 4 degrees: Hanoi and Hai Phong share it
        val b = tilesAround(haiPhong)
        assertTrue(shared in b)
        val catalog = PackCatalog.parse(catalogJson("2026.12.16.6", mapOf("ha-noi" to a, "hai-phong" to b), listOf(shared)))
        var changes = 0
        val store = PackStore(root) { changes++ }

        store.install("ha-noi", packFile(dir, a, "places hn".toByteArray()), catalog)
        assertEquals("2026.12.16.6", store.version("ha-noi"))
        assertNull(store.version("hai-phong"))
        assertTrue(changes > 0)
        assertEquals(listOf("ha-noi"), store.placeFiles.map { it.first })
        assertEquals("places hn", store.placeFiles.single().second.readText())

        store.install("hai-phong", packFile(dir, b, null), catalog)
        val set = store.sets.single()
        assertEquals(listOf("ha-noi", "hai-phong"), set.packs)
        val names = RandomAccessFile(set.tarFile, "r").use { r -> TarFile.entries(r).map { it.name } }
        assertEquals((a + b).distinct().size, names.size, "a tile both have is stored once")
        assertEquals("tile $shared", RandomAccessFile(set.tarFile, "r").use { r ->
            TarFile.read(TarFile.entries(r).first { it.name == name(shared) }, r).decodeToString()
        })
        assertEquals(1, set.directory.listFiles()!!.count { it.name.endsWith(".tar") }, "old tar deleted")

        assertEquals(PackStore.Coverage.COMPLETE, PackStore.coverage(set, hanoi, haiPhong))
        assertEquals(PackStore.Coverage.NONE, PackStore.coverage(set, hanoi, saigon))
        assertEquals(1, store.maps(hanoi, haiPhong, PackStore.Coverage.COMPLETE).size)
        assertTrue(store.maps(hanoi, haiPhong, PackStore.Coverage.COMPLETE)[0].hasGaps)

        // Read again from disk.
        val again = PackStore(root)
        assertEquals(listOf("ha-noi", "hai-phong"), again.sets.single().packs)

        again.remove("ha-noi")
        val left = again.sets.single()
        assertEquals(listOf("hai-phong"), left.packs)
        assertEquals(b.size, RandomAccessFile(left.tarFile, "r").use { TarFile.entries(it).size })
        assertTrue(again.placeFiles.isEmpty())
        again.remove("hai-phong")
        assertTrue(again.sets.isEmpty())
        assertTrue(PackStore(root).sets.isEmpty())
        dir.deleteRecursively()
    }

    @Test fun gapsWhenMainRoadsBetweenAreMissing() {
        val dir = Files.createTempDirectory("packs").toFile()
        val a = tilesAround(hanoi)
        val c = tilesAround(saigon)
        // The tiles between them belong to other packs the phone does not have.
        val between = (1..19).map { LatLon(hanoi.lat + (saigon.lat - hanoi.lat) * it / 20, hanoi.lon + (saigon.lon - hanoi.lon) * it / 20) }
        val middle = between.flatMap { p -> (0..1).map { PackStore.tile(it, p) } }.distinct() - (a + c).toSet()
        val catalog = PackCatalog.parse(catalogJson("1", mapOf("ha-noi" to a, "hcm" to c, "mid" to middle), middle))
        val store = PackStore(File(dir, "p"))
        store.install("ha-noi", packFile(dir, a, null), catalog)
        store.install("hcm", packFile(dir, c, null), catalog)
        assertEquals(PackStore.Coverage.WITH_GAPS, PackStore.coverage(store.sets.single(), hanoi, saigon))
        store.install(PackCatalog.MAIN_ROADS_ID, packFile(dir, middle, null), catalog)
        assertEquals(PackStore.Coverage.COMPLETE, PackStore.coverage(store.sets.single(), hanoi, saigon))
        dir.deleteRecursively()
    }

    @Test fun brokenPackLeavesTheOldMap() {
        val dir = Files.createTempDirectory("packs").toFile()
        val a = tilesAround(hanoi)
        val b = tilesAround(haiPhong)
        val catalog = PackCatalog.parse(catalogJson("1", mapOf("ha-noi" to a, "hai-phong" to b), emptyList()))
        val store = PackStore(File(dir, "p"))
        store.install("ha-noi", packFile(dir, a, null), catalog)
        val before = store.sets.single().tarName
        // Missing one of its tiles.
        assertFailsWith<Exception> { store.install("hai-phong", packFile(dir, b.dropLast(1), null), catalog) }
        assertEquals(before, store.sets.single().tarName)
        assertEquals(listOf("ha-noi"), PackStore(File(dir, "p")).sets.single().packs)
        assertNotNull(store.sets.single().tarFile.takeIf { it.isFile })
        dir.deleteRecursively()
    }

    @Test fun newVersionReplacesOldOnceComplete() {
        val dir = Files.createTempDirectory("packs").toFile()
        val a = tilesAround(hanoi)
        val b = tilesAround(haiPhong)
        val old = PackCatalog.parse(catalogJson("2026.12.16.6", mapOf("ha-noi" to a, "hai-phong" to b), emptyList()))
        val new = PackCatalog.parse(catalogJson("2026.12.16.7", mapOf("ha-noi" to a, "hai-phong" to b), emptyList()))
        val store = PackStore(File(dir, "p"))
        store.install("ha-noi", packFile(dir, a, null), old)
        store.install("hai-phong", packFile(dir, b, null), old)
        store.install("ha-noi", packFile(dir, a, null), new)
        assertEquals(listOf("2026.12.16.7", "2026.12.16.6"), store.sets.map { it.version })
        assertEquals("2026.12.16.7", store.version("ha-noi"))
        store.install("hai-phong", packFile(dir, b, null), new)
        assertEquals(listOf("2026.12.16.7"), store.sets.map { it.version })
        assertFalse(File(dir, "p/2026.12.16.6").exists())
        dir.deleteRecursively()
    }
}
