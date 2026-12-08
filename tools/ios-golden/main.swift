import Foundation

// Golden-vector generator: runs the unmodified iOS WatchPacker on fixed fixtures and prints
// "== case" headers followed by one output line each. The Kotlin port must produce the same lines.

let origin = CLLocationCoordinate2D(latitude: 21.0245, longitude: 105.8412)

func coord(_ x: Double, _ y: Double) -> CLLocationCoordinate2D {
    CLLocationCoordinate2D(latitude: origin.latitude + y / 110_540,
                           longitude: origin.longitude + x / (cos(origin.latitude * .pi / 180) * 111_320))
}

func fixtureRoute() -> RouteResult {
    var pts: [CLLocationCoordinate2D] = []
    for i in 0..<400 {
        let x = Double(i) * 23.0
        let y = (i % 2 == 0 ? 0.0 : 35.0) + Double(i / 50) * 120
        pts.append(coord(x, y))
    }
    var turns: [RouteTurn] = []
    for k in stride(from: 40, to: 400, by: 40) {
        turns.append(RouteTurn(direction: k % 80 == 0 ? "left" : "right", distance: 900,
                               street: "Phố \"Hàng\" Trống \\ \(k)", location: pts[k]))
    }
    turns.append(RouteTurn(direction: "arrive", distance: 120, street: "Hồ Hoàn Kiếm", location: pts.last!))
    return RouteResult(coordinates: pts, distance: 9_800, duration: 1_500, turns: turns)
}

func fixtureFeatures() -> MapFeatures {
    var f = MapFeatures()
    for i in 0..<60 {
        let y = Double(i % 10) * 40 - 100
        f.roads.append(RoadLine(cls: i % 4, name: i % 3 == 0 ? "Đường Trần Hưng Đạo \(i)" : (i % 3 == 1 ? "Kiệt 152 Lý Tự Trọng" : nil),
                                points: (0..<25).map { coord(Double(i) * 150 + Double($0) * 30, y + Double($0 % 3) * 8) }))
    }
    func routePoint(_ i: Int) -> CLLocationCoordinate2D {
        let zig: Double = i % 2 == 0 ? 0 : 35
        let step: Double = Double(i / 50) * 120
        return coord(Double(i) * 23, zig + step)
    }
    f.roads.append(RoadLine(cls: 3, name: nil, points: (0..<88).map(routePoint), maxspeed: 50))
    f.roads.append(RoadLine(cls: 3, name: nil, points: (87..<150).map(routePoint), maxspeed: 60))
    f.green.append(WaterArea(points: (0..<40).map { k in
        let a = Double(k) / 40 * 2 * .pi
        return coord(600 + 120 * cos(a), -200 + 80 * sin(a))
    }))
    for k in 0..<30 {
        f.places.append(MapPlace(kind: k % 2 == 0 ? "a" : "h", name: "Phường \"Hàng\" Bạc \(k)", location: coord(Double(k) * 300, 150)))
    }
    f.places.append(MapPlace(kind: "a", name: "Quá xa", location: coord(0, 5000)))
    f.water.append(WaterArea(points: (0..<200).map { k in
        let a = Double(k) / 200 * 2 * .pi
        return coord(2000 + 300 * cos(a), 300 + 180 * sin(a))
    }))
    return f
}

func header(_ name: String) { print("== " + name) }
func lines(_ name: String, _ out: [String]) { header(name); out.forEach { print($0) } }

lines("encodeInt", [0, 1, -1, 15, -16, 16, 1000, -43, 31, 32, -32, 1023, 1024, -1025, 123456789, -987654321].map(WatchPacker.encodeInt))
lines("encodeRoute.spec", WatchPacker.encodeRoute([[-2, 0], [-3, -43], [-72, -40]]))

var packed = WatchPacker.build(route: fixtureRoute(), features: fixtureFeatures())!
packed.destinationName = "Hồ \"Gươm\" – Hoàn Kiếm, Hà Nội, Việt Nam rất dài rất dài"
packed.mode = "moto"
lines("messages.full", WatchPacker.messages(for: packed, routeId: 7))

