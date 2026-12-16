package com.nhavo.govia.core.search

import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A place file of a province pack (schema 2 of govia-tiles build_places.py / build_addresses.py), read over JDBC. */
class JdbcPlaceDb(private val conn: Connection) : PlaceDb {
    override fun rows(sql: String, args: List<Any>, each: (PlaceDb.Row) -> Unit) {
        // JDBC has no ?NNN numbers: give every ?N its value in order of appearance.
        val order = Regex("\\?(\\d+)").findAll(sql).map { it.groupValues[1].toInt() }.toList()
        conn.prepareStatement(sql.replace(Regex("\\?\\d+"), "?")).use { st ->
            order.forEachIndexed { i, n -> st.setObject(i + 1, args[n - 1]) }
            st.executeQuery().use { rs ->
                val row = object : PlaceDb.Row {
                    override fun text(column: Int) = rs.getString(column + 1) ?: ""
                    override fun long(column: Int) = rs.getLong(column + 1)
                    override fun double(column: Int) = rs.getDouble(column + 1)
                }
                while (rs.next()) each(row)
            }
        }
    }
}

class OfflineAddressesTest {
    private val dir: File = Files.createTempDirectory("places").toFile()
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:" + File(dir, "places-x.sqlite").path)
    private val here = GeoPoint(10.80, 106.65)

