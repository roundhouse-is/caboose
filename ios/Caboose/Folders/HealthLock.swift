import Foundation
import LocalAuthentication

/// Manages biometric/passcode unlock state and the 5-minute away timer for locked folders (and chats on their papers).
@Observable @MainActor final class HealthLock {
    static let timeout: TimeInterval = 300

    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private let evaluate: (String) async -> Bool
    @ObservationIgnored private let canEvaluate: () -> Bool

    /// Folders unlocked right now.
    private var unlocked: Set<UUID> = []
    /// When the user left each unlocked folder (or backgrounded the app).
    private var leftAt: [UUID: Date] = [:]
    /// Monotonic counter bumped on lock transitions so SwiftUI views re-evaluate immediately.
    private(set) var revision = 0

    init(
        now: @escaping () -> Date = { .now },
        evaluate: ((String) async -> Bool)? = nil,
        canEvaluate: (() -> Bool)? = nil
    ) {
        self.now = now
        self.evaluate = evaluate ?? { reason in
            await Self.systemEvaluate(reason: reason)
        }
        self.canEvaluate = canEvaluate ?? {
            let ctx = LAContext()
            var error: NSError?
            return ctx.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error)
        }
    }

    var canUseDeviceLock: Bool { canEvaluate() }

    private func expireIfNeeded(_ folderId: UUID) {
        guard unlocked.contains(folderId), let left = leftAt[folderId] else { return }
        if now().timeIntervalSince(left) >= Self.timeout {
            unlocked.remove(folderId)
            leftAt[folderId] = nil
            revision += 1
        }
    }

    func isLocked(_ folder: Folder) -> Bool {
        isLocked(folderId: folder.id, locked: folder.locked)
    }

    func isLocked(folderId: UUID, locked: Bool) -> Bool {
        guard locked else { return false }
        expireIfNeeded(folderId)
        return !unlocked.contains(folderId)
    }

    /// Returns true when a chat belongs to (or explains a paper of) a locked folder that is currently locked.
    func lockedFolder(for chatId: UUID?, store: Store, links: FolderLinks) -> Folder? {
        guard let chatId else { return nil }
        let folderId = ExplainChats.of(chatId, links)?.folder ?? FolderChats.of(chatId, links)
        guard let folderId, let f = store.folder(folderId), f.locked, isLocked(f) else { return nil }
        return f
    }

    func isLocked(chatId: UUID?, store: Store, links: FolderLinks) -> Bool {
        lockedFolder(for: chatId, store: store, links: links) != nil
    }

    @discardableResult func unlock(_ folderId: UUID) async -> Bool {
        let ok = await evaluate(HealthWords.lockReason)
        if ok { markUnlocked(folderId) }
        return ok
    }

    func markUnlocked(_ folderId: UUID) {
        unlocked.insert(folderId)
        leftAt[folderId] = nil
        revision += 1
    }

    func lockNow(_ folderId: UUID) {
        unlocked.remove(folderId)
        leftAt[folderId] = nil
        revision += 1
    }

    func noteLeft(_ folderId: UUID) {
        guard unlocked.contains(folderId) else { return }
        if leftAt[folderId] == nil {
            leftAt[folderId] = now()
        }
    }

    func noteActive(_ folderId: UUID) {
        guard unlocked.contains(folderId) else { return }
        expireIfNeeded(folderId)
        if unlocked.contains(folderId) {
            leftAt[folderId] = nil
        }
    }

    func noteBackground() {
        let ts = now()
        for id in unlocked where leftAt[id] == nil {
            leftAt[id] = ts
        }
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
