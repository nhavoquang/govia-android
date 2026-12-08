import Foundation

// Golden-vector generator for the routing port: runs the unmodified iOS RoutingService
// (parse, turn building, roundabout inference, ETA calibration, alternative filter, URLs) and prints
// one line per value. Doubles are printed as their IEEE bit pattern so the comparison is exact.
// Usage: gen <folder with OSRM *.json fixtures> <fixture names...>
// `RoutingGoldenTest.kt` reads the same fixtures and must print the same lines.

func b(_ d: Double) -> String { String(d.bitPattern, radix: 16) }

func describe(_ e: Error) -> String {
    if let r = e as? RoutingError {
        switch r {
        case .noRoute: return "noRoute"
        case .server(let m): return "server:" + m
        }
    }
    return "decode"
}

func dumpRoute(_ r: RouteResult) {
    // Coordinates: count, first, last and a wrapping sum of all bit patterns.
    var sum: UInt64 = 0
    for c in r.coordinates { sum = sum &+ c.latitude.bitPattern &+ c.longitude.bitPattern &* 3 }
    let first = r.coordinates.first.map { b($0.latitude) + "," + b($0.longitude) } ?? "-"
    let last = r.coordinates.last.map { b($0.latitude) + "," + b($0.longitude) } ?? "-"
    print("route d=\(b(r.distance)) t=\(b(r.duration)) n=\(r.coordinates.count) first=\(first) last=\(last) sum=\(String(sum, radix: 16))")
    for t in r.turns {
        print("turn \(t.direction)|\(b(t.distance))|\(t.street)|\(b(t.location.latitude)),\(b(t.location.longitude))")
    }
    for m in TravelMode.allCases {
        print("eta \(m.rawValue) \(b(RoutingService.calibrateVietnamDuration(r, mode: m).duration))")
    }
}

let args = CommandLine.arguments
let folder = args[1]
for name in args.dropFirst(2) {
    print("== fixture \(name)")
    do {
        let data = try Data(contentsOf: URL(fileURLWithPath: folder + "/" + name + ".json"))
        let routes = try RoutingService.parseAll(data)
        for r in routes { dumpRoute(r) }
        let kept = RoutingService.filterReasonableAlternatives(routes)
        print("kept \(kept.map { b($0.distance) }.joined(separator: ","))")
    } catch {
        print("error \(describe(error))")
    }
}

// Raw answers that are not OSRM successes.
let raw: [(String, String)] = [
    ("nosegment", #"{"code":"NoSegment","message":"Could not find a matching segment for coordinate 0"}"#),
    ("noroute-nomsg", #"{"code":"NoRoute"}"#),
    ("ok-empty", #"{"code":"Ok","routes":[]}"#),
    ("ok-noroutes", #"{"code":"Ok"}"#),
    ("html", "<html>502 Bad Gateway</html>"),
    ("missing-name", #"{"code":"Ok","routes":[{"distance":1,"duration":1,"geometry":{"coordinates":[[1,2]]},"legs":[{"steps":[{"distance":1,"maneuver":{"type":"depart","location":[1,2]}}]}]}]}"#),
    ("short-coords", #"{"code":"Ok","routes":[{"distance":10,"duration":5,"geometry":{"coordinates":[[1,2],[3],[4,5,6]]},"legs":[{"steps":[{"distance":10,"name":"A","maneuver":{"type":"depart","location":[1,2]}},{"distance":0,"name":"A","maneuver":{"type":"arrive","location":[]}}]}]}]}"#),
]
for (name, text) in raw {
    print("== raw \(name)")
    do {
        let routes = try RoutingService.parseAll(Data(text.utf8))
        for r in routes { dumpRoute(r) }
    } catch {
        print("error \(describe(error))")
    }
}

// ETA calibration on synthetic routes.
print("== calibrate")
let turnKinds = ["left", "straight", "right", "arrive", "uturn", "sharp_left"]
for dist in [0.0, 400, 5_000, 12_000, 18_500, 25_000, 40_000] {
    for dur in [0.0, 60, 900, 3_600] {
        for nTurns in [0, 3, 6] {
            let turns = (0..<nTurns).map {
                RouteTurn(direction: turnKinds[$0 % turnKinds.count], distance: 10, street: "",
                          location: CLLocationCoordinate2D(latitude: 0, longitude: 0))
            }
            let r = RouteResult(coordinates: [], distance: dist, duration: dur, turns: turns)
            for m in TravelMode.allCases {
                print("cal \(b(dist)) \(b(dur)) \(nTurns) \(m.rawValue) \(b(RoutingService.calibrateVietnamDuration(r, mode: m).duration))")
            }
        }
    }
}

// Alternative filter on synthetic distance lists.
print("== filter")
for list in [[1_000.0], [10_000, 11_000, 11_251, 16_000], [11_000, 10_000, 11_250], [2_000, 2_449, 2_451], [5_000, 5_000]] {
    let routes = list.map { RouteResult(coordinates: [], distance: $0, duration: 0, turns: []) }
    let kept = RoutingService.filterReasonableAlternatives(routes)
    print("filter \(list.map { b($0) }.joined(separator: ",")) -> \(kept.map { b($0.distance) }.joined(separator: ","))")
}

// Request URLs.
print("== urls")
let base = URL(string: "https://routing.openstreetmap.de")!
let s = CLLocationCoordinate2D(latitude: 10.7725, longitude: 106.698)
let e = CLLocationCoordinate2D(latitude: -33.8688, longitude: -0.0000004)
for m in TravelMode.allCases {
    for h in [nil, 0.0, 89.5, -90.4, 359.6, 725.0, Double.nan] as [Double?] {
        print("url \(m.rawValue) \(h.map { b($0) } ?? "nil") " + (RoutingService.url(base: base, from: s, to: e, mode: m, heading: h)?.absoluteString ?? "nil"))
    }
    print("alt \(m.rawValue) " + (RoutingService.url(base: base, from: s, to: e, mode: m, heading: nil, alternatives: true)?.absoluteString ?? "nil"))
    print("alth \(m.rawValue) " + (RoutingService.url(base: base, from: s, to: e, mode: m, heading: 12.5, alternatives: true)?.absoluteString ?? "nil"))
    let vias = [(CLLocationCoordinate2D(latitude: 10.78, longitude: 106.70), 270.4),
                (CLLocationCoordinate2D(latitude: 10.7812345678, longitude: 106.7099999995), -45.5)]
    print("via \(m.rawValue) " + (RoutingService.viaURL(base: base, from: s, to: e, via: vias, mode: m)?.absoluteString ?? "nil"))
    print("via0 \(m.rawValue) " + (RoutingService.viaURL(base: base, from: s, to: e, via: [], mode: m)?.absoluteString ?? "nil"))
}

// Direction names.
print("== direction")
for t in ["turn", "arrive", "roundabout"] {
    for mod in [nil, "left", "slight left", "right", "slight right", "sharp left", "sharp right", "uturn", "straight", "weird"] as [String?] {
        print("dir \(t) \(mod ?? "nil") \(RoutingService.direction(type: t, modifier: mod))")
    }
}
