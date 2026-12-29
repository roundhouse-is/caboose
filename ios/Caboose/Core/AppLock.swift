import Foundation
import LocalAuthentication

/// What one lock covers on both phones: health folders, their pages and sheets, Explain chats on their papers and chats begun on them.
/// Your turn rows and reminders are never under the lock.
nonisolated enum AppLockCover {
    static func covers(_ kind: String) -> Bool {
        ["health_folder", "health_folder_page", "health_folder_sheet", "explain_chat", "folder_chat"].contains(kind)
    }
}

/// The pure rule of the lock: one open state for the whole app, open for five minutes away.
nonisolated struct AppLockState: Equatable, Sendable {
    static let away: TimeInterval = 300

    private(set) var opened = false
    private(set) var leftAt: TimeInterval?

    mutating func clear() {
        opened = false
        leftAt = nil
    }

    mutating func unlock(at now: TimeInterval) {
        opened = true
        leftAt = nil
    }

    /// A locked screen shows again. Within five minutes it clears the wait; after that it stays shut until an unlock.
    mutating func show(at now: TimeInterval) {
        guard opened else { return }
        if let leftAt, now - leftAt < Self.away { self.leftAt = nil }
    }

    mutating func leave(at now: TimeInterval) {
        guard opened, leftAt == nil else { return }
        leftAt = now
    }

    mutating func background(at now: TimeInterval) {
        leave(at: now)
    }

    func left(at now: TimeInterval) -> TimeInterval? {
        guard opened, let leftAt, now - leftAt < Self.away else { return nil }
        return Self.away - (now - leftAt)
    }

    func shut(on: Bool, canLock: Bool, now: TimeInterval) -> Bool {
        guard on, canLock else { return false }
        guard opened else { return true }
        guard let leftAt else { return false }
        return now - leftAt >= Self.away
    }
}

/// The one lock of the app: on by default, open for five minutes after leaving, and shut for a phone with no screen lock or the switch off.
@Observable @MainActor final class AppLock {
    static let timeout: TimeInterval = AppLockState.away
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private let evaluate: (String) async -> Bool
    @ObservationIgnored private let canEvaluate: () -> Bool
    @ObservationIgnored var isOn: () -> Bool = { true }

    private var state = AppLockState()
    private var screens: Set<UUID> = []
    /// A page under the lock is on the screen, in whatever sheet or viewer.
    var showing: Bool { !screens.isEmpty }
    /// The pages of these close when the lock has shut, and not only hide.
    private var viewers: Set<UUID> = []
    var closes: Bool { !viewers.isEmpty }
    /// Bumped on lock transitions so SwiftUI views re-evaluate immediately.
    private(set) var revision = 0

