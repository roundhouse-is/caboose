import QuickLook
import SwiftUI

/// Puts the cover into a window of its own, over every sheet and full-screen viewer of the app.
@MainActor final class AppCoverWindow {
    private var window: UIWindow?
    private var wanted = false
    /// The viewer on top when the cover came, if the lock closes it.
    private weak var leaving: UIViewController?
    private var waits: Task<Void, Never>?
    /// More than a viewer needs to close. The cover never stays over the active app.
    private static let most: Duration = .seconds(3)

    func show(_ look: Settings.Look, closes: Bool, identifier: String = "lock-cover") {
        wanted = true
        guard window == nil, let scene = UIApplication.shared.connectedScenes.lazy.compactMap({ $0 as? UIWindowScene }).first else { return }
        leaving = closes ? Self.top(scene) : nil
        let page = UIHostingController(rootView: AppCover(identifier: identifier)), w = UIWindow(windowScene: scene)
        page.view.accessibilityViewIsModal = true
        w.windowLevel = .alert + 1; w.overrideUserInterfaceStyle = OpenSheets.style(look)
        // It never becomes the key window, so the keyboard and the cursor stay where they are.
        w.rootViewController = page; w.isHidden = false; w.layoutIfNeeded()
        window = w
    }
    /// What is presented last, over all the others.
    private static func top(_ scene: UIWindowScene) -> UIViewController? {
        var top = scene.windows.lazy.compactMap { $0.rootViewController?.presentedViewController }.first
        while let next = top?.presentedViewController { top = next }
        return top
    }
    /// With `shut` the viewer under it closes, and the cover stays until that one is gone, however the app became active.
    func lift(shut: Bool) {
        wanted = false; waits?.cancel()
        guard window != nil else { return }
        guard shut, leaving != nil else { return drop() }
        waits = Task { [weak self] in
            let end = ContinuousClock.now + Self.most
            // Asked at each frame, since neither SwiftUI nor UIKit tells when the viewer of iOS is gone.
            while self?.leaving?.presentingViewController != nil, ContinuousClock.now < end { do { try await Task.sleep(for: .milliseconds(16)) } catch { return } }
            self?.drop()
        }
    }
    private func drop() {
        guard !wanted else { return }
        window?.isHidden = true; window = nil
    }
}

/// Shows the cover while the app is not active over a page under the lock, and lifts it once what the lock closes is gone.
struct CoverOverLock: ViewModifier {
    let under: Bool, look: Settings.Look, lock: AppLock
    @Environment(\.scenePhase) private var phase
    @State private var cover = AppCoverWindow()

    func body(content: Content) -> some View {
        let shown = phase != .active && under
        content
            .onChange(of: shown) { if shown { cover.show(look, closes: lock.closes) } }
            .onChange(of: phase) { if phase == .active { cover.lift(shut: lock.isShut) } }
            // Names on an open page hide again when the five minutes end.
            .task(id: lock.revision) {
                guard let left = lock.left, (try? await Task.sleep(for: .seconds(left))) != nil else { return }
                lock.look()
            }
    }
}

/// Pause-only app-switcher cover for temporary chats (#482).
/// Never uses a secure layer so in-app screenshots keep working (owner choice 5).
/// Honest limit: iOS offers no public API to delete a SpringBoard snapshot after capture;
/// showing synchronously on `willResignActive` / non-active `scenePhase` and calling
/// `ignoreSnapshotOnNextApplicationLaunch()` on background are the OS-supported controls.
struct CoverOverTemporary: ViewModifier {
    let active: Bool, suppressed: Bool, look: Settings.Look
    @Environment(\.scenePhase) private var phase
    @State private var cover = AppCoverWindow()

    private var shouldShow: Bool {
        !suppressed && TempChatCoverPolicy.shouldCover(isActive: phase == .active, temporaryVisible: active)
    }

