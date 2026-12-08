import Foundation

// The decision and phrase parts of iOS VoiceGuidance.swift, pasted verbatim by tools/ios-golden/nav/extract.ps1
// between the markers below; speech output is replaced by recording the text.
final class VoiceGuidance {
    var isEnabled = true
    var spoken: [String] = []
    private func speak(_ text: String) { if !text.isEmpty { spoken.append(text) } }
    func stop() {}
    // @@VOICE_STATE@@
    // @@VOICE_UPDATE@@
    // @@VOICE_PHRASES@@
}
