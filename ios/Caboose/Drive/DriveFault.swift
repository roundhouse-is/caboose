import Foundation

/// Why Drive did not do what was asked. The message is shown to the person and holds no token, file name or answer of Google. The cases are
/// those of the Android app, in `drive-faults.json`.
nonisolated struct DriveFault: Told, Equatable {
    enum Kind: String, CaseIterable {
        case offline, busy, signIn, apiOff, full, gone, damaged, refused
        /// Worth another try without the person.
        var passes: Bool { self == .offline || self == .busy }
    }
    let kind: Kind, message: String
    init(_ kind: Kind, _ message: String? = nil) { self.kind = kind; self.message = message ?? Self.line(kind) }
    var errorDescription: String? { message }

    static func line(_ k: Kind) -> String {
        switch k {
        case .offline: "Google Drive cannot be reached. Check the network, then try again."
        case .busy: "Google Drive is busy. Try again in a few minutes."
        case .signIn: "Google no longer accepts this sign-in. Sign in again. The backups in your Drive are still there."
        case .apiOff: "Google Drive is not switched on for this build of Caboose. Whoever made the build has to do that. Nothing is wrong with your iPhone or your account."
        case .full: "Your Google storage is full, so this backup was not saved. Backups already in your Drive are untouched. Free up space in your Google account, or back up without images and files."
        case .gone: "That backup is no longer in your Drive."
        case .damaged: "The file did not arrive whole. Try again."
        case .refused: "Google Drive refused the request."
        }
    }
    static let noScope = "This sign-in does not allow Caboose to save files in Drive. Sign in again and leave the Drive permission ticked."
    static let strange = DriveFault(.refused, "Google Drive sent an answer that Caboose does not understand.")

    private static let off: Set = ["accessNotConfigured", "SERVICE_DISABLED"], full: Set = ["storageQuotaExceeded"], scope: Set = ["insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT"]
    private static let busy: Set = ["rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded", "quotaExceeded", "backendError", "RATE_LIMIT_EXCEEDED"]

    /// Google names the cause in `error.errors[].reason`, in `error.details[].reason`, or in both.
    static func of(_ code: Int, _ body: Data) -> DriveFault {
        let e = JSON.parse(String(decoding: body, as: UTF8.self))?["error"]
        let why = Set(["errors", "details"].flatMap { e?[$0]?.items?.compactMap { $0["reason"]?.text } ?? [] })
        if code == 401 { return DriveFault(.signIn) }
        if !why.isDisjoint(with: off) { return DriveFault(.apiOff) }
        if !why.isDisjoint(with: full) || code == 507 { return DriveFault(.full) }
        if !why.isDisjoint(with: scope) { return DriveFault(.signIn, noScope) }
        if why.contains("domainPolicy") { return DriveFault(.refused, "Your organisation does not allow Caboose to use Google Drive. Use another account or a folder.") }
        if !why.isDisjoint(with: busy) || [408, 429].contains(code) || code >= 500 { return DriveFault(.busy) }
        if [404, 410].contains(code) { return DriveFault(.gone) }
        return DriveFault(.refused, "Google Drive refused the request (\(code)).")
    }
}
