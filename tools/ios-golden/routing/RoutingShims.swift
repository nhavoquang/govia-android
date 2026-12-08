import Foundation

// Stand-ins so the unmodified iOS RoutingService.swift compiles on Windows (no CoreLocation,
// no offline Valhalla). Only what RoutingService.swift touches.
struct CLLocationCoordinate2D {
    var latitude: Double
    var longitude: Double
    init(latitude: Double, longitude: Double) { self.latitude = latitude; self.longitude = longitude }
}

/// App language; the generators switch it to print both texts.
var useVietnamese = true
func L(_ vi: String, _ en: String) -> String { useVietnamese ? vi : en }
enum L10n { static var code: String { useVietnamese ? "vi" : "en" } }

/// Offline router is never installed here: RoutingService always uses OSRM.
final class ValhallaRouter {
    static let shared = ValhallaRouter()
    var isAvailable: Bool { false }
    func route(from start: CLLocationCoordinate2D, to end: CLLocationCoordinate2D,
               mode: TravelMode, heading: Double?) async throws -> RouteResult { throw RoutingError.noRoute }
    func routes(from start: CLLocationCoordinate2D, to end: CLLocationCoordinate2D,
                mode: TravelMode) async throws -> [RouteResult] { throw RoutingError.noRoute }
    func route(from start: CLLocationCoordinate2D, to end: CLLocationCoordinate2D,
               via vias: [(CLLocationCoordinate2D, Double)], mode: TravelMode) async throws -> RouteResult {
        throw RoutingError.noRoute
    }
}