    init {
        conn.createStatement().use { st ->
            st.executeUpdate("CREATE TABLE p (id INTEGER PRIMARY KEY, name TEXT NOT NULL, addr TEXT, cat TEXT, lat REAL, lon REAL, conf REAL)")
            st.executeUpdate("CREATE TABLE w (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
            st.executeUpdate("CREATE TABLE s (id INTEGER PRIMARY KEY, name TEXT NOT NULL, w INTEGER, c INTEGER, lat REAL, lon REAL)")
            st.executeUpdate("CREATE TABLE h (c INTEGER, n INTEGER, t TEXT, lat INTEGER, lon INTEGER, PRIMARY KEY (c, n, t)) WITHOUT ROWID")
            st.executeUpdate("CREATE VIRTUAL TABLE f USING fts5(n, a, content='', tokenize='unicode61')")
            st.executeUpdate("CREATE VIRTUAL TABLE g USING fts5(n, a, content='', tokenize='unicode61')")
        }
        place(1, "Chợ Bến Thành", "Lê Lợi, Quận 1", null, 10.7725, 106.698)
        place(2, "Phường Hội An", "", "ward", 15.88, 108.33)
        place(3, "Cà phê Hội An Xưa", "", null, 10.801, 106.651)
        place(4, "Cửa hàng Trường Chinh", "", null, 10.802, 106.652)
        exec("INSERT INTO w VALUES (1, 'Phường Tân Thành'), (2, 'Phường Tây Thạnh')")
        // One street that crosses two wards (c = 7), and an alley of it.
        street(1, "Trường Chinh", 1, 7, 10.79, 106.64)
        street(2, "Trường Chinh", 2, 7, 10.81, 106.63)
        street(3, "Ngõ 120 Trường Chinh", 1, 8, 10.795, 106.641)
        exec("INSERT INTO h VALUES (7, 49, '49', 1079100, 10664100), (7, 49, '49/25b', 1079120, 10664120), (7, 51, '51', 1079200, 10664200)")
    }

    private fun exec(sql: String) = conn.createStatement().use { it.executeUpdate(sql) }

    private fun place(id: Int, name: String, addr: String, cat: String?, lat: Double, lon: Double) {
        conn.prepareStatement("INSERT INTO p VALUES (?, ?, ?, ?, ?, ?, 0.9)").use { st ->
            st.setInt(1, id); st.setString(2, name); st.setString(3, addr); st.setString(4, cat); st.setDouble(5, lat); st.setDouble(6, lon)
            st.executeUpdate()
        }
        conn.prepareStatement("INSERT INTO f(rowid, n, a) VALUES (?, ?, ?)").use { st ->
            st.setInt(1, id); st.setString(2, OfflinePlaces.fold(name)); st.setString(3, OfflinePlaces.fold(addr)); st.executeUpdate()
        }
    }

    private fun street(id: Int, name: String, ward: Int, whole: Int, lat: Double, lon: Double) {
        exec("INSERT INTO s VALUES ($id, '$name', $ward, $whole, $lat, $lon)")
        val wardName = if (ward == 1) "phuong tan thanh" else "phuong tay thanh"
        exec("INSERT INTO g(rowid, n, a) VALUES ($id, '${OfflinePlaces.fold(name)}', '$wardName ho chi minh')")
    }

    private val files get() = listOf(PlaceFile(JdbcPlaceDb(conn), "TP. Hồ Chí Minh"))

    @AfterTest fun close() {
        conn.close()
        dir.deleteRecursively()
    }

    @Test fun readsAddresses() {
        val q = assertNotNull(AddressQuery.withNumber("Số 49/25B Đường Trường Chinh, Phường Tân Thành"))
        assertEquals("49/25B", q.number)
        assertEquals(49, q.mainNumber)
        assertEquals("truong chinh", q.street)
        assertEquals(listOf("tan"), q.area)
        val alley = assertNotNull(AddressQuery.withNumber("Hẻm 796 Sư Vạn Hạnh"))
        assertEquals("Hẻm", alley.alley)
        assertEquals(796, alley.mainNumber)
        assertNull(AddressQuery.withNumber("Trường Chinh"))
        assertNull(AddressQuery.withNumber("12345 Trường Chinh"))
        assertEquals("30 thang 4", AddressQuery.streetKey("Đường 30/4"))
        assertEquals("quoc lo 1a", AddressQuery.streetKey("QL1A"))
        assertEquals("tinh lo 8", AddressQuery.streetKey("ĐT 8"))
        assertEquals("cach mang thang 8", AddressQuery.streetKey("Cách Mạng Tháng Tám"))
        assertEquals("49/25b", AddressQuery.foldNumber("049/25B"))
    }

    @Test fun houseNumberFoundExactly() {
        val out = OfflinePlaces.search(files, "49/25B Trường Chinh", here)
        assertEquals("49/25B Trường Chinh", out.first().name)
        assertEquals(10.7912, out.first().lat, 1e-6)
        assertEquals("Phường Tân Thành, TP. Hồ Chí Minh", out.first().detail)
    }

    @Test fun unknownNumberGivesTheNearestKnownOne() {
        val out = OfflinePlaces.search(files, "47 Trường Chinh", here)
        assertEquals("47 Trường Chinh", out.first().name)
        assertTrue(out.first().detail.startsWith("Gần số 49 · "), out.first().detail)
        assertEquals("Near no. 49 · Phường Tân Thành, TP. Hồ Chí Minh",
            OfflinePlaces.search(files, "47 Trường Chinh", here, vietnamese = false).first().detail)
        // Without guesses: only what is really there.
        assertTrue(OfflinePlaces.search(files, "47 Trường Chinh", here, guesses = false).none { it.name == "47 Trường Chinh" })
    }

    @Test fun streetNameListsTheStreetOnce() {
        val out = OfflinePlaces.search(files, "Trường Chinh", here)
        assertEquals("Trường Chinh", out[0].name)
        assertEquals(1, out.count { it.name == "Trường Chinh" }, "one street crossing two wards is listed once")
        assertTrue(out.any { it.name == "Cửa hàng Trường Chinh" })
        assertTrue(out.any { it.name == "Ngõ 120 Trường Chinh" })
    }

    @Test fun exactNamesAndWardsFirst() {
        val out = OfflinePlaces.search(files, "Hội An", here)
        assertEquals("Phường Hội An", out[0].name, "the ward called that, although farther than the café")
        assertEquals("Chợ Bến Thành", OfflinePlaces.search(files, "cho ben", here).first().name)
    }

    @Test fun fileWithoutAddressTablesStillFindsPlaces() {
        exec("DROP TABLE s")
        assertEquals("Chợ Bến Thành", OfflinePlaces.search(files, "cho ben th", here).first().name)
        assertTrue(OfflinePlaces.search(files, "49 Trường Chinh", here).none { it.name.startsWith("49 ") })
    }
}