    func body(content: Content) -> some View {
        content
            .onChange(of: shouldShow) { _, show in
                if show { cover.show(look, closes: false, identifier: "temp-cover") }
                else { cover.lift(shut: false) }
            }
            .onChange(of: phase) { _, now in
                if now == .active { cover.lift(shut: false) }
                else if shouldShow { cover.show(look, closes: false, identifier: "temp-cover") }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in
                if active && !suppressed { cover.show(look, closes: false, identifier: "temp-cover") }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in
                if TempChatCoverPolicy.shouldIgnoreSnapshotOnNextLaunch(temporaryVisible: active) {
                    UIApplication.shared.ignoreSnapshotOnNextApplicationLaunch()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                cover.lift(shut: false)
            }
            .onDisappear { cover.lift(shut: false) }
    }
}

/// A plain cover in theme colours over the app while a screen under the lock shows and the app is inactive.
struct AppCover: View {
    var identifier = "lock-cover"
    var body: some View {
        ZStack {
            Ink.ground
            Display("Caboose", 34)
        }
        .ignoresSafeArea()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Caboose")
        .accessibilityIdentifier(identifier)
    }
}

extension EnvironmentValues {
    /// What this view belongs to is under the lock of the app: a health folder, its page or a chat on it. Sheets take it over from their page.
    var underLock: Bool { get { self[UnderLockKey.self] } set { self[UnderLockKey.self] = newValue } }
}
private struct UnderLockKey: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// Whose private notes this view belongs to, for what the lock says over it. Sheets take it over from their page.
    @Entry var notesUnderLock: String? = nil
}

/// What becomes of a sheet or viewer when the lock shuts while it is open.
nonisolated enum WhenShut {
    /// It stays, with the lock over it, so that nothing typed is lost.
    case hides
    /// It closes, as there is nothing in it to lose.
    case closes
    /// It closes, and it may open while the lock is shut: a menu of a locked page.
    case menu
    /// It stays and goes on, and hides its own words: Live.
    case words

    /// It is gone once the lock has shut.
    var ends: Bool { self == .closes || self == .menu }
}

/// The one way to show something of a health folder over a page, see docs/design/health-folder.md. Nothing changes when the five minutes end,
/// so each of these looks again when the app comes back, and the cover stays until those that close are gone.
/// Each gives an `AnyView`. A page with many of them is else one value that grows with each, and `body` holds a copy of every step: the page of a
/// folder took 645 KB of the 1 MB that an iPhone gives the main thread, and the app ended.
extension View {
    /// `page` is one with a way back of its own, so it needs no Close.
    /// `paper` is one that the person made private, and not of Your health. `notes` is whose private notes it shows.
    func underLock(_ covered: Bool = false, _ when: WhenShut = .hides, page: Bool = false, paper: Bool = false, notes: String? = nil) -> some View { modifier(UnderLock(own: covered || notes != nil, when: when, page: page, paper: paper, notes: notes)) }

    func sheetUnderLock<V: View>(isPresented: Binding<Bool>, onDismiss: (() -> Void)? = nil, covered: Bool = false, paper: Bool = false, when: WhenShut = .hides, @ViewBuilder content: @escaping () -> V) -> some View {
        AnyView(sheet(isPresented: isPresented, onDismiss: onDismiss) { content().underLock(covered, when, paper: paper) })
    }
    func sheetUnderLock<I: Identifiable, V: View>(item: Binding<I?>, onDismiss: (() -> Void)? = nil, covered: @escaping (I) -> Bool = { _ in false }, paper: Bool = false, when: WhenShut = .hides, @ViewBuilder content: @escaping (I) -> V) -> some View {
        AnyView(sheet(item: item, onDismiss: onDismiss) { i in content(i).underLock(covered(i), when, paper: paper) })
    }
    func viewerUnderLock<V: View>(isPresented: Binding<Bool>, covered: Bool = false, @ViewBuilder content: @escaping () -> V) -> some View {
        AnyView(fullScreenCover(isPresented: isPresented) { content().underLock(covered, .closes) })
    }
    func viewerUnderLock<I: Identifiable, V: View>(item: Binding<I?>, covered: @escaping (I) -> Bool = { _ in false }, @ViewBuilder content: @escaping (I) -> V) -> some View {
        AnyView(fullScreenCover(item: item) { i in content(i).underLock(covered(i), .closes) })
    }
    /// The viewer of iOS. Nothing can lie over it, so it closes.
    func looksUnderLock(_ looks: Binding<URL?>, covered: Bool = false) -> some View { modifier(LooksUnderLock(looks: looks, own: covered)) }
}

