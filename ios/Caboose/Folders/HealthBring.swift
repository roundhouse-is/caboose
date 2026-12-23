import CryptoKit
import Foundation

/// Pure helpers for bringing multiple health papers into a folder with SHA-256 deduplication and resume tracking.
nonisolated enum HealthBring {
    struct DedupeResult: Equatable, Sendable {
        let kept: [Int]
        let skipped: Int
    }

    static func sha256(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// True when the disclosure notice should be shown before opening the file picker.
    static func needsNotice(seen: String, current: String) -> Bool {
        let trimmedCurrent = current.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmedCurrent.isEmpty { return false }
        return seen.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() != trimmedCurrent.lowercased()
    }

    /// Returns indices of incoming hashes not seen in `existing` or earlier in `incoming`, plus skipped count.
    static func dedupe(existing: Set<String>, incoming: [String]) -> DedupeResult {
        var seen = existing
        var kept: [Int] = []
        var skipped = 0
        for (idx, hash) in incoming.enumerated() {
            if seen.insert(hash).inserted {
                kept.append(idx)
            } else {
                skipped += 1
            }
        }
        return DedupeResult(kept: kept, skipped: skipped)
    }

    /// Ids of inside paper rows with a file that have not yet been read into `told`.
    static func unreadPaperIds(_ mails: [FolderMail], told: Set<Int>) -> [Int] {
        mails.filter { $0.isPaper && $0.place == .inside && $0.file != nil && FolderPapers.terms($0) && !told.contains($0.id) }
            .sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            .map(\.id)
    }
}
