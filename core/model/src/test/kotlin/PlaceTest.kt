import com.nhavo.govia.core.model.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PlaceTest {
    @Test fun copyKeepsId() {
        val p = Place("Hồ Gươm", "Hà Nội", 21.0285, 105.8542)
        assertEquals(p.id, p.copy(name = "x").id)
    }

    @Test fun eachPlaceGetsItsOwnId() {
        assertNotEquals(Place("a", "", 1.0, 2.0).id, Place("a", "", 1.0, 2.0).id)
    }
}
