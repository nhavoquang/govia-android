import Foundation

// Stand-ins so the unmodified iOS RouteSimulator class runs on Windows, step by step.

/// Fake clock: `Date()` in the iOS code reads this; each `Task.sleep` advances it.
var fakeNow: Double = 1000
struct Date: Comparable {
    var t: Double
    init() { t = fakeNow }
    init(timeIntervalSince1970 s: Double) { t = s }
    func addingTimeInterval(_ s: Double) -> Date { Date(timeIntervalSince1970: t + s) }
    static func < (a: Date, b: Date) -> Bool { a.t < b.t }
}

/// `Task { ... }` keeps the loop; main.swift runs it for a given number of sleeps, then it sees "cancelled".
var lastTask: (() async -> Void)?
var sleepsLeft = 0
var cancelled = false
struct Task<Success, Failure: Error> {
    func cancel() {}
}
extension Task where Failure == Never {
    init(@_implicitSelfCapture operation: @escaping () async -> Success) {
        lastTask = { _ = await operation() }
    }
}
extension Task where Success == Never, Failure == Never {
    static var isCancelled: Bool { cancelled }
    static func sleep(nanoseconds: UInt64) async throws {
        fakeNow += Double(nanoseconds) / 1_000_000_000
        sleepsLeft -= 1
        if sleepsLeft <= 0 { cancelled = true }
    }
}

protocol ObservableObject: AnyObject {}
@propertyWrapper struct Published<Value> {
    var wrappedValue: Value
    init(wrappedValue: Value) { self.wrappedValue = wrappedValue }
}

final class CLLocation {
    let coordinate: CLLocationCoordinate2D
    let horizontalAccuracy: Double
    let course: Double
    let speed: Double
    init(coordinate: CLLocationCoordinate2D, altitude: Double, horizontalAccuracy: Double,
         verticalAccuracy: Double, course: Double, speed: Double, timestamp: Date) {
        self.coordinate = coordinate
        self.horizontalAccuracy = horizontalAccuracy
        self.course = course
        self.speed = speed
    }
    convenience init(latitude: Double, longitude: Double) {
        self.init(coordinate: CLLocationCoordinate2D(latitude: latitude, longitude: longitude), altitude: 0,
                  horizontalAccuracy: 0, verticalAccuracy: 0, course: -1, speed: -1, timestamp: Date())
    }
    /// Haversine, as in tools/ios-golden/live and the Kotlin `Geo.distanceMeters`.
    func distance(from o: CLLocation) -> Double {
        let r = 6_371_000.0
        let p1 = coordinate.latitude * .pi / 180
        let p2 = o.coordinate.latitude * .pi / 180
        let dLat = (o.coordinate.latitude - coordinate.latitude) * .pi / 180
        let dLon = (o.coordinate.longitude - coordinate.longitude) * .pi / 180
        let h = sin(dLat / 2) * sin(dLat / 2) + cos(p1) * cos(p2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(min(1.0, h.squareRoot()))
    }
}
