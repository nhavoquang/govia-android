import Foundation

// Golden-vector generator for core/watchproto WatchLive: drives the unmodified iOS live stream
// (streamWatchLocation + reroute classification, copied by extract.ps1) with the steps of a script file
// shared with the Kotlin test, and prints every packet sent to the watch.
// Usage: livegen <script.txt>        `WatchLiveGoldenTest.kt` must print the same lines.

let o = CLLocationCoordinate2D(latitude: 10.7769, longitude: 106.7009)

func coord(_ x: Double, _ y: Double) -> CLLocationCoordinate2D {
    CLLocationCoordinate2D(latitude: o.latitude + y / 110_540,
                           longitude: o.longitude + x / (cos(o.latitude * .pi / 180) * 111_320))
}

/// A polyline through `v` with a point every ~50 m; `turns`: (direction, vertex index, street).
func mk(_ v: [(Double, Double)], _ turns: [(String, Int, String)]) -> RouteResult {
    var pts: [CLLocationCoordinate2D] = []
    var total = 0.0
    for i in 0..<(v.count - 1) {
        let dx = v[i + 1].0 - v[i].0, dy = v[i + 1].1 - v[i].1
        let len = (dx * dx + dy * dy).squareRoot()
        total += len
        let n = max(1, Int(len / 50))
        for k in 0..<n {
            let f = Double(k) / Double(n)
            pts.append(coord(v[i].0 + dx * f, v[i].1 + dy * f))
        }
    }
    pts.append(coord(v[v.count - 1].0, v[v.count - 1].1))
    let rt = turns.map { RouteTurn(direction: $0.0, distance: 0, street: $0.2, location: coord(v[$0.1].0, v[$0.1].1)) }
    return RouteResult(coordinates: pts, distance: total, duration: total / 10, turns: rt)
}

let routes: [String: RouteResult] = [
    "A": mk([(0, 0), (1200, 0), (1200, 900), (2000, 900)],
            [("left", 1, "Đinh Tiên Hoàng"), ("right", 2, "Tràng Tiền"), ("arrive", 3, "Nhà hát Lớn")]),
    "B": mk([(600, 60), (650, 60), (700, 0), (1200, 0), (1200, 900), (2000, 900)],
            [("right", 2, "Lê Thái Tổ"), ("left", 3, "Đinh Tiên Hoàng"), ("right", 4, "Tràng Tiền"), ("arrive", 5, "Nhà hát Lớn")]),
    "C": mk([(1300, 300), (2600, 300), (2600, 900), (2000, 900)],
            [("left", 1, "Hai Bà Trưng"), ("left", 2, "Lý Thường Kiệt"), ("arrive", 3, "Nhà hát Lớn")]),
    "D": mk([(2000, 900), (2000, 0), (300, 0)],
            [("right", 1, "Trần Hưng Đạo"), ("arrive", 2, "Ga Hà Nội")]),
]

func features() -> MapFeatures {
    var f = MapFeatures()
    f.roads.append(RoadLine(cls: 3, name: "Lê Thái Tổ", points: stride(from: 0.0, through: 1200, by: 100).map { coord($0, 0) }, maxspeed: 50))
    f.roads.append(RoadLine(cls: 2, name: "Đinh Tiên Hoàng", points: stride(from: 0.0, through: 900, by: 100).map { coord(1200, $0) }, maxspeed: 40))
    for k in 1..<10 {
        let x = Double(k) * 250
        f.roads.append(RoadLine(cls: k % 3, name: k % 2 == 0 ? "Phố Huế \(k)" : nil,
                                points: stride(from: -300.0, through: 1200, by: 150).map { coord(x, $0) }))
    }
    return f
}

let model = NavModel()
var useFeatures = false
var routeCounter = 0

func flush() async {
    while !pendingTasks.isEmpty {
        let t = pendingTasks.removeFirst()
        await t()
    }
    for p in model.watchLink.sent { print("  " + p) }
    model.watchLink.sent = []
    for r in model.recalcs { print("  " + r) }
    model.recalcs = []
}

let script = try! String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8)
for raw in script.split(separator: "\n", omittingEmptySubsequences: false) {
    let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if line.isEmpty || line.hasPrefix("#") { continue }
    print("> " + line)
    let w = line.split(separator: " ").map(String.init)
    switch w[0] {
    case "opts":
        for kv in w.dropFirst() {
            let p = kv.split(separator: "=").map(String.init)
            let v = Int(p[1])!
            switch p[0] {
            case "sl": model.watchSettings.showSpeedLimit = v == 1
            case "mode": model.watchSettings.mapMode = v
            case "rd": model.watchSettings.roadDetail = WatchSettings.RoadDetail(rawValue: v)!
            case "sn": model.watchSettings.showStreetNames = v == 1
            case "blk": model.watchSettings.showBlocks = v == 1
            case "al": model.watchSettings.showAlerts = v == 1
            default: fatalError(kv)
            }
        }
    case "features": useFeatures = w[1] == "1"
    case "dest": model.destination = w[1] == "1" ? coord(2000, 900) : nil
    case "prepare":
        model.prepare(routes[w[1]]!, features: useFeatures ? features() : MapFeatures(), isReroute: w[2] == "1")
    case "deliver":
        routeCounter += 1
        model.delivered(routeCounter)
    case "fix":
        let t = Double(w[1])!
        fakeNow = t
        let loc = CLLocation(coordinate: coord(Double(w[2])!, Double(w[3])!), altitude: 0,
                             horizontalAccuracy: Double(w[4])!, verticalAccuracy: 0,
                             course: Double(w[5])!, speed: Double(w[6])!, timestamp: Date(timeIntervalSince1970: t))
        model.streamWatchLocation(loc, force: w.count > 7 && w[7] == "force")
    case "wreroute":
        fakeNow = Double(w[1])!
        let c = coord(Double(w[2])!, Double(w[3])!)
        model.watchReroute(CLLocation(latitude: c.latitude, longitude: c.longitude))
    case "fail": model.rerouteFailed()
    case "started": model.lastViewportCenter = nil
    case "end": model.endWatchTrip()
    default: fatalError(line)
    }
    await flush()
    print("  off=\(model.offState)")
}
