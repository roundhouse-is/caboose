import Foundation

/// The folder that a person chose for backups. It can be one of a cloud drive, so all of it goes through the file coordinator.
nonisolated enum BackupPlace {
    static let gone = BackupFault("That folder can no longer be reached. Choose it again.")

    /// The leave to come back to `folder`, taken while iOS still lets the app into it.
    static func mark(_ folder: URL) throws -> Data {
        let leave = folder.startAccessingSecurityScopedResource()
        defer { if leave { folder.stopAccessingSecurityScopedResource() } }
        do { return try folder.bookmarkData() } catch { throw BackupFault("That folder cannot be used. Choose another one.") }
    }

    struct Saved: Sendable { let name: String, gone: [String], mark: Data? }
    /// Copies `file` into the folder and then deletes the older ones of this iPhone. `mark` comes back when iOS wants a new one.
    /// A folder of a cloud drive may not be open to us while the iPhone is locked, so `unlocked` says whether a fault can pass by itself.
    @concurrent static func put(_ file: URL, _ at: Date, _ mark: Data, mine: Set<String>, unlocked: Bool) async throws -> Saved {
        var old = false
        guard let folder = try? URL(resolvingBookmarkData: mark, bookmarkDataIsStale: &old) else { throw gone }
        let leave = folder.startAccessingSecurityScopedResource()
        defer { if leave { folder.stopAccessingSecurityScopedResource() } }
        let files = FileManager.default
        guard let before = try? files.contentsOfDirectory(atPath: folder.path) else { throw unlocked ? gone : BackupFault(gone.message, passes: true) }
        let name = free(BackupFile.name(at), Set(before)), to = folder.appending(path: name)
        do {
            try coordinate(to, .forReplacing) { try files.copyItem(at: file, to: $0) }
        } catch {
            try? files.removeItem(at: to)
            if BackupFile.full(error) { throw BackupFault("There is too little free space for the backup. Earlier backups are untouched. Free up space, or leave out pictures and files.") }
            throw BackupFault("The backup could not be saved in that folder. Try again, or choose another one.", passes: !unlocked)
        }
        // The backup is safe. One that could not be deleted now is looked at again next time.
        let gone = BackupPlan.old(before, mine, new: name).filter { n in (try? coordinate(folder.appending(path: n), .forDeleting) { try files.removeItem(at: $0) }) != nil }
        return Saved(name: name, gone: gone, mark: old ? try? folder.bookmarkData() : nil)
    }
    /// Two backups in one minute have one name.
    private static func free(_ name: String, _ there: Set<String>) -> String {
        var n = name, i = 2
        while there.contains(n) { n = name.replacing(".cbk", with: "-\(i).cbk"); i += 1 }
        return n
    }
    private static func coordinate(_ url: URL, _ how: NSFileCoordinator.WritingOptions, _ act: (URL) throws -> Void) throws {
        var refused: NSError?, failed: Error?
        NSFileCoordinator().coordinate(writingItemAt: url, options: how, error: &refused) { u in do { try act(u) } catch { failed = error } }
        if let e = refused ?? failed { throw e }
    }
}
