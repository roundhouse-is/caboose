import SwiftUI

/// Puts the cover into a window of its own, over every sheet and full-screen viewer of the app.
@MainActor final class AppCoverWindow {
    private var window: UIWindow?
    private var wanted = false

    func show(_ look: Settings.Look) {
        wanted = true
        guard window == nil, let scene = UIApplication.shared.connectedScenes.lazy.compactMap({ $0 as? UIWindowScene }).first else { return }
        let page = UIHostingController(rootView: AppCover()), w = UIWindow(windowScene: scene)
        page.view.accessibilityViewIsModal = true
        w.windowLevel = .alert + 1; w.overrideUserInterfaceStyle = OpenSheets.style(look)
        // It never becomes the key window, so the keyboard and the cursor stay where they are.
        w.rootViewController = page; w.isHidden = false; w.layoutIfNeeded()
        window = w
    }
    /// A viewer that closes because the lock has shut may still be on its way out, and the cover stays until it is gone.
    func lift() {
        wanted = false
        guard let window else { return }
        var top = window.windowScene?.windows.first { $0 !== window && $0.rootViewController?.presentedViewController != nil }?.rootViewController
        while let next = top?.presentedViewController, !next.isBeingDismissed { top = next }
        let waits = top?.presentedViewController?.transitionCoordinator?.animate(alongsideTransition: nil) { [weak self] _ in self?.drop() }
        if waits != true { drop() }
    }
    private func drop() {
        guard !wanted else { return }
        window?.isHidden = true; window = nil
    }
}

/// A plain cover in theme colours over the app while a screen under the lock shows and the app is inactive.
struct AppCover: View {
    var body: some View {
        ZStack {
            Ink.ground
            Display("Caboose", 34)
        }
        .ignoresSafeArea()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Caboose")
        .accessibilityIdentifier("lock-cover")
    }
}