    init(
        now: (() -> Date)? = nil,
        evaluate: ((String) async -> Bool)? = nil,
        canEvaluate: (() -> Bool)? = nil
    ) {
        let clock = now ?? { .now }
        let systemCan: () -> Bool = {
            #if DEBUG
            if let mode = Debug.lockMode { return mode != "none" }
            #endif
            let ctx = LAContext()
            var error: NSError?
            return ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error)
        }
        let systemEvaluate: (String) async -> Bool = { reason in
            #if DEBUG
            if Debug.lockMode != nil { return Debug.lockPromptResult }
            #endif
            return await Self.systemEvaluate(reason: reason)
        }
        self.now = clock
        self.canEvaluate = canEvaluate ?? systemCan
        self.evaluate = evaluate ?? systemEvaluate
    }

    var canUseDeviceLock: Bool { canEvaluate() }
    var isEnabled: Bool { isOn() && canEvaluate() }

    /// On, the phone can lock, and either never opened since the app started, or left every locked screen, or backgrounded 5 minutes ago or more.
    var isShut: Bool {
        settle()
        return state.shut(on: isOn(), canLock: canEvaluate(), now: timestamp)
    }

    /// The same for a view, which is drawn anew when the lock opens or shuts.
    var shutNow: Bool { _ = revision; return isShut }

    /// How long it is still open after the last screen under it closed, nil while it is shut or one is on the screen.
    var left: TimeInterval? { state.left(at: timestamp) }
    /// Returns once the lock is shut, or when its task is cancelled. For what goes on without a screen, such as a voice.
    func shuts() async {
        while !isShut, !Task.isCancelled {
            let (news, tell) = AsyncStream<Void>.makeStream()
            withObservationTracking { _ = revision } onChange: { tell.finish() }
            let end = left.map { s in Task { try? await Task.sleep(for: .seconds(s)); tell.finish() } }
            for await _ in news {}
            end?.cancel()
        }
    }
    /// Nothing changes when the five minutes end, so what hides on an open page asks to be looked at again.
    func look() { revision += 1 }
    /// The mails and papers of `medical` whose rows show no picture and no words now, each with the name of its bill. `away` is a page in the
    /// background: the picture for the app switcher is taken then, so nothing of them is in it.
    func hides(_ medical: [Int: String], away: Bool) -> [Int: String] {
        _ = revision
        return isShut || away && isEnabled ? medical : [:]
    }

    #if DEBUG
    /// Seconds that a UI test adds to the time away.
    @ObservationIgnored private var added: TimeInterval = 0
    private var timestamp: TimeInterval { now().timeIntervalSince1970 + added }
    #else
    private var timestamp: TimeInterval { now().timeIntervalSince1970 }
    #endif

    private func settle() {
        if (!isOn() || !canEvaluate()), state.opened || state.leftAt != nil {
            state.clear()
            revision += 1
        }
    }

    func isLocked(_ folder: Folder) -> Bool { folder.isHealth && isShut }

    /// The folder whose lock a chat stands under, nil for none: the health folder it belongs to, by an Explain link, a chat begun on it, or the
    /// folder it names. That of `PrivateNotes` has their name, and it is there also when Your people is not any more. `person` is for one that has
    /// no message yet.
    func healthFolder(for chatId: UUID?, about: UUID? = nil, person: Int = 0, store: Store, links: FolderLinks) -> Folder? {
        if person != 0 || links.person(chatId) != 0 {
            let f = Folder(name: PrivateNotes.name, at: .distantPast)
            f.kindName = Folder.people; f.id = chatId.flatMap(links.chat) ?? about ?? f.id
            return f
        }
        var ids: [UUID] = []
        if let chatId {
            if let ref = ExplainChats.of(chatId, links) { ids.append(ref.folder) }
            if let fid = FolderChats.of(chatId, links) { ids.append(fid) }
        }
        if let about { ids.append(about) }
        for id in ids {
            if let f = store.folder(id), f.isHealth { return f }
        }
        // A chat that only stands under the lock of a folder about health stands under it still when that folder is gone, as long as there is another.
        if let chatId, ExplainChats.of(chatId, links)?.leads == false { return store.everyFolder.first { $0.isHealth } }
        return nil
    }

    /// The health folder whose chat is locked now, or nil when the chat can be read.
    func lockedFolder(for chatId: UUID?, about: UUID? = nil, person: Int = 0, store: Store, links: FolderLinks) -> Folder? {
        _ = revision
        guard let f = healthFolder(for: chatId, about: about, person: person, store: store, links: links), isShut else { return nil }
        return f
    }

    func isLocked(chatId: UUID?, about: UUID? = nil, store: Store, links: FolderLinks) -> Bool {
        lockedFolder(for: chatId, about: about, store: store, links: links) != nil
    }

    func covers(chatId: UUID?, about: UUID? = nil, person: Int = 0, store: Store, links: FolderLinks) -> Bool {
        healthFolder(for: chatId, about: about, person: person, store: store, links: links) != nil
    }

    /// Whether the folder tool may change something in a health folder: with the lock on only in a chat begun on it, while it is open. It reads
    /// without the lock.
    func toolChanges(_ f: Folder, about: Bool) -> Bool {
        guard f.isHealth, isOn(), canEvaluate() else { return true }
        return !isShut && about
    }

    @discardableResult func unlock(reason: String = HealthWords.lockReason) async -> Bool {
        guard isEnabled else { return true }
        let ok = await evaluate(reason)
        if ok {
            state.unlock(at: timestamp)
            // With no page under the lock on the screen, as after a tap on a row, there is none to leave, so the five minutes start now.
            if screens.isEmpty { state.leave(at: timestamp) }
            revision += 1
        }
        return ok
    }

    /// Asks for the screen lock without opening anything, for turning the switch off.
    func authenticate(reason: String) async -> Bool {
        guard canEvaluate() else { return false }
        return await evaluate(reason)
    }

    /// Nil for a page that lies under another one: it stops the five minutes and is not itself on the screen. `closes` is for one that closes
    /// when the lock shuts.
    func screenShowed(_ token: UUID?, closes: Bool = false) {
        if let token { screens.insert(token); if closes { viewers.insert(token) } }
        settle()
        state.show(at: timestamp)
        revision += 1
    }

    func screenLeft(_ token: UUID) {
        screens.remove(token); viewers.remove(token)
        settle()
        if screens.isEmpty { state.leave(at: timestamp) }
        revision += 1
    }

    func noteBackground() {
        settle()
        state.background(at: timestamp)
        #if DEBUG
        added += Debug.lockAway * 60
        #endif
        revision += 1
    }

    /// For tests and for turning the switch on: the lock starts shut again.
    func reset() {
        state.clear()
        screens.removeAll(); viewers.removeAll()
        revision += 1
    }

    #if DEBUG
    /// Leaves a seeded screen open for screenshots and UI tests, as after a passed prompt.
    func seedOpen() {
        state.unlock(at: timestamp)
        revision += 1
    }
    #endif

    static func startLine(canLock: Bool, on: Bool) -> String? {
        if !canLock { return HealthWords.startNoLockLine }
        return on ? HealthWords.startLockLine : nil
    }

    /// With no screen lock the switch is hidden, not greyed; a line and Open settings stand in its place.
    static func showsSwitch(canLock: Bool) -> Bool { canLock }

    static func settingsState(canLock: Bool, on: Bool) -> String {
        !canLock ? HealthWords.lockStateNone : on ? HealthWords.lockStateOn : HealthWords.lockStateOff
    }

    private static func systemEvaluate(reason: String) async -> Bool {
        let ctx = LAContext()
        var error: NSError?
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else { return false }
        return await withCheckedContinuation { cont in
            ctx.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) { ok, _ in
                cont.resume(returning: ok)
            }
        }
    }
}
