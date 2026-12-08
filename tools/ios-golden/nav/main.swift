import Foundation

// Golden-vector generator for core/nav: runs the unmodified iOS GuidanceTracker, VoiceGuidance logic,
// RerouteGate and NavModel distance/duration texts (copied by extract.ps1) on drives along real OSRM routes.
// Usage: navgen <folder with OSRM *.json fixtures> <fixture names...>
// `NavGoldenTest.kt` must print the same lines.

func b(_ d: Double) -> String { String(d.bitPattern, radix: 16) }

func ev(_ e: GuidanceTracker.Event) -> String {
    switch e {
    case .approaching(let t, let m): return "approaching(\(t),\(m))"
    case .turnNow(let t): return "turnNow(\(t))"
    case .offRoute: return "offRoute"
    case .arrived: return "arrived"
    }
}

/// Fake drive: two fixes per route segment, small sideways wobble, an excursion off the route,
/// a jump back, and some fixes too inaccurate to use. Plain arithmetic only, so Kotlin can repeat it bit for bit.
func drive(_ c: [CLLocationCoordinate2D]) -> [(CLLocationCoordinate2D, Double)] {
    var out: [(CLLocationCoordinate2D, Double)] = []
    for i in 0..<(c.count - 1) {
        for f in [0.0, 0.5] {
            let n = out.count
            var lat = c[i].latitude + (c[i + 1].latitude - c[i].latitude) * f
            let lon = c[i].longitude + (c[i + 1].longitude - c[i].longitude) * f
            lat += Double(n % 3 - 1) * 0.00004
            if n >= 40 && n < 48 { lat += 0.0008 }
            var acc = 10.0
            if n % 13 == 7 { acc = 60 }
            if n == 70, out.count > 20 { out.append(out[n - 20]); continue }
            if n % 50 == 30 { out.append(out[n - 3]); continue }
            out.append((CLLocationCoordinate2D(latitude: lat, longitude: lon), acc))
        }
    }
    out.append((c[c.count - 1], 5))
    return out
}

let args = CommandLine.arguments
for name in args.dropFirst(2) {
    print("== drive \(name)")
    let data = try! Data(contentsOf: URL(fileURLWithPath: args[1] + "/" + name + ".json"))
    let route = try! RoutingService.parseAll(data)[0]
    var tracker = GuidanceTracker(route: route)
    print("along n=\(tracker.along.count) total=\(b(tracker.totalMeters)) turns=\(tracker.turnAlong.map { b($0) }.joined(separator: ","))")
    let voiceVi = VoiceGuidance()
    let voiceEn = VoiceGuidance()
    for (i, fix) in drive(route.coordinates).enumerated() {
        let events = tracker.update(fix.0, accuracy: fix.1)
        let m = tracker.metersToNextTurn.map { b($0) } ?? "nil"
        print("f\(i) p=\(b(tracker.progress)) n=\(tracker.nextTurn.map { String($0) } ?? "nil") m=\(m) r=\(b(tracker.remainingMeters)) e=\(events.map(ev).joined(separator: ","))")
        for e in events {
            for vi in [true, false] {
                useVietnamese = vi
                let t = tracker.text(for: e, destinationName: "Chợ Bến Thành")
                print("  text \(vi ? "vi" : "en") \(t.title) | \(t.body)")
            }
            useVietnamese = true
        }
        if let meters = tracker.metersToNextTurn, let turn = tracker.nextTurn {
            let t = tracker.route.turns[turn]
            for (vi, voice) in [(true, voiceVi), (false, voiceEn)] {
                useVietnamese = vi
                let before = voice.spoken.count
                voice.update(turnIndex: turn, turn: t, distanceMeters: meters)
                for s in voice.spoken.dropFirst(before) { print("  say \(vi ? "vi" : "en") \(s)") }
                if i % 5 == 0 {
                    let action = GuidanceTracker.action(t.direction)
                    let street = t.street.isEmpty ? "" : " · \(t.street)"
                    print("  status \(vi ? "vi" : "en") " + GuidanceTracker.capitalized(action) + L(" sau ", " in ") + NavModel.distanceText(meters) + street)
                }
            }
            useVietnamese = true
        }
    }
    // Arrival through the voice path (distance to the "arrive" turn).
    if let last = route.turns.last {
        for d in [400.0, 36, 35, 10] {
            voiceVi.update(turnIndex: route.turns.count - 1, turn: last, distanceMeters: d)
        }
        print("  voice arrival \(voiceVi.spoken.last ?? "")")
    }
}

print("== voice table")
let samples: [RouteTurn] = ["left", "right", "sharp_left", "sharp_right", "uturn", "straight", "weird"].flatMap { d in
    ["", "Đường Trần Phú"].map { RouteTurn(direction: d, distance: 0, street: $0, location: CLLocationCoordinate2D(latitude: 0, longitude: 0)) }
}
for vi in [true, false] {
    useVietnamese = vi
    for (k, t) in samples.enumerated() {
        for d in [400.0, 320, 319.9, 300, 274.9, 275, 125, 110.1, 110, 90, 70, 20] {
            let v = VoiceGuidance()
            v.update(turnIndex: k, turn: t, distanceMeters: d)
            print("voice \(vi ? "vi" : "en") \(t.direction) \(t.street.isEmpty ? "-" : "s") \(b(d)) \(v.spoken.first ?? "nil")")
        }
    }
}
useVietnamese = true

print("== texts")
for m in [0.0, 4.9, 5, 14.99, 15, 25, 994.9, 995, 999.9, 1000, 1049.9, 1050, 1250, 1350, 12_345, 99_950] {
    print("dist \(b(m)) \(NavModel.distanceText(m))")
}
for s in [0.0, 29, 30, 89, 90, 3_569, 3_570, 3_600, 5_430, 86_400] {
    useVietnamese = true
    let v = NavModel.durationText(s)
    useVietnamese = false
    print("dur \(b(s)) \(v) | \(NavModel.durationText(s))")
}
useVietnamese = true
for a in ["left", "right", "sharp_left", "sharp_right", "uturn", "arrive", "straight", "x"] {
    useVietnamese = true
    let v = GuidanceTracker.action(a)
    useVietnamese = false
    print("action \(a) \(v) | \(GuidanceTracker.action(a)) | \(GuidanceTracker.capitalized(v))")
}
useVietnamese = true
for m in [0.0, 4.9, 5, 14.9, 15, 25, 35, 299.9] { print("round10 \(b(m)) \(GuidanceTracker.round10(m))") }

print("== gate")
var gate = RerouteGate()
let steps: [(Int?, Int, Bool, Double)] = [(nil, 5, false, 0), (4, 5, false, 1), (5, 5, true, 2), (6, 5, true, 21.9),
                                          (nil, 5, true, 22.1), (nil, 5, false, 23), (nil, 5, true, 42.9), (nil, 5, true, 43.1)]
for (id, cur, busy, t) in steps {
    print("gate \(id.map { String($0) } ?? "nil") \(cur) \(busy) \(t) \(gate.shouldStart(routeId: id, currentId: cur, busy: busy, now: Date(timeIntervalSince1970: t)))")
}