private struct UnderLock: ViewModifier {
    let own: Bool, when: WhenShut, page: Bool, paper: Bool, notes: String?
    @Environment(\.notesUnderLock) private var notesAbove
    @Environment(\.underLock) private var above
    @Environment(AppModel.self) private var app: AppModel?
    @Environment(\.scenePhase) private var phase
    @Environment(\.dismiss) private var dismiss
    @State private var token = UUID()
    @State private var shows = false
    /// The lock counts it as an open page, also when what it shows is no longer covered.
    @State private var counts = false

    private var covered: Bool { own || above }
    private var shut: Bool {
        guard covered, let lock = app?.lock else { return false }
        _ = lock.revision
        return lock.isShut
    }

    func body(content: Content) -> some View {
        // In the background there is nobody to hide it from, and the picture of the app switcher is the cover.
        let away = shut && phase != .background, hidden = away && when != .menu && when != .words
        content
            .environment(\.underLock, covered).environment(\.notesUnderLock, whose)
            .opacity(hidden ? 0 : 1).allowsHitTesting(!hidden).accessibilityHidden(hidden)
            .overlay { if hidden { locked } }
            .onAppear {
                shows = true; enter()
                if hidden { unlock() }
            }
            .onDisappear { shows = false; leave() }
            // A paper that is not private any more stays open, and does not hold the lock open.
            .onChange(of: covered) { if !covered { leave() } else if shows { enter() } }
            .onChange(of: shut) { if !shut, shows { enter() } }
            .onChange(of: phase) { if phase == .active, shows { enter() } }
            .onChange(of: away) {
                guard away else { return }
                UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                closeShares()
                guard when.ends else { return }
                var now = Transaction(); now.disablesAnimations = true
                withTransaction(now) { dismiss() }
            }
    }
    private func enter() {
        guard covered, let lock = app?.lock else { return }
        counts = true; lock.screenShowed(token, closes: when.ends && !lock.isShut)
    }
    private func leave() {
        guard counts else { return }
        counts = false; app?.lock.screenLeft(token)
    }
    private var ofPaper: Bool { paper && !above }
    private var whose: String? { notes ?? notesAbove }
    private func unlock() { Task { _ = await app?.lock.unlock(reason: whose != nil ? PrivateNotes.reason : ofPaper ? PrivacyWords.unlock : HealthWords.lockReason) } }
    /// The share sheet of a `ShareLink` lies over the page and names what is shared. One in which another app is open stays, as the person may write there.
    private func closeShares() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows {
                var top = window.rootViewController
                while let next = top?.presentedViewController { top = next }
                if let share = top as? UIActivityViewController { share.dismiss(animated: false) }
            }
        }
    }

    private var locked: some View {
        ScrollView {
            VStack(spacing: 16) {
                Image(systemName: "lock.fill").font(.largeTitle).foregroundStyle(Ink.soft).accessibilityHidden(true)
                Text(whose != nil ? HealthWords.lockedPageTitle(PrivateNotes.name) : ofPaper ? PrivacyWords.lockedTitle : HealthWords.lockedPageTitle(HealthWords.yourHealth)).voice(.title).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                if let whose { Text(PrivateNotes.lockedBody(whose)).voice(.body, Ink.soft).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true) }
                Button(HealthWords.unlock) { unlock() }.buttonStyle(MainButton())
                if !page { Button("Close") { dismiss() }.buttonStyle(OutlineButton()) }
            }
            .padding(24).frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center, for: .alignment).scrollBounceBehavior(.basedOnSize).grounded()
    }
}

private struct LooksUnderLock: ViewModifier {
    @Binding var looks: URL?
    let own: Bool
    @Environment(\.underLock) private var above
    @Environment(AppModel.self) private var app: AppModel?
    @Environment(\.scenePhase) private var phase
    @State private var token = UUID()
    /// The open pages count as a screen under the lock, also when the view that opened them goes away first.
    @State private var counts = false

    func body(content: Content) -> some View {
        content
            .quickLookPreview($looks)
            .onChange(of: looks == nil, initial: true) { _, closed in if closed { leave() } else { enter() } }
            .onChange(of: phase) {
                guard phase != .background, looks != nil, counts else { return }
                enter()
                if app?.lock.isShut == true { looks = nil }
            }
            .onDisappear { looks = nil; leave() }
    }
    private func enter() {
        guard own || above || counts, let lock = app?.lock else { return }
        counts = true; lock.screenShowed(token, closes: !lock.isShut)
    }
    private func leave() {
        guard counts else { return }
        counts = false; app?.lock.screenLeft(token)
    }
}
