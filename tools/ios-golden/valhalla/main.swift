import Foundation

// Golden-vector generator for the Valhalla port: runs the unmodified iOS ValhallaRouter request builder and
// answer parser on real Valhalla answers (valhalla1.openstreetmap.de). Doubles are printed as bit patterns.
// Usage: vgen <folder with Valhalla *.json fixtures> <fixture names...>
// `ValhallaGoldenTest.kt` prints the same lines.

func b(_ d: Double) -> String { String(d.bitPattern, radix: 16) }

func dumpRoute(_ r: RouteResult) {
    var sum: UInt64 = 0
    for c in r.coordinates { sum = sum &+ c.latitude.bitPattern &+ c.longitude.bitPattern &* 3 }
    let first = r.coordinates.first.map { b($0.latitude) + "," + b($0.longitude) } ?? "-"
    let last = r.coordinates.last.map { b($0.latitude) + "," + b($0.longitude) } ?? "-"
    print("route \(r.source.rawValue) d=\(b(r.distance)) t=\(b(r.duration)) n=\(r.coordinates.count) first=\(first) last=\(last) sum=\(String(sum, radix: 16))")
    for t in r.turns {
        print("turn \(t.direction)|\(b(t.distance))|\(t.street)|\(b(t.location.latitude)),\(b(t.location.longitude))")
    }
}

func parse(_ name: String, _ text: String) {
    print("== \(name)")
    do {
        for r in try ValhallaParse.parseAll(text) { dumpRoute(r) }
    } catch {
        print("error")
    }
}

let args = CommandLine.arguments
let folder = args[1]
for name in args.dropFirst(2) {
    let text = try! String(contentsOfFile: folder + "/" + name + ".json", encoding: .utf8)
    parse(name, text)
}
// Odd answers.
let odd: [(String, String)] = [
    ("empty", "{}"),
    ("not-json", "<html>502</html>"),
    ("no-legs", #"{"trip":{"legs":[]}}"#),
    ("one-point", #"{"trip":{"legs":[{"shape":"_c`|@_c`|@","maneuvers":[{"type":1,"length":0.1}]}]}}"#),
    ("no-arrive", #"{"trip":{"legs":[{"shape":"_c`|@_c`|@_ibE_ibE","summary":{"length":1.5,"time":90},"maneuvers":[{"type":1,"length":0.5,"street_names":["A"]},{"type":10,"length":1.0,"begin_shape_index":1,"street_names":["B"]}]}]}}"#),
]
for (n, t) in odd { parse(n, t) }

// Request JSON (keys sorted so the order is stable).
func req(_ name: String, _ s: String) {
    let obj = try! JSONSerialization.jsonObject(with: s.data(using: .utf8)!)
    let data = try! JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys])
    print("req \(name) " + String(data: data, encoding: .utf8)!)
}
let a = CLLocationCoordinate2D(latitude: 10.779918, longitude: 106.679091)
let z = CLLocationCoordinate2D(latitude: 10.775999, longitude: 106.685)
useVietnamese = true
req("moto-alt", ValhallaParse.buildRequestJSON(from: a, to: z, via: [], mode: .moto, heading: nil, alternates: 2))
req("moto-heading", ValhallaParse.buildRequestJSON(from: a, to: z, via: [], mode: .moto, heading: 359.5, alternates: 0))
req("moto-heading-neg", ValhallaParse.buildRequestJSON(from: a, to: z, via: [], mode: .moto, heading: -90.5, alternates: 0))
req("car-via", ValhallaParse.buildRequestJSON(from: a, to: z, via: [(a, 12.5), (z, .nan)], mode: .car, heading: .infinity, alternates: 0))
useVietnamese = false
req("car-en", ValhallaParse.buildRequestJSON(from: a, to: z, via: [], mode: .car, heading: 45, alternates: 2))
