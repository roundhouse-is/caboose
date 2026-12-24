import Foundation

/// Whether "Your computer" exists in this app. Everything of it asks here and nowhere else. No release has an address, so there it is off for good.
nonisolated enum ComputerSwitch {
    static var on: Bool { ComputerBuild.door != nil }
}

nonisolated enum ComputerBuild {
    #if DEBUG
    /// The talks with the pretend program connect by a typed code. No page does.
    static let typedCodes = true

    /// The door is one computer, and `ComputerCatchUp` looks whether it is the right one.
    static func line(_ id: ComputerId, _ key: String) -> (any ComputerLine)? {
        if let pretend { return pretend.line(id) }
        return door.map { PlainLine(door: $0).with(key) }
    }

    /// The pretend computer that a debug build talks to, from `CABOOSE_COMPUTER_DOOR`: an address, or `pretend` for the one inside of the app, see
    /// `PretendComputers`. Not in `Debug`, so that the two halves stand side by side.
    static let door = address(ProcessInfo.processInfo.environment["CABOOSE_COMPUTER_DOOR"])
    static let pretend = PretendComputers(door: door)
    /// Nil at an address: the line there connects without a square.
    static var meeting: (any ComputerMeeting)? { pretend }
    @MainActor static var standIn: (any ComputerStandIn)? { pretend.flatMap { $0.withCamera ? nil : $0 } }
    /// Nil when the phone itself says whether it is on mobile data.
    @MainActor static var mobile: Bool? { pretend?.mobile }
    /// What is free on this phone, in the place of the real number.
    @MainActor static var free: Int64? { pretend?.free }

    static func address(_ given: String?) -> String? {
        var s = (given ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        while s.hasSuffix("/") { s.removeLast() }
        return s.isEmpty ? nil : s
    }
    #else
    /// A release build, TestFlight too, knows no pretend computer and has no way to be given one.
    static let door: String? = nil
    static let typedCodes = false
    static var meeting: (any ComputerMeeting)? { nil }
    @MainActor static var standIn: (any ComputerStandIn)? { nil }
    @MainActor static var mobile: Bool? { nil }
    @MainActor static var free: Int64? { nil }
    static func line(_ id: ComputerId, _ key: String) -> (any ComputerLine)? { nil }
    #endif
}
