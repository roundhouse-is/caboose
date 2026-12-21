#if DEBUG
import Foundation

/// Lets a shot test switch the look in place, so it takes light and dark in one launch: a UI test posts the Darwin notice
/// `is.roundhouse.caboose.debug.look.light` or `.dark`, and the app answers with `.look.done` on the turn after the change. The simulator's
/// own appearance is not switched: FolderUITests found that a switch in a test ends the app. Listed in docs/reference/debug-flags.md.
enum DebugLook {
    static let prefix = "is.roundhouse.caboose.debug.look."
    private static weak var app: AppModel?

    static func hear(_ app: AppModel) {
        let first = Self.app == nil
        Self.app = app
        guard first else { return }
        let center = CFNotificationCenterGetDarwinNotifyCenter()
        for look in [Settings.Look.light, .dark] {
            CFNotificationCenterAddObserver(center, nil, heardLook, (prefix + look.rawValue) as CFString, nil, .deliverImmediately)
        }
    }

    fileprivate static func apply(_ look: Settings.Look) {
        app?.settings.look = look
        // On the next turn of the main queue, after the views took the change.
        DispatchQueue.main.async {
            CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName((prefix + "done") as CFString), nil, nil, true)
        }
    }
}

/// A C callback captures nothing, so the look comes from the name of the notice.
private nonisolated func heardLook(_: CFNotificationCenter?, _: UnsafeMutableRawPointer?, _ name: CFNotificationName?, _: UnsafeRawPointer?, _: CFDictionary?) {
    let dark = (name?.rawValue as String?)?.hasSuffix(".dark") == true
    Task { @MainActor in DebugLook.apply(dark ? .dark : .light) }
}
#endif
