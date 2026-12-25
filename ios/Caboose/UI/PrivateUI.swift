import SwiftUI

/// The words of a private paper, the same on Android. See docs/design/private-papers.md.
nonisolated enum PrivacyWords {
    static let make = "Make private", makeNote = "Opens only with your screen lock"
    static let back = "Not private any more", backNote = "Opens without the lock again"
    static let done = "Private. It opens with your screen lock.", undone = "Not private any more."
    static let `private` = "Private", unlock = "Unlock private papers", lockedTitle = "Private papers are locked", photo = "Photo"
    static let noLockTitle = "Set a screen lock on this phone first", noLock = "A private paper opens with the lock of your phone. This phone has none."
    static let offTitle = "The lock is off", off = "Private papers use it, and Your health does too.", turnOn = "Turn it on", notNow = "Not now"
    static let unreadable = "The file could not be read, so nothing was changed."
    /// "Private, PDF, 2 pages".
    static func line(_ rest: String) -> String { [`private`, rest].filter { !$0.isBlank }.joined(separator: ", ") }
    /// What VoiceOver says after the name of a paper that is shut.
    static let lockedValue = "Private, locked", lockedHint = "Opens with your screen lock."
}

extension View {
    /// One element with the name of what is shut, and nothing of what is in it.
    func spokenLocked(_ name: String) -> some View {
        accessibilityElement(children: .ignore).accessibilityLabel(name).accessibilityValue(PrivacyWords.lockedValue).accessibilityHint(PrivacyWords.lockedHint)
    }
}

extension AppModel {
    /// True while the lock is shut for something `covered` that has a place on an open page. It then shows no picture and no words. `away` is a
    /// page in the background: the picture for the app switcher is taken then.
    func hides(_ covered: Bool, away: Bool = false) -> Bool { covered && !lock.hides([0: ""], away: away).isEmpty }
    /// Does `open` at once, or after the screen lock when what it shows is `covered` and the lock is shut.
    func unlocked(_ covered: Bool, _ open: @escaping () -> Void) {
        guard covered, lock.isShut else { return open() }
        Task { if await lock.unlock(reason: PrivacyWords.unlock) { open() } }
    }
    /// True for a photo of a chat that asks, in whatever store that chat is.
    func asks(_ e: Entry, in media: Store) -> Bool { e.file.map { store.privates.asks(media.media.appending(path: $0)) } ?? false }
    /// True for the bill of a card in a chat, and so for its cut-outs: they are pictures of it, and those from before were tied to nothing.
    /// It asks too while Your bills is looked through for it.
    func asks(_ b: Bill, in media: Store) -> Bool { asks(b, in: media, medical: medical(b, in: media)) }
    func asks(_ b: Bill, in media: Store, medical: Bool?) -> Bool { b.original.map { store.privates.asks(media.media.appending(path: $0), medical: medical ?? true) } ?? false }
    /// True for what asks before it leaves the app: a file that asks, and a document with a picture that does. Reading that covers the picture alone.
    func asksToShare(_ f: Filed) -> Bool { if case .document(let d) = f { store.privates.shows(d.newest?.text ?? "", in: store.media) } else { asks(f) } }
    /// True for a file of a list that asks.
    func asks(_ f: Filed) -> Bool {
        switch f { case .picture(let e): asks(e, in: store); case .file(let a): store.privates.asks(a); case .chat, .document: false }
    }
    /// What the word about it hangs on. Nil for what is no paper: a chat, and a document or a picture that Caboose made.
    func key(_ f: Filed) -> PrivatePapers.Key? {
        switch f {
        case .picture(let e): e.role == .user ? e.file.flatMap { store.privates.key(store.media.appending(path: $0)) } : nil
        case .file(let a): store.privates.key(a)
        case .chat, .document: nil
        }
    }
}

/// `open` while it may be seen, and `shut` in its place while the lock covers it.
struct Covered<Open: View, Shut: View>: View {
    let covered: Bool
    @ViewBuilder let open: Open
    @ViewBuilder let shut: Shut
    @Environment(AppModel.self) private var app: AppModel?
    @Environment(\.scenePhase) private var phase
    var body: some View {
        Group { if app?.hides(covered, away: phase == .background) == true { shut } else { open } }
            // Nothing changes when the five minutes end on an open page, so it is looked at again then.
            .task(id: covered ? app?.lock.revision : nil) {
                guard covered, let app, let left = app.lock.left, (try? await Task.sleep(for: .seconds(left))) != nil else { return }
                app.lock.look()
            }
    }
}

/// Stands in the place of a picture that is under the lock. It says what it is, and nothing of what is in it.
struct LockTile: View {
    var name = "", says = ""
    var body: some View {
        ViewThatFits {
            words(name)
            words("")
            icon
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Ink.raised, in: .rect(cornerRadius: 14))
        .spokenLocked(says.isEmpty ? name : says)
    }
    private var icon: some View { Image(systemName: "lock.fill").font(.title3).foregroundStyle(Ink.text) }
    private func words(_ name: String) -> some View {
        VStack(spacing: 4) {
            icon
            if !name.isEmpty { Text(name).voice(.strong) }
            Text(PrivacyWords.private).voice(.small, Ink.soft)
        }
        .fixedSize().padding(8)
    }
}

