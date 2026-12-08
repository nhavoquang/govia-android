import Foundation

enum L10n { static var code = "vi" }

// Same stored properties and defaults as govia-ios WatchSettings.swift; the computed part below is pasted verbatim.
struct WatchSettings {
    enum Zoom: Int { case near = 0, medium = 1, far = 2 }
    enum MapTheme: String { case dark, light }
    enum FaceShape: String { case rectangle, round }
    enum RoadDetail: Int { case light = 0, medium = 1, full = 2 }
    var showClock = false
    var clockRect = CGPoint(x: 0.775, y: 0.046)
    var clockRound = CGPoint(x: 0.70, y: 0.20)
    var hudTripRect = CGPoint(x: 0.16, y: 0.42)
    var hudSlRect = CGPoint(x: 0.17, y: 0.75)
    var hudExt1Rect = CGPoint(x: 0.16, y: 0.17)
    var hudExt2Rect = CGPoint(x: 0.16, y: 0.62)
    var hudTripRound = CGPoint(x: 0.20, y: 0.42)
    var hudSlRound = CGPoint(x: 0.22, y: 0.72)
    var hudExt1Round = CGPoint(x: 0.22, y: 0.22)
    var hudExt2Round = CGPoint(x: 0.22, y: 0.58)
    var faceShape = FaceShape.rectangle
    var autoStart = true
    var vibrate = true
    var keepScreenOn = true
    var zoom = Zoom.near
    var theme = MapTheme.dark
    var roadDetail = RoadDetail.light
    var showBlocks = false
    var showAlerts = false
    var showZoomCtrl = false
    var mapMode = 0
    var gameMode25D = false
    var wristOffsetDeg = 0
    var dynamicFrameIntervalMs: Int {
        switch roadDetail {
        case .light: return 280
        case .medium: return 240
        case .full: return 180
        }
    }
    var dynamicSmoothRadiusM: Int { roadDetail == .full ? 240 : 160 }
    var dynamicMaxLabels: Int { roadDetail == .full ? 6 : 3 }

    /// {"t":"cfg",...}; includes dynamic quality params (`dt`, `smR`, `ml`, `sb`, `sa`, `sz`) and `hud` permille layout.
    var message: String {
        func permille(_ p: CGPoint) -> String { "[\(Int((p.x * 1000).rounded())),\(Int((p.y * 1000).rounded()))]" }
        func pm(_ v: CGFloat) -> Int { max(0, min(1000, Int((v * 1000).rounded()))) }
        let trip = faceShape == .round ? hudTripRound : hudTripRect
        let sl = faceShape == .round ? hudSlRound : hudSlRect
        let e1 = faceShape == .round ? hudExt1Round : hudExt1Rect
        let e2 = faceShape == .round ? hudExt2Round : hudExt2Rect
        let hud = "[\(pm(trip.x)),\(pm(trip.y)),\(pm(sl.x)),\(pm(sl.y)),\(pm(e1.x)),\(pm(e1.y)),\(pm(e2.x)),\(pm(e2.y))]"
        let isGT = roadDetail == .full
        return "{\"t\":\"cfg\",\"as\":\(autoStart ? 1 : 0),\"vb\":\(vibrate ? 1 : 0),\"ks\":\(keepScreenOn ? 1 : 0),\"zm\":\(zoom.rawValue),\"th\":\"\(theme.rawValue)\",\"lg\":\"\(L10n.code)\",\"ck\":\(showClock ? 1 : 0),\"cr\":\(permille(clockRect)),\"cc\":\(permille(clockRound)),\"wo\":\(wristOffsetDeg),\"m\":\(mapMode),\"g25\":\(gameMode25D ? 1 : 0),\"dt\":\(dynamicFrameIntervalMs),\"smR\":\(dynamicSmoothRadiusM),\"ml\":\(dynamicMaxLabels),\"sb\":\(isGT && showBlocks ? 1 : 0),\"sa\":\(isGT && showAlerts ? 1 : 0),\"sz\":\(isGT && showZoomCtrl ? 1 : 0),\"hud\":\(hud)}"
    }

}