var packedCar = packed
packedCar.mode = "car"
packedCar.wristOffsetDeg = -35
packedCar.destinationName = "A/B \\ C\tD\u{1}"
lines("messages.car", WatchPacker.messages(for: packedCar, routeId: 8))

let bare = WatchPacker.build(route: fixtureRoute(), features: MapFeatures())!
lines("messages.bare", WatchPacker.messages(for: bare, routeId: 1))

for rd in 0...2 {
    lines("slim.rd\(rd)", WatchPacker.slimMessages(for: packed, routeId: 11, roadDetail: rd))
}

let longPts = (0..<1200).map { coord(Double($0) * 20, Double(($0 % 3) * 18)) }
let longRoute = RouteResult(coordinates: longPts, distance: 25_000, duration: 2_400,
                            turns: [RouteTurn(direction: "right", distance: 9_000, street: "Giữa", location: longPts[450]),
                                    RouteTurn(direction: "arrive", distance: 16_000, street: "Đích", location: longPts.last!)])
let builtLong = WatchPacker.build(route: longRoute, features: fixtureFeatures())!
lines("slim.long", WatchPacker.slimMessages(for: builtLong, routeId: 15))

// Live position packets (fixed timestamp so output is deterministic).
let ts = Date(timeIntervalSince1970: 1_765_000_000)
func loc(_ x: Double, _ y: Double, acc: Double, course: Double, speed: Double) -> CLLocation {
    CLLocation(coordinate: coord(x, y), altitude: 5, horizontalAccuracy: acc, verticalAccuracy: 10,
               course: course, speed: speed, timestamp: ts)
}
lines("pos", [
    WatchPacker.positionMessage(location: loc(120, 80, acc: 8, course: 90, speed: 9.5), routeId: 12),
    WatchPacker.positionMessage(location: loc(120, 80, acc: 8, course: 90, speed: 12.0), routeId: 7, seq: 42,
                                lockedHeading: 88, off: 1, anchor: (140, 60)),
    WatchPacker.positionMessage(location: loc(120, 80, acc: 8, course: 270, speed: 0.8), routeId: 7, seq: 43,
                                lockedHeading: 182, off: 0, anchor: nil),
    WatchPacker.positionMessage(location: loc(-50, 300, acc: 25, course: -1, speed: -1), routeId: 3, seq: 1),
    WatchPacker.positionMessage(location: loc(500, 900, acc: 5, course: 359.6, speed: 15), routeId: 9, seq: 77,
                                tsMs: 1_765_000_000_123, sl: 50, nsl: 60, mode: 1, traveledM: 1234, turnDistM: 56,
                                turnName: "Phố Trần Xuân Soạn kéo dài thêm nữa", ext1: "Đèn đỏ phía trước rất gần", ext1Color: 2,
                                ext2: "Camera", ext2Color: 5),
    WatchPacker.positionMessage(location: loc(10, 10, acc: 3, course: 45, speed: 20), routeId: 9, seq: 78,
                                off: 2, traveledM: 10, turnDistM: -5, turnName: "Ngắn"),
])

let feats = fixtureFeatures()
let center = coord(120, 80)
lines("vp", [
    WatchPacker.viewportMessage(features: feats, origin: origin, center: center, heading: 90, routeId: 12) ?? "nil",
    WatchPacker.viewportMessage(features: feats, origin: origin, center: center, heading: nil, routeId: 12, roadDetail: 0) ?? "nil",
    WatchPacker.viewportMessage(features: feats, origin: origin, center: coord(2000, 200), heading: 180, routeId: 12,
                                greyZ: "0011", nextTurnStreet: "Trần Hưng Đạo", roadDetail: 2,
                                showBlocks: true, showAlerts: true) ?? "nil",
    WatchPacker.viewportMessage(features: feats, origin: origin, center: center, heading: 10, routeId: 12,
                                includeLabels: false) ?? "nil",
    WatchPacker.viewportMessage(features: MapFeatures(), origin: origin, center: center, heading: 10, routeId: 12,
                                includeLabels: false) ?? "nil",
    WatchPacker.greyOverlayMessage(greyZ: WatchPacker.encodeDeltaPath([[0, 0], [10, -5], [40, 20]]), routeId: 12),
])

