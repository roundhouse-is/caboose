import UIKit

/// The state of the camera in Live, with the rules of `Look` on Android. The clock is passed in, and the picture itself is never in here.
nonisolated struct LiveLook: Equatable {
    enum Lamp { case off, on, sending }
    enum Notice { case lost, idle }
    var camera = false
    /// A picture is taken each time somebody has spoken.
    var each = false
    /// When the picture was taken that waits for the next words.
    var taken: Date?
    /// From the end of the words until the server has read them.
    var sending = false
    var active = Date.distantPast, tapped = Date.distantPast
    /// How many pictures went out in this session.
    var sent = 0

    static let lasts = 60.0, idle = 300.0
    /// Taps closer together than this are one tap.
    static let gap = 0.8

    static func on(_ now: Date, sent: Int = 0) -> LiveLook { LiveLook(camera: true, active: now, sent: sent) }
    /// Every way in which the camera stops drops the picture and the switch with it.
    mutating func off() { self = LiveLook(sent: sent) }

    var lamp: Lamp { !camera ? .off : sending ? .sending : .on }
    var canLook: Bool { camera && !sending }
    /// False when the tap does not count.
    mutating func look(_ now: Date) -> Bool {
        guard canLook, now.timeIntervalSince(tapped) >= LiveLook.gap else { return false }
        taken = now; tapped = now; active = now
        return true
    }
    /// A new picture is taken for what was just said.
    var takes: Bool { camera && each && !sending }
    func usable(_ now: Date) -> Bool { camera && taken.map { now.timeIntervalSince($0) <= LiveLook.lasts } == true }
    mutating func begin(_ now: Date) { sending = true; taken = nil; active = now }
    mutating func end(sent one: Bool) { if sending { sending = false; sent += one ? 1 : 0 } }
    mutating func every(_ on: Bool) { if camera { each = on } }

    /// Once a second while the camera is on.
    mutating func tick(_ now: Date) -> Notice? {
        guard camera else { return nil }
        if !sending, now.timeIntervalSince(active) >= LiveLook.idle { off(); return .idle }
        if let taken, now.timeIntervalSince(taken) > LiveLook.lasts { self.taken = nil; return .lost }
        return nil
    }

    static func pictures(_ n: Int) -> String { n == 1 ? "1 picture" : "\(n) pictures" }
    var idleLine: String { "Camera off after 5 minutes without a look." + (sent == 0 ? "" : " \(LiveLook.pictures(sent)) \(sent == 1 ? "was" : "were") sent before that.") }
    var ready: String? { camera && taken != nil ? "Picture ready. It goes with your next words." : nil }

    /// Stands with the question in place of the picture, so later requests stay small. The same words as on Android, because a backup takes them along.
    static let marker = "[Looked at 1 frame]"
    static func stored(_ text: String, _ looked: Bool) -> String { looked ? "\(text)\n\(marker)" : text }
    /// A question as a person reads it.
    static func shown(_ text: String) -> String { text.hasSuffix(marker) ? text.dropLast(marker.count) + "With a picture from the camera." : text }
}

/// Size and quality of a picture that leaves the iPhone.
nonisolated enum Frame {
    static let edge = 1024.0, most = 300_000
    static let qualities = [0.8, 0.7, 0.6, 0.5]

    /// Steps down only while the result is too large. The last one goes as it is.
    static func encode(_ make: (Double) -> Data?) -> Data? {
        var out: Data?
        for q in qualities { out = make(q); if let out, out.count <= most { break } }
        return out
    }
    /// Upright, and without the place and the details of the camera, because it is made again from its points.
    @concurrent static func of(_ photo: Data) async -> Data? {
        guard let small = Pictures.small(photo, edge) else { return nil }
        return encode { small.jpegData(compressionQuality: $0) }
    }
}
