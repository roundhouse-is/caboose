import Foundation

/// Whether "Your computer" exists in this app. Everything of it asks here and nowhere else.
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
        if let real { return real.line(id, key) }
        return door.flatMap { PlainLine(door: $0).with(key) }
    }

    /// The computer that a debug build talks to, from `CABOOSE_COMPUTER_DOOR`: `line` for real ones, the address of a pretend one, or `pretend` for
    /// those inside of the app, see `PretendComputers`. Not in `Debug`, so that the two halves stand side by side.
    static let door = address(ProcessInfo.processInfo.environment["CABOOSE_COMPUTER_DOOR"])
    static let pretend = PretendComputers(door: door)
    /// The lines to real computers.
    static let real: RealLines? = door == "line" ? { let lines = RealLines(model: PhoneName.model(PhoneName.code)); lines.follow(); return lines }() : nil
    /// Nil at an address: the line there connects without a square.
    static var meeting: (any ComputerMeeting)? { pretend ?? real }
    @MainActor static var standIn: (any ComputerStandIn)? { pretend.flatMap { $0.withCamera ? nil : $0 } ?? (real == nil ? nil : square) }
    /// The code of a real computer from `CABOOSE_COMPUTER_CODE`, for a phone without a camera that could see it.
    @MainActor private static let square = ProcessInfo.processInfo.environment["CABOOSE_COMPUTER_CODE"].map(Square.init)
    private struct Square: ComputerStandIn { let code: String; var camera: ComputerCamera.May? { nil }; func yes() {} }
    /// Nil when the phone itself says whether it is on mobile data.
    @MainActor static var mobile: Bool? { pretend?.mobile }
    /// What is free on this phone, in the place of the real number.
    @MainActor static var free: Int64? { pretend?.free }
    /// In the place of the one that asks for face, finger or code, which a simulator has not.
    static var pickKey: (any PickKey)? { pretend }

    static func address(_ given: String?) -> String? {
        var s = (given ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        while s.hasSuffix("/") { s.removeLast() }
        return s.isEmpty ? nil : s
    }
    #else
    /// A release build, TestFlight too, knows no pretend computer and has no way to be given one. It uses the real line alone.
    static let door: String? = "line"
    static let typedCodes = false
    /// The lines to real computers.
    static let real: RealLines? = { let lines = RealLines(model: PhoneName.model(PhoneName.code)); lines.follow(); return lines }()
    static var meeting: (any ComputerMeeting)? { real }
    @MainActor static var standIn: (any ComputerStandIn)? { nil }
    @MainActor static var mobile: Bool? { nil }
    @MainActor static var free: Int64? { nil }
    static var pickKey: (any PickKey)? { nil }
    static func line(_ id: ComputerId, _ key: String) -> (any ComputerLine)? { real?.line(id, key) }
    #endif
}
