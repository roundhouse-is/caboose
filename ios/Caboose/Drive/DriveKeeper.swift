import Foundation

/// An upload that was begun: where it goes and which file it is. `print` says which settings the file was made with.
nonisolated struct DriveUpload: Codable, Equatable, CustomStringConvertible {
    var session = "", name: String, size: Int, md5: String, at: Date, counts: String, print: String
    /// It may use mobile data.
    var byHand: Bool
    var description: String { "DriveUpload(\(size) bytes)" }

    /// Whether it can go on. By hand a person wants what is on the iPhone now, so only a try from just before counts.
    func goesOn(_ length: Int, _ print: String, byHand: Bool, now: Date) -> Bool {
        !session.isEmpty && length == size && print == self.print && (0...(byHand ? BackupPlan.hour : BackupPlan.day)).contains(now.timeIntervalSince(at))
    }
}

/// Puts one packed file into the Drive and tidies up after it.
struct DriveKeeper {
    let api: DriveApi, phone: String
    var device = "iPhone"
    /// Keeps the upload for the next start, or forgets it.
    let note: (DriveUpload?) -> Void

    /// Sends `file`, goes on with an upload that was begun before, and deletes older backups only once the new one is whole.
    func keep(_ file: URL, _ what: DriveUpload, in folder: String, progress: @escaping (Int) -> Void = { _ in }) async throws -> DriveFile {
        var up = what, fresh = up.session.isEmpty
        func begin() async throws { up.session = try await api.begin(up, in: folder, device: device, phone: phone); note(up) }
        if fresh { try await begin() }
        var there: DriveFile
        do { there = try await api.upload(up, file, fresh: fresh, progress: progress) } catch let e as DriveFault where e.kind == .gone && !fresh {
            fresh = true
            try await begin()
            there = try await api.upload(up, file, fresh: true, progress: progress)
        }
        if there.md5.isEmpty || there.size == 0 { there = try await api.get(there.id) }
        note(nil)
        guard there.size == up.size, there.md5 == up.md5 else { try? await api.delete(there.id); throw DriveFault(.damaged) }
        // The backup is safe. One that could not be deleted now is looked at again next time.
        if let all = try? await api.backups() { for f in Self.old(all, kept: there, phone: phone) { try? await api.delete(f.id) } }
        return there
    }
    /// What goes after `kept` was saved: the backups of this iPhone past the newest three. Those of another phone stay.
    static func old(_ all: [DriveFile], kept: DriveFile, phone: String) -> [DriveFile] {
        Array(all.filter { $0.phone == phone && $0.id != kept.id }.sorted { $0.at > $1.at }.dropFirst(BackupPlan.keep - 1))
    }
}
