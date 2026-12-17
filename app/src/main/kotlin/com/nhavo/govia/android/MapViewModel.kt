package com.nhavo.govia.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nhavo.govia.core.model.Place
import com.nhavo.govia.android.offline.OfflineMapManager
import com.nhavo.govia.android.offline.OfflinePlacesStore
import com.nhavo.govia.core.search.GeoPoint
import com.nhavo.govia.core.search.OfflinePlaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.nhavo.govia.core.search.HttpFetcher
import com.nhavo.govia.core.search.JavaHttpFetcher
import com.nhavo.govia.core.search.PlaceSearch
import com.nhavo.govia.core.search.RecentPlaces
import com.nhavo.govia.core.search.SavedPlace
import com.nhavo.govia.core.search.SavedPlaces
import com.nhavo.govia.core.search.PlusCode
import com.nhavo.govia.core.search.SharedLink
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Search, selected place, favourites and recents of the Map tab (port of the search part of iOS `NavModel`). */
@OptIn(FlowPreview::class)
class MapViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val http: HttpFetcher = JavaHttpFetcher()
    private fun searcher() = PlaceSearch(http, unnamed = L("Điểm không tên", "Unnamed place"))
    private val offlinePlaces = OfflinePlacesStore.get(app)

    /**
     * The downloaded place file (Overture: shops, cafés... OpenStreetMap often lacks) and Photon together; an address
     * (house number first) is Photon's strength, so it leads then (iOS `NavModel.search`).
     */
    private suspend fun searchPlaces(text: String, near: GeoPoint): List<Place> = coroutineScope {
        val local = async { runCatching { offlinePlaces.search(text, near) }.getOrDefault(emptyList()) }
        val photon = async { runCatching { searcher().search(text, near) }.getOrDefault(emptyList()) }
        val addressFirst = text.trim().firstOrNull()?.isDigit() == true
        val l = local.await()
        val p = photon.await()
        OfflinePlaces.merge(if (addressFirst) listOf(p, l) else listOf(l, p))
    }

    val query = MutableStateFlow("")
    private val _suggestions = MutableStateFlow<List<Place>>(emptyList())
    val suggestions: StateFlow<List<Place>> = _suggestions.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _selected = MutableStateFlow<Place?>(null)
    val selected: StateFlow<Place?> = _selected.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Something copied (Google Maps link, Plus Code, "lat, lng") that the map offers to search. */
    private val _clipboardOffer = MutableStateFlow<String?>(null)
    val clipboardOffer: StateFlow<String?> = _clipboardOffer.asStateFlow()
    fun offerClipboard(text: String) { if (_selected.value == null) _clipboardOffer.value = text }
    fun dismissClipboard() { _clipboardOffer.value = null }
    fun acceptClipboard() {
        val text = _clipboardOffer.value ?: return
        _clipboardOffer.value = null
        openShared(text)
    }
    private val _saved = MutableStateFlow(SavedPlaces.fromJson(prefs.favoritesJson))
    val saved: StateFlow<SavedPlaces> = _saved.asStateFlow()
    private val _recents = MutableStateFlow(RecentPlaces.fromJson(prefs.recentsJson))
    val recents: StateFlow<RecentPlaces> = _recents.asStateFlow()

    /** Set by the map screen: where the camera looks, and where the user is (both bias the search). */
    @Volatile var mapCenter: GeoPoint? = null
    @Volatile var userLocation: GeoPoint? = null

    /** Text we put in the box ourselves (a picked place): do not search for it. */
    private var pickedText: String? = null

    private fun bias(): GeoPoint = userLocation ?: mapCenter ?: DEFAULT_START

    init {
        // Offline maps downloaded before the place files existed get them too (iOS does the same at start).
        viewModelScope.launch(Dispatchers.IO) {
            val maps = OfflineMapManager.get(app)
            if (maps.hasAnyInstalledRegion && OfflineMapManager.Region.entries.any { maps.isInstalledOnDisk(it) && !maps.placesFile(it).isFile }) {
                maps.fetchCatalog()
            }
        }
        viewModelScope.launch {
            query.debounce(350).distinctUntilChanged().collectLatest { q ->
                val t = q.trim()
                if (t.length < 2 || SharedLink.looksShared(t) || t == pickedText) {
                    _suggestions.value = emptyList()
                    return@collectLatest
                }
                _busy.value = true
                _suggestions.value = searchPlaces(t, bias())
                _busy.value = false
            }
        }
    }

    fun setQuery(text: String) {
        pickedText = null
        _message.value = null
        query.value = text
    }

    /** Search button on the keyboard. */
    fun submit() {
        val t = query.value.trim()
        if (t.isEmpty()) return
        if (SharedLink.looksShared(t)) { openShared(t); return }
        viewModelScope.launch {
            _busy.value = true
            _message.value = null
            val s = searcher()
            var found = searchPlaces(t, bias())
            if (found.isEmpty()) found = runCatching { s.searchNominatim(t, bias()) }.getOrDefault(emptyList())
            _busy.value = false
            _suggestions.value = found
            if (found.isEmpty()) _message.value = L("Không tìm thấy địa điểm nào.", "No places found.")
            else if (found.size == 1) pick(found.first())
        }
    }

    /** Text shared from Google Maps / Apple Maps (Share sheet, or a link pasted in the search box). */
    fun openShared(text: String) {
        viewModelScope.launch {
            _suggestions.value = emptyList()
            _message.value = null
            _busy.value = true
            pickedText = L("Đang mở link bản đồ...", "Opening the map link...")
            query.value = pickedText!!
            val resolved = SharedLink.resolve(text, http, L("Điểm đã chia sẻ", "Shared place"))
            _busy.value = false
            when (resolved) {
                is SharedLink.Result.Place -> pick(Place(resolved.name, "", resolved.point.lat, resolved.point.lon))
                is SharedLink.Result.Search -> {
                    val first = resolved.queries.firstOrNull() ?: ""
                    pickedText = first
                    query.value = first
                    _busy.value = true
                    // Bias to Google's map centre or to where you are; with neither, to the map centre.
                    val googleCentre = resolved.near
                    val found = searcher().searchCascade(resolved.queries, googleCentre ?: userLocation,
                        local = { q, n -> offlinePlaces.search(q, n ?: bias(), guesses = false) })
                    _busy.value = false
                    val top = found.firstOrNull()
                    when {
                        top != null && (found.size == 1 || (googleCentre != null && within(top, googleCentre, 1500.0))) ->
                            pick(top)   // one hit, or the nearest hit is where Google's map was centred
                        found.isEmpty() -> _message.value = L(
                            "Không tìm thấy \"$first\". Thử gõ tên ngắn hơn hoặc nhấn giữ trên bản đồ để chọn.",
                            "Could not find \"$first\". Try a shorter name or long-press the map.")
                        else -> {
                            _suggestions.value = found.take(5)
                            _message.value = L("Chọn đúng địa điểm trong danh sách.", "Pick the right place from the list.")
                        }
                    }
                }
                is SharedLink.Result.ShortPlusCode -> {
                    pickedText = resolved.name
                    query.value = resolved.name
                    _busy.value = true
                    // The town after the code ("Gio Linh, Quang Tri") gives the reference point; else where you are.
                    var reference: GeoPoint? = userLocation
                    resolved.locality?.let { locality ->
                        val parts = locality.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        val queries = listOf(locality) + parts.indices.drop(1).map { parts.drop(it).joinToString(", ") }
                        searcher().searchCascade(queries, null).firstOrNull()?.let { reference = GeoPoint(it.lat, it.lon) }
                    }
                    _busy.value = false
                    val spot = reference?.let { PlusCode.recover(resolved.code, it) }
                    if (spot != null) {
                        pick(Place(resolved.name, resolved.code, spot.lat, spot.lon))
                    } else {
                        _message.value = L(
                            "Mã ${resolved.code} cần tên huyện/tỉnh đi kèm (vd: ${resolved.code} Gio Linh, Quảng Trị) hoặc bật định vị.",
                            "${resolved.code} needs a town after it (e.g. ${resolved.code} Gio Linh, Quang Tri) or location access.")
                    }
                }
                null -> {
                    pickedText = ""
                    query.value = ""
                    _message.value = L("Không đọc được địa điểm từ link này.", "Could not read a place from this link.")
                }
            }
        }
    }

    private fun within(p: Place, point: GeoPoint, meters: Double) = GeoPoint(p.lat, p.lon).distanceKm(point) * 1000 <= meters

    /** A place chosen from the list, recents or a shortcut chip. */
    fun pick(place: Place, remember: Boolean = true) {
        _suggestions.value = emptyList()
        _message.value = null
        pickedText = place.name
        query.value = place.name
        _selected.value = place
        if (remember) saveRecents(_recents.value.add(place))
    }

    /** Long press on the map. */
    fun pickPoint(lat: Double, lon: Double) =
        pick(Place(L("Điểm đã chọn", "Selected place"), "", lat, lon), remember = false)

    fun clearSelection() {
        _selected.value = null
        pickedText = null
        query.value = ""
        _suggestions.value = emptyList()
    }

    fun dismissMessage() { _message.value = null }
    fun removeRecent(id: String) = saveRecents(_recents.value.remove(id))

    // MARK: Home / Work / favourites

    fun pickSaved(item: SavedPlace) = pick(item.toPlace(homeLabel(), workLabel()))

    fun isFavorite(place: Place) = _saved.value.isSavedFavorite(place.lat, place.lon)

    fun toggleFavorite(place: Place) = saveSaved(
        _saved.value.toggleFavorite(place.name, L("Địa điểm đã lưu", "Saved place"), place.detail, place.lat, place.lon))

    fun setHome(place: Place) = saveSaved(
        _saved.value.setPreset(SavedPlace.Kind.HOME, place.name, homeLabel(), place.detail, place.lat, place.lon))

    fun setWork(place: Place) = saveSaved(
        _saved.value.setPreset(SavedPlace.Kind.WORK, place.name, workLabel(), place.detail, place.lat, place.lon))

    fun removeSaved(id: String) = saveSaved(_saved.value.remove(id))

    fun homeLabel() = L("Nhà", "Home")
    fun workLabel() = L("Công ty", "Work")

    private fun saveSaved(s: SavedPlaces) {
        _saved.value = s
        prefs.favoritesJson = s.toJson()
    }

    private fun saveRecents(r: RecentPlaces) {
        _recents.value = r
        prefs.recentsJson = r.toJson()
    }

    companion object {
        /** Same default start as iOS (central Hà Nội). */
        val DEFAULT_START = GeoPoint(21.0245, 105.8412)
    }
}
