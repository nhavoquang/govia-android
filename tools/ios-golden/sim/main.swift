import Foundation

// Golden-vector generator for core/nav RouteSimulatorCore: runs the unmodified iOS RouteSimulator
// (copied by extract.ps1) along real OSRM routes and prints every fake GPS fix it emits.
// Usage: simgen <folder with OSRM *.json fixtures> <fixture names...>   `SimGoldenTest.kt` prints the same lines.

func b(_ d: Double) -> String { String(d.bitPattern, radix: 16) }

let sim = RouteSimulator()
sim.onLocation = { l in
    print("  fix \(b(l.coordinate.latitude)) \(b(l.coordinate.longitude)) c=\(b(l.course)) v=\(b(l.speed)) a=\(b(l.horizontalAccuracy))")
}

@MainActor func ticks(_ n: Int) async {
    sleepsLeft = n
    cancelled = false
    if let t = lastTask { await t() }
}

@MainActor func state() { print("  d=\(b(sim.simDist)) off=\(sim.offRouteActive) total=\(b(sim.totalDist))") }

let args = CommandLine.arguments
for name in args.dropFirst(2) {
    print("== route \(name)")
    let data = try! Data(contentsOf: URL(fileURLWithPath: args[1] + "/" + name + ".json"))
    let route = try! RoutingService.parseAll(data)[0]
    fakeNow = 1000
    sim.configure(route: route); print("> configure"); state()
    sim.speedKmh = 40
    sim.play(); print("> play 10"); await ticks(10); state()
    sim.jumpBeforeNextTurn(); print("> jump"); state()
    print("> ticks 3"); await ticks(3); state()
    sim.speedKmh = 80; print("> speed 80, ticks 6"); await ticks(6); state()
    sim.triggerOffRoute(); print("> off"); state()
    print("> ticks 12"); await ticks(12); state()
    sim.reset(); print("> reset"); state()
    sim.speedKmh = 0; print("> speed 0, ticks 2"); await ticks(2); state()
    sim.speedKmh = 60; print("> speed 60, ticks 30"); await ticks(30); state()
    sim.jumpBeforeNextTurn(); print("> jump"); state()
    sim.triggerOffRoute(seconds: 2); print("> off 2 s"); state()
    sim.speedKmh = 200; print("> speed 200, ticks 400"); await ticks(400); state()
    sim.jumpBeforeNextTurn(); print("> jump at end"); state()
}
