import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Test stores keep the app's models without their external storage options, so a saved test store
/// keeps its data inline and Core Data makes no .LINKS entries or support directory for it.
@MainActor private var shippedOptions: [(attribute: Schema.Attribute, options: [Schema.Attribute.Option])] = []
@MainActor private var capturedOptions = false

@MainActor private func removeExternalStorage() {
    if !capturedOptions {
        capturedOptions = true
        for entity in Store.schema.entities {
            for attribute in entity.attributes {
                shippedOptions.append((attribute, attribute.options))
            }
        }
    }
    for entity in Store.schema.entities {
        for attribute in entity.attributes {
            attribute.options.removeAll(where: isExternalStorage)
        }
    }
}

/// A fresh schema of the models in Store.schema with the options they ship with. Its version keeps
/// SwiftData from reusing the model of a stripped container made earlier in the run.
@MainActor func withShippedSchema(_ body: (Schema) throws -> Void) rethrows {
    for (attribute, options) in shippedOptions { attribute.options = options }
    defer { removeExternalStorage() }
    let schema = Schema([
        Chat.self, Entry.self, Waiting.self, Memory.self, Document.self, DocVersion.self, Attached.self, Meaning.self, Skill.self, SkillVersion.self, Automation.self, AutomationRun.self, Folder.self, MailCursor.self, MailBoxSpan.self, MailHead.self, MailSenderSaid.self, ShopPage.self, PriceWatch.self, ShopWatch.self, ShopDeal.self, ShopAlert.self, ShopGift.self, ShopWaitItem.self, NotSuggested.self, PrivatePaper.self, PaperIndex.self, StandingWatch.self, WatchSource.self, WatchEvent.self,
    ], version: Schema.Version(2, 0, 0))
    let expected = Set(Store.schema.entities.map(\.name))
    let actual = Set(schema.entities.map(\.name))
    #expect(actual == expected, "withShippedSchema models differ from Store.schema: missing \(expected.subtracting(actual).sorted()), extra \(actual.subtracting(expected).sorted())")
    try body(schema)
}

@MainActor func shippedContainer(_ schema: Schema, at folder: URL) throws -> ModelContainer {
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let config = ModelConfiguration(schema: schema, url: folder.appending(path: "caboose.store"), cloudKitDatabase: .none)
    return try ModelContainer(for: schema, configurations: config)
}

private func isExternalStorage(_ option: Schema.Attribute.Option) -> Bool {
    guard let data = try? JSONEncoder().encode(option),
          let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let external = dict["_storeExternally"] as? Bool else { return false }
    return external
}

@_cdecl("CabooseTestStoresPrepare")
public nonisolated func CabooseTestStoresPrepare() {
    MainActor.assumeIsolated { removeExternalStorage() }
}

/// A saved store for one test, in a folder of its own under the temporary directory.
/// Its folder is removed as soon as the container is let go and the next test store is made,
/// and whatever is left goes at the end of the run, so no folder piles up.
@MainActor enum TempStore {
    private final class Box {
        weak var container: ModelContainer?
        init(_ store: Store) { container = store.container }
    }

    private static var tracked: [(folder: URL, box: Box)] = []
    nonisolated(unsafe) private static var folders: [URL] = []
    private static var faults: [URL: String] = [:]
    private static var installed = false
    private static var started = false

    static func make(at folder: URL? = nil) throws -> Store {
        if !started {
            started = true
            sweepOld()
        }
        let url = folder ?? URL.temporaryDirectory.appending(path: UUID().uuidString)
        sweep(except: url)
        let store = try Store.saved(at: url)
        tracked.append((url, Box(store)))
        folders.append(url)
        if !installed {
            installed = true
            atexit(tempStoreAtExit)
        }
        return store
    }

    /// Removes folders of stores whose container is gone, and that are not `url`.
    static func sweep(except url: URL? = nil) {
        let live = Set(tracked.compactMap { $0.box.container != nil ? $0.folder : nil })
        var dead = Set<URL>()
        var keep: [(folder: URL, box: Box)] = []
        for entry in tracked {
            if entry.box.container != nil || entry.folder == url || live.contains(entry.folder) {
                keep.append(entry)
            } else {
                dead.insert(entry.folder)
            }
        }
        tracked = keep
        for folder in dead {
            do { try FileManager.default.removeItem(at: folder) } catch { faults[folder] = "\(error)" }
        }
    }

    /// Why `folder` is still there after a clean: its container is held, or the removal failed. A test says it when it fails.
    static func why(_ folder: URL) -> String {
        let held = tracked.contains { $0.folder == folder && $0.box.container != nil }
        let files = (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []
        return "\(folder.lastPathComponent): \(held ? "store still held" : faults[folder] ?? "no fault"), holds \(files.sorted())"
    }

    static func clean() { sweep() }

    /// Folders of stores left in the temporary directory by an earlier run.
    private static func sweepOld() {
        let fm = FileManager.default
        let tmp = URL.temporaryDirectory
        for name in (try? fm.contentsOfDirectory(atPath: tmp.path)) ?? [] {
            let folder = tmp.appending(path: name)
            let store = folder.appending(path: "caboose.store").path
            let support = folder.appending(path: ".caboose_SUPPORT").path
            if fm.fileExists(atPath: store) || fm.fileExists(atPath: support) { try? fm.removeItem(at: folder) }
        }
    }

    nonisolated static func cleanupAtExit() {
        let fm = FileManager.default
        for folder in folders { try? fm.removeItem(at: folder) }
    }
}

nonisolated private func tempStoreAtExit() {
    TempStore.cleanupAtExit()
}

@MainActor func tempStore(at folder: URL? = nil) throws -> Store {
    try TempStore.make(at: folder)
}
