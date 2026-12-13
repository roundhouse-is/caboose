import UIKit

/// The one thing that was deleted last. It is out of sight at once and goes for good when the time for Undo is over.
@Observable final class Removal<Thing> {
    private(set) var thing: Thing?
    @ObservationIgnored private let gone: (Thing) -> Void
    @ObservationIgnored private var timer: Task<Void, Never>?
    /// `gone` deletes it.
    init(_ gone: @escaping (Thing) -> Void) { self.gone = gone }

    /// Who listens to the screen has to hear of Undo first and then find it.
    static var seconds: Double {
        #if DEBUG
        if let s = Debug.undo { return s }
        #endif
        return seconds(reads: UIAccessibility.isVoiceOverRunning)
    }
    static func seconds(reads: Bool) -> Double { reads ? 60 : 5 }

    func start(_ t: Thing, seconds: Double = Removal.seconds) {
        finish()
        thing = t
        timer = Task { try? await Task.sleep(for: .seconds(seconds)); if !Task.isCancelled { finish() } }
    }
    func undo() { timer?.cancel(); thing = nil }
    func finish() {
        timer?.cancel()
        if let t = thing { thing = nil; gone(t) }
    }
}
