import Foundation
import Observation

/// Honest, user-facing platform limits and notes for temporary chats (#481, #482).
/// These strings follow short STE-100-style phrasing with no absolute anonymity promises.
nonisolated enum TempChatLimits {
    static let metadataNote = "Photos and files lose location and hidden data before sending."
    static let appSwitcherNote = "App-switcher preview is hidden while you leave this chat. Screenshots still work."
    static let crashAnalyticsNote = "OS or TestFlight crash logs follow platform rules, not Caboose."
    static let snapshotLimitNote = "iOS cannot delete a preview after it is taken. Caboose covers it when leaving and asks iOS to skip it next launch."
    static let metadataLimitNote = "PDF metadata inside compressed streams or embedded files, and text inside photos or handwriting, cannot be guaranteed stripped."
}

/// Pure policy for the pause-only temporary chat app-switcher cover (#482).
/// Owner choice 5: do NOT block in-app screenshots (no secure text-field overlay hack).
/// Cover only while the app is inactive or backgrounded, so screenshots still work while active.
nonisolated enum TempChatCoverPolicy {
    /// Screenshots remain enabled inside temporary chat per owner decision (choice 5).
    static let blocksScreenshots = false

    static func shouldCover(isActive: Bool, temporaryVisible: Bool) -> Bool {
        temporaryVisible && !isActive
    }

    static func shouldIgnoreSnapshotOnNextLaunch(temporaryVisible: Bool) -> Bool {
        temporaryVisible
    }

    /// Temporary cover drops immediately on return to active unless a health/private lock is also shut.
    static func shouldLiftImmediately(lockUnder: Bool, lockShut: Bool) -> Bool {
        !(lockUnder && lockShut)
    }
}

/// Actions that move content out of a temporary chat into OS or third-party surfaces.
nonisolated enum TemporaryExternalAction: String, CaseIterable, Sendable, Equatable {
    case copy
    case share
    case saveFile
    case print
    case savePhoto
}

/// Warning payload exposed to Wave 2 UI when copying, sharing, or exporting from a temporary chat.
nonisolated struct TemporaryResidueWarning: Sendable, Equatable {
    let action: TemporaryExternalAction
    let title: String
    let body: String
    let confirmLabel: String
    let cancelLabel: String

    static func make(for action: TemporaryExternalAction) -> TemporaryResidueWarning {
        switch action {
        case .copy:
            TemporaryResidueWarning(
                action: .copy,
                title: "Copy outside chat?",
                body: "Copied text stays in the clipboard until replaced. Other apps may read it.",
                confirmLabel: "Copy",
                cancelLabel: "Cancel"
            )
        case .share:
            TemporaryResidueWarning(
                action: .share,
                title: "Share outside chat?",
                body: "Shared items go to the app you choose and stay there after this chat closes.",
                confirmLabel: "Share",
                cancelLabel: "Cancel"
            )
        case .saveFile:
            TemporaryResidueWarning(
                action: .saveFile,
                title: "Save outside chat?",
                body: "Saved files stay on your device or cloud drive after this chat closes.",
                confirmLabel: "Save",
                cancelLabel: "Cancel"
            )
        case .print:
            TemporaryResidueWarning(
                action: .print,
                title: "Print outside chat?",
                body: "Printed content leaves Caboose and follows the printer queue and OS rules.",
                confirmLabel: "Print",
                cancelLabel: "Cancel"
            )
        case .savePhoto:
            TemporaryResidueWarning(
                action: .savePhoto,
                title: "Save photo outside chat?",
                body: "Saved photos stay in Photos after this chat closes.",
                confirmLabel: "Save",
                cancelLabel: "Cancel"
            )
        }
    }
}

/// Observable warning state API for Wave 2 temporary-chat UI.
/// Ordinary chats execute immediately with no warning; temporary chats hold the action until confirmed or cancelled.
@Observable @MainActor final class TemporaryResidueState {
    private(set) var pendingWarning: TemporaryResidueWarning?
    private(set) var lastWarningAction: TemporaryExternalAction?
    private(set) var warningCount = 0
    @ObservationIgnored private var pendingAction: (() -> Void)?

    func request(_ action: TemporaryExternalAction, isTemporary: Bool, perform: @escaping () -> Void) {
        guard isTemporary else {
            perform()
            return
        }
        pendingWarning = .make(for: action)
        lastWarningAction = action
        warningCount += 1
        pendingAction = perform
    }

    /// Records a temporary external action without blocking it until Wave 2 UI presents `pendingWarning`.
    func record(_ action: TemporaryExternalAction, isTemporary: Bool) {
        guard isTemporary else { return }
        lastWarningAction = action
        warningCount += 1
    }

    func confirm() {
        let work = pendingAction
        pendingWarning = nil
        pendingAction = nil
        work?()
    }

    func cancel() {
        pendingWarning = nil
        pendingAction = nil
    }
}

