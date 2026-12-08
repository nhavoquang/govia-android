import Foundation

// Minimal CoreLocation stand-ins so the unmodified iOS WatchPacker.swift compiles on Windows.
struct CLLocationCoordinate2D {
    var latitude: Double
    var longitude: Double
    init(latitude: Double, longitude: Double) { self.latitude = latitude; self.longitude = longitude }
}

final class CLLocation {
    let coordinate: CLLocationCoordinate2D
    let horizontalAccuracy: Double
    let course: Double
    let speed: Double
    let timestamp: Date
    init(coordinate: CLLocationCoordinate2D, altitude: Double, horizontalAccuracy: Double,
         verticalAccuracy: Double, course: Double, speed: Double, timestamp: Date) {
        self.coordinate = coordinate
        self.horizontalAccuracy = horizontalAccuracy
        self.course = course
        self.speed = speed
        self.timestamp = timestamp
    }
}

// Copied from govia-ios RoadsService.swift / RoutingService.swift (d02126e).
struct RoadLine {
    var cls: Int
    var name: String?
    var points: [CLLocationCoordinate2D]
    var maxspeed: Int? = nil
    var major: Bool { cls >= 2 }
}

struct WaterArea {
    var points: [CLLocationCoordinate2D]
}

struct MapPlace {
    var kind: String
    var name: String
    var location: CLLocationCoordinate2D
}

struct MapSignal {
    var name: String
}

struct MapFeatures {
    var roads: [RoadLine] = []
    var water: [WaterArea] = []
    var green: [WaterArea] = []
    var places: [MapPlace] = []
    var signals: [MapSignal] = []
}

struct RouteTurn {
    var direction: String
    var distance: Double
    var street: String
    var location: CLLocationCoordinate2D
}

struct RouteResult {
    var coordinates: [CLLocationCoordinate2D]
    var distance: Double
    var duration: Double
    var turns: [RouteTurn]
}
