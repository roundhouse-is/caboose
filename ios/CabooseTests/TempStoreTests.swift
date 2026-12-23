import Foundation
import SwiftData
import Testing
@testable import Caboose

@MainActor struct TempStoreTests {
    private static func linkDirs() -> Set<String> {
        let dir = URL.temporaryDirectory.appending(path: ".LINKS")
        return Set((try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? [])
    }

    private static func oneStore() throws -> (Store, URL) {
        let store = try tempStore()
        let chat = Chat(title: "a", system: "")
        let entry = Entry(order: 0, role: .user, text: "q")
        let file = Attached(order: 0, name: "a.txt", text: FileText(pages: ["words"]))
        file.words = Data(repeating: 7, count: 2_000_000)
        store.context.insert(chat)
        store.context.insert(entry)
        store.context.insert(file)
        entry.chat = chat
        file.entry = entry
        try store.context.save()
        return (store, store.home)
    }

    @Test func testStoresLeaveNoLinksAndCleanTheirFolders() throws {
        let fm = FileManager.default
        let before = Self.linkDirs()
        var stores: [Store] = []
        var folders: [URL] = []
        for _ in 0..<5 {
            let (store, folder) = try Self.oneStore()
            #expect(fm.fileExists(atPath: folder.appending(path: "caboose.store").path))
            stores.append(store)
            folders.append(folder)
        }
        let added = Self.linkDirs().subtracting(before)
        #expect(added.isEmpty, "saved test stores made .LINKS entries: \(added.sorted())")
        stores.removeAll()
        TempStore.clean()
        let remaining = folders.filter { fm.fileExists(atPath: $0.path) }
        #expect(remaining.isEmpty, "clean left test store folders: \(remaining.map(\.lastPathComponent))")
    }
}