/// Temporary chat local and system residue cleanup helpers (#482).
///
/// Honest OS limits on iOS:
/// - Caboose ships no app analytics or crash reporting SDK; however, iOS system crash reports and
///   TestFlight crash logs follow Apple platform settings and cannot be suppressed by the app.
/// - SpringBoard app-switcher snapshots cannot be deleted retroactively through public iOS APIs.
///   Caboose covers the window synchronously on `willResignActive` / non-active `scenePhase` and
///   calls `ignoreSnapshotOnNextApplicationLaunch()` when backgrounding with a temporary chat visible.
/// - A hard process kill (`SIGKILL`) prevents `willTerminate` from running; any leftover files in
///   `tmp/temporary-chats/` and transient staging directories are removed on the next launch.
nonisolated enum TempChatResidue {
    static let temporaryChatsDirName = "temporary-chats"
    static let shareStaleSeconds: TimeInterval = 3_600
    static let transientDirNames: [String] = [
        "forms-export",
        "documents",
        "bills",
        "expense-claim",
        "audio-share",
        "explain-covered",
        "share",
    ]
    static let pagePicturePrefix = "folder-pages-"
    static let shareStagingPrefix = "share-"
    static let sharedImportPrefix = "shared-"

    /// Removes temporary-chat media directories not belonging to `activeIds`.
    /// When `activeIds` is empty, removes the whole `temporary-chats` container directory.
    static func sweepTemporaryChats(in tempRoot: URL, keeping activeIds: Set<String> = []) {
        let fm = FileManager.default
        let root = tempRoot.appending(path: temporaryChatsDirName)
        guard !activeIds.isEmpty else {
            try? fm.removeItem(at: root)
            return
        }
        let children = (try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        for url in children where !activeIds.contains(url.lastPathComponent) {
            try? fm.removeItem(at: url)
        }
        if (try? fm.contentsOfDirectory(atPath: root.path))?.isEmpty == true {
            try? fm.removeItem(at: root)
        }
    }

    /// Removes transient staging directories under `tempRoot` without touching unrelated folders.
    /// When `shareStaleAfter` is set, only `share-*` folders older than that age are removed.
    static func sweepTransientExports(
        in tempRoot: URL,
        includeShareStaging: Bool = true,
        includeSharedImports: Bool = false,
        shareStaleAfter: TimeInterval? = nil,
        now: Date = .now
    ) {
        let fm = FileManager.default
        for name in transientDirNames {
            try? fm.removeItem(at: tempRoot.appending(path: name))
        }
        let keys: [URLResourceKey] = [.contentModificationDateKey]
        let entries = (try? fm.contentsOfDirectory(at: tempRoot, includingPropertiesForKeys: keys)) ?? []
        for url in entries {
            let name = url.lastPathComponent
            if name.hasPrefix(pagePicturePrefix) {
                try? fm.removeItem(at: url)
            } else if includeSharedImports && name.hasPrefix(sharedImportPrefix) {
                try? fm.removeItem(at: url)
            } else if includeShareStaging && name.hasPrefix(shareStagingPrefix) {
                if let shareStaleAfter {
                    let modified = (try? url.resourceValues(forKeys: Set(keys)).contentModificationDate) ?? .distantPast
                    guard now.timeIntervalSince(modified) >= shareStaleAfter else { continue }
                }
                try? fm.removeItem(at: url)
            }
        }
    }

    /// Called at launch to remove anything left behind by termination or a hard kill.
    static func onLaunch(tempRoot: URL = URL.temporaryDirectory) {
        sweepTemporaryChats(in: tempRoot, keeping: [])
        sweepTransientExports(in: tempRoot, includeShareStaging: true, includeSharedImports: true)
    }

    /// Called when entering background. Keeps live open temporary chat folders so returning from
    /// Home works, while sweeping orphaned temp-chat folders, scratch reads, stale share staging,
    /// and clearing URLCache when a temporary chat exists.
    static func onBackground(
        tempRoot: URL = URL.temporaryDirectory,
        activeTempStoreIds: Set<String>,
        hasTemporaryChat: Bool,
        clearUrlCache: Bool = true,
        now: Date = .now
    ) {
        sweepTemporaryChats(in: tempRoot, keeping: activeTempStoreIds)
        try? FileManager.default.removeItem(at: tempRoot.appending(path: "explain-covered"))
        let keys: [URLResourceKey] = [.contentModificationDateKey]
        let entries = (try? FileManager.default.contentsOfDirectory(at: tempRoot, includingPropertiesForKeys: keys)) ?? []
        for url in entries {
            let name = url.lastPathComponent
            if name.hasPrefix(pagePicturePrefix) {
                try? FileManager.default.removeItem(at: url)
            } else if name.hasPrefix(shareStagingPrefix) {
                let modified = (try? url.resourceValues(forKeys: Set(keys)).contentModificationDate) ?? .distantPast
                if now.timeIntervalSince(modified) >= shareStaleSeconds {
                    try? FileManager.default.removeItem(at: url)
                }
            }
        }
        if clearUrlCache && hasTemporaryChat {
            URLCache.shared.removeAllCachedResponses()
        }
    }

    /// Called on graceful app termination. Temporary chats never survive termination.
    static func onTerminate(tempRoot: URL = URL.temporaryDirectory, clearUrlCache: Bool = true) {
        sweepTemporaryChats(in: tempRoot, keeping: [])
        sweepTransientExports(in: tempRoot, includeShareStaging: true, includeSharedImports: true)
        if clearUrlCache {
            URLCache.shared.removeAllCachedResponses()
        }
    }
}
