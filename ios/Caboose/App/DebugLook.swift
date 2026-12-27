#if DEBUG
import UIKit

/// Lets a shot test switch the look in place, so it takes light and dark in one launch: a UI test posts the Darwin notice
/// `is.roundhouse.caboose.debug.look.light` or `.dark`, and the app answers with `.look.done` when the screen shows it. The simulator's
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
        shown?.stop()
        shown = Shown(OpenSheets.style(look)) {
            CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName((prefix + "done") as CFString), nil, nil, true)
        }
    }

    /// Follows the frames of the screen. The views take a look some turns after it was set, and a slow Mac draws them later still: an answer on
    /// the next turn stored pictures of the look before.
    private static var shown: Shown?
    private final class Shown: NSObject {
        private let style: UIUserInterfaceStyle, done: () -> Void
        private var link: CADisplayLink?, frames = 0, right = 0
        init(_ style: UIUserInterfaceStyle, _ done: @escaping () -> Void) {
            self.style = style; self.done = done
            super.init()
            link = CADisplayLink(target: self, selector: #selector(frame))
            link?.add(to: .main, forMode: .common)
        }
        func stop() { link?.invalidate(); link = nil }
        /// Done two frames after everything has the look, so that it was drawn and shown. A screen with a look of its own, such as Live, never
        /// takes another, and is done after 60 frames.
        @objc private func frame() {
            frames += 1
            right = taken ? right + 1 : 0
            guard right > 2 || frames > 60 else { return }
            stop(); done()
        }
        private var taken: Bool {
            UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).filter { !$0.isHidden && $0.windowLevel == .normal }.allSatisfy { w in
                var page = w.rootViewController
                while let p = page { if p.traitCollection.userInterfaceStyle != style { return false }; page = p.presentedViewController }
                return true
            }
        }
    }
}

/// A C callback captures nothing, so the look comes from the name of the notice.
private nonisolated func heardLook(_: CFNotificationCenter?, _: UnsafeMutableRawPointer?, _ name: CFNotificationName?, _: UnsafeRawPointer?, _: CFDictionary?) {
    let dark = (name?.rawValue as String?)?.hasSuffix(".dark") == true
    Task { @MainActor in DebugLook.apply(dark ? .dark : .light) }
}
#endif
