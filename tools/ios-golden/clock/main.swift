import Foundation

// Golden-vector generator for core/watchproto ClockZone: runs the unmodified iOS ClockZone enum
// (ClockPositionPicker.swift, the part before the SwiftUI view) on a grid of wanted positions.
// `ClockZoneGoldenTest.kt` prints the same lines.

func b(_ d: CGFloat) -> String { String(Double(d).bitPattern, radix: 16) }

for shape in [WatchSettings.FaceShape.rectangle, .round] {
    let d = ClockZone.defaultPoint(shape)
    print("== \(shape.rawValue) default \(b(d.x)) \(b(d.y))")
    var i = 0
    while i <= 20 {
        var j = 0
        while j <= 20 {
            let wanted = CGPoint(x: CGFloat(i) / 20, y: CGFloat(j) / 20)
            let c = ClockZone.clamp(wanted, shape: shape)
            print("\(i) \(j) \(b(c.x)) \(b(c.y))")
            j += 1
        }
        i += 1
    }
    for x in stride(from: 200, through: 466, by: 13) {
        var line = "fits x=\(x)"
        for y in stride(from: 0, through: 480, by: 16) {
            line += ClockZone.fits(CGPoint(x: x, y: y), shape: shape) ? "1" : "0"
        }
        print(line)
    }
}