/// Makes papers private on one page, and takes it back. It is not offered in a temporary chat, and not in Your health, which is locked as a whole.
@Observable final class Privacy {
    /// Which sheet stands before the word: the phone has no lock, or the lock of the app is off.
    enum Before: String, Identifiable { case noLock, off; var id: String { rawValue } }
    var before: Before?
    @ObservationIgnored private var waiting: (() -> Void)?

    /// The entry of a menu for a paper that is `on`. `keys` are its files. `close` shuts it where it is open. `said` puts the line with its
    /// Undo on the page, and without it the page says it by `saysPrivate`.
    func choice(_ app: AppModel, on: Bool, close: @escaping () -> Void = {}, said: ((String, (() -> Void)?) -> Void)? = nil, keys: @escaping () -> [PrivatePapers.Key]) -> Choice {
        let papers = app.store.privates, tell: (String, (() -> Void)?) -> Void = said ?? { papers.said = .init(text: $0, undo: $1) }
        func say(_ on: Bool) {
            let l = keys()
            guard !l.isEmpty else { return tell(PrivacyWords.unreadable, nil) }
            tell(on ? PrivacyWords.done : PrivacyWords.undone, papers.say(l, on))
        }
        if on { return Choice(label: PrivacyWords.back, detail: PrivacyWords.backNote, icon: "lock.open") { app.unlocked(true) { say(false) } } }
        return Choice(label: PrivacyWords.make, detail: PrivacyWords.makeNote, icon: "lock") { [self] in
            waiting = { close(); say(true) }
            before = !app.lock.canUseDeviceLock ? .noLock : !app.settings.lockOn ? .off : nil
            if before == nil { go() }
        }
    }
    /// Back from the settings of iOS. With a lock there the question goes on, at what is still missing. True when nothing is.
    fileprivate func look(_ app: AppModel) -> Bool {
        guard before == .noLock, app.lock.canUseDeviceLock else { return false }
        before = app.settings.lockOn ? nil : .off
        return before == nil
    }
    /// The lock is there now.
    fileprivate func go() { let act = waiting; waiting = nil; act?() }
    fileprivate func stop() { waiting = nil; before = nil }
}

extension View {
    /// The sheets that stand before the word while there is no lock to open a private paper with.
    func asksForLock(_ privacy: Privacy) -> some View { modifier(AsksForLock(privacy: privacy)) }
    /// Says at the bottom of a page what was made private there, and brings it back.
    func saysPrivate() -> some View { safeAreaInset(edge: .bottom, spacing: 0) { PrivateSaid() } }
}
/// The line about the last word, with its Undo, while there is one.
struct PrivateSaid: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let papers = app.store.privates
        VStack(spacing: 0) { if let s = papers.said { UndoBar(said: s.text, undo: s.undo.map { undo in { undo(); papers.said = nil } }).id(s.id) } }
            .task(id: papers.said?.id) { if papers.said != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { papers.said = nil } }
    }
}
private struct AsksForLock: ViewModifier {
    @Bindable var privacy: Privacy
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var open
    @Environment(\.scenePhase) private var phase
    @State private var turned = false
    @State private var high: CGFloat = 220
    func body(content: Content) -> some View {
        // What waits goes on when this sheet is gone, because it may close the page under it.
        content.sheetUnderLock(item: $privacy.before, onDismiss: { if turned { turned = false; privacy.go() } }) { b in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(b == .off ? PrivacyWords.offTitle : PrivacyWords.noLockTitle).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                    Text(b == .off ? PrivacyWords.off : PrivacyWords.noLock).voice(.body).fixedSize(horizontal: false, vertical: true)
                    ActionPair {
                        Button(PrivacyWords.notNow) { privacy.stop() }.buttonStyle(OutlineButton())
                    } main: {
                        if b == .off { Button(PrivacyWords.turnOn) { Task { await app.setLockOn(true); turned = true; privacy.before = nil } }.buttonStyle(MainButton()) }
                        else { Button(HealthWords.openSettings) { if let u = URL(string: UIApplication.openSettingsURLString) { open(u) } }.buttonStyle(MainButton()) }
                    }
                }
                .padding(20).padding(.top, 8).frame(maxWidth: .infinity, alignment: .leading)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { high = $0 }
            }
            .scrollBounceBehavior(.basedOnSize).grounded()
            // As tall as what is in it, as every other question of the app.
            .presentationDetents(type.isAccessibilitySize ? [.large] : [.height(high)]).presentationBackground(Ink.ground)
        }
        .onChange(of: phase) { if phase == .active, privacy.look(app) { turned = true } }
    }
}
