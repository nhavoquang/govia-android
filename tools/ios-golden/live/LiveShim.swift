import Foundation

// The live watch stream of iOS NavModel.swift (d02126e), pasted verbatim by extract.ps1 between the markers
// below, inside a stand-in NavModel that only holds the state that code touches. The clock, Task and the
// watch link are replaced so main.swift can drive it step by step.

/// Fake clock: `Date()` in the pasted code reads this. Shadows Foundation.Date in this module only.
var fakeNow: Double = 0
struct Date {
    var t: Double
    init() { t = fakeNow }
    init(timeIntervalSince1970 s: Double) { t = s }
    static var distantPast: Date { Date(timeIntervalSince1970: -1e12) }
    var timeIntervalSince1970: Double { t }
    func timeIntervalSince(_ o: Date) -> Double { t - o.t }
}

/// `Task { ... }` only queues the work; main.swift runs it after each step, in order.
var pendingTasks: [() async -> Void] = []
struct Task {
    init(@_implicitSelfCapture _ op: @escaping () async -> Void) { pendingTasks.append(op) }
}

func L(_ vi: String, _ en: String) -> String { vi }

extension CLLocation {
    convenience init(latitude: Double, longitude: Double) {
        self.init(coordinate: CLLocationCoordinate2D(latitude: latitude, longitude: longitude), altitude: 0,
                  horizontalAccuracy: 0, verticalAccuracy: 0, course: -1, speed: -1, timestamp: Date())
    }
    /// Great-circle distance (haversine, mean Earth radius). CoreLocation's own formula is not published;
    /// the Kotlin port uses this same one, and the thresholds it feeds (120 m, 150 m) are far coarser.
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

final class FakeLink {
    var canUse = true
    var sent: [String] = []
    func sendLive(_ packets: [String]) async -> Bool { sent += packets; return true }
}

struct LiveSettings {
    var showSpeedLimit = false
    var mapMode = 0
    var roadDetail = WatchSettings.RoadDetail.light
    var showStreetNames = false
    var showBlocks = false
    var showAlerts = false
}

final class NavModel {
    var watchLink = FakeLink()
    var watchSettings = LiveSettings()
    var isSending = false
    var isRouting = false
    var destination: CLLocationCoordinate2D?
    var route: RouteResult?
    var watchRoute: WatchRoute?
    var sendStatus: String?
    var recalcs: [String] = []

    var lastFeatures = MapFeatures()
    var activeWatchRouteId: Int?
    var lastLivePosSentAt: Date = .distantPast
    var lastViewportCenter: CLLocation?
    var lastLiveLocation: CLLocation?
    var posSeq: Int = 0
    var lockedHeading: Int?
    var offConsecutive: Int = 0
    var offState: Int = 0
    var offSince: Date?
    var deviationOrigin: CLLocationCoordinate2D?
    var currentAnchor: (Int, Int)?
    var currentGreyZ: String?
    var sentGreyZ: String?
    var rerouteCase: WatchPacker.RerouteCase?
    var caseBStartedAt: Date?
    var onNewRouteConsecutive: Int = 0
    var lastAutoRerouteAt: Date = .distantPast
    var previousRouteCoords: [CLLocationCoordinate2D] = []
    var pendingRerouteClassification = false
    var lastSentTurnStreet = ""

    func updatePhoneHud(at location: CLLocation) {}

    func recalculate(from location: CLLocation?, thenSend: Bool = false, heading: Double? = nil, isReroute: Bool = false) {
        isRouting = true
        recalcs.append("recalc h=\(heading.map { String($0.bitPattern, radix: 16) } ?? "nil") reroute=\(isReroute)")
    }

    /// The route part of prepare(): pack with the map detail Overpass returned, then the pasted classification.
    func prepare(_ result: RouteResult, features: MapFeatures, isReroute: Bool) {
        isRouting = false
        route = result
        var packed = WatchPacker.build(route: result, features: features)
        if let p = packed, p.speeds.isEmpty, !features.roads.isEmpty {
            packed?.speeds = WatchPacker.inferredSpeedLimits(along: p.route, roads: features.roads, origin: p.origin)
        }
        watchRoute = packed
        if !features.roads.isEmpty { lastFeatures = features }
        // @@CLASSIFY@@
    }

    /// sendToWatch() once the watch took the route.
    func delivered(_ routeId: Int) {
        activeWatchRouteId = routeId
        lastViewportCenter = nil
    }

    /// handleWatchMessage "reroute" after its guards (NavModel.swift, written out: 3 assignments).
    func watchReroute(_ here: CLLocation) {
        previousRouteCoords = route?.coordinates ?? []
        deviationOrigin = here.coordinate
        pendingRerouteClassification = true
        recalculate(from: here, thenSend: true, heading: nil, isReroute: true)
    }

    /// recalculate() catch branch for a reroute.
    func rerouteFailed() {
        isRouting = false
        // @@FAIL@@
    }

    /// endWatchTrip() (the parts this stream uses).
    func endWatchTrip() {
        activeWatchRouteId = nil
        lastViewportCenter = nil
        resetOffRouteState()
    }

    // @@RESET@@

    // @@STREAM@@

    // @@ANGLE@@
}