let oldCoords = (0...20).map { coord(Double($0) * 40, 0) }
let newA = [coord(120, 60), coord(220, 45), coord(320, 0), coord(440, 0), coord(600, 0)]
let newB = (0...10).map { coord(120, 60 + Double($0) * 50) }
func describe(_ c: WatchPacker.RerouteCase) -> String {
    switch c {
    case .rejoinOldRoute(let a, let grey): return "A \(a.0),\(a.1) \(grey.map { "\($0[0]):\($0[1])" }.joined(separator: " "))"
    case .branchNewDirection(let a): return "B \(a.0),\(a.1)"
    }
}
lines("reroute", [
    describe(WatchPacker.classifyReroute(oldCoords: oldCoords, newCoords: newA, newOrigin: newA[0], deviationOrigin: coord(120, 60))),
    describe(WatchPacker.classifyReroute(oldCoords: oldCoords, newCoords: newB, newOrigin: newB[0], deviationOrigin: coord(120, 60))),
])

lines("labels", ["Đường Trần Hưng Đạo", "phố huế", "Quốc lộ 1A đoạn qua thành phố Đà Nẵng dài", "Hẻm 51", "Kim Mã"].flatMap {
    [WatchPacker.vietnameseStreetLabel($0), WatchPacker.asciiStreetLabel($0)]
} + [WatchPacker.trimWholeWords("  Nguyễn Văn Linh nối dài  ", maxChars: 12), WatchPacker.trimWholeWords("Supercalifragilistic", maxChars: 8)])

let spd = [[0, 50], [820, 60], [2400, 0]]
lines("speedInfo", [0.0, 700, 820, 2300, 5000].map { t -> String in
    let r = WatchPacker.speedLimitInfo(at: t, speeds: spd)
    return "\(r.sl) \(r.nsl) \(r.distToChange == .greatestFiniteMagnitude ? "inf" : String(Int(r.distToChange)))"
} + [{ let r = WatchPacker.speedLimitInfo(at: 10, speeds: [[30, 40]]); return "\(r.sl) \(r.nsl) \(Int(r.distToChange))" }()])

lines("inferredSpeeds", [WatchPacker.inferredSpeedLimits(along: packed.route, roads: feats.roads, origin: origin).map { "\($0[0]):\($0[1])" }.joined(separator: " "),
                         WatchPacker.inferredSpeedLimits(along: [[0, 0], [5000, 5000]], roads: [], origin: origin).map { "\($0[0]):\($0[1])" }.joined(separator: " ")])

// Built structure summary (catches build() differences even when messages hide them).
header("build")
print("route \(packed.route.count) turns \(packed.turns.map { "\($0.at)" }.joined(separator: ","))")
print("roads \(packed.roads.count) pts \(packed.roads.reduce(0) { $0 + $1.points.count }) names \(packed.names.count) water \(packed.water.count) green \(packed.green.count) places \(packed.places.count) speeds \(packed.speeds.count)")
print("json " + WatchPacker.json("Phố \"Huế\" / \\ \n\t\u{8}\u{c}\r\u{1f}é😀"))

// Watch settings message (cfg).
header("cfg")
var cfg = WatchSettings()
print(cfg.message)
var cfg2 = WatchSettings()
cfg2.faceShape = .round; cfg2.roadDetail = .full; cfg2.showBlocks = true; cfg2.showZoomCtrl = true
cfg2.showClock = true; cfg2.clockRound = CGPoint(x: 0.6666, y: 0.12345); cfg2.hudSlRound = CGPoint(x: -0.2, y: 1.4)
cfg2.zoom = .far; cfg2.theme = .light; cfg2.wristOffsetDeg = -45; cfg2.mapMode = 1; cfg2.gameMode25D = true
cfg2.autoStart = false; cfg2.vibrate = false; cfg2.keepScreenOn = false
L10n.code = "en"
print(cfg2.message)
var cfg3 = WatchSettings()
cfg3.roadDetail = .medium; cfg3.showBlocks = true; cfg3.showAlerts = true
print(cfg3.message)