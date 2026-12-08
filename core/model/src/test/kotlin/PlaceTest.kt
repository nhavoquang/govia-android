import com.nhavo.govia.core.model.Place
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaceTest {
    @Test fun copyKeepsId() {
        val p = Place("1", "Hồ Gươm", "Hà Nội", 21.0285, 105.8542)
        assertEquals("1", p.copy(name = "x").id)
    }
}
