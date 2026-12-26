import Foundation

/// The folders that a sheet offers when something goes into one. Your people holds only what the person writes there, so no sheet has it.
@MainActor enum FolderPick {
    /// For a mail, a paper or a bill: the open ones.
    static func add(_ all: [Folder]) -> [Folder] { all.filter { $0.state == .kept && !$0.isPeople } }

    /// For a part of the folder `from`. Those that `shop` knows are left out, and those that are `locked`.
    static func move(_ all: [Folder], from: UUID, shop: (Folder) -> Bool, locked: (Folder) -> Bool) -> [Folder] {
        others(all, from, shop).filter { !$0.isPeople && !locked($0) }
    }
    /// To put together with the folder `from`.
    static func join(_ all: [Folder], from: UUID, shop: (Folder) -> Bool, locked: (Folder) -> Bool) -> [Folder] {
        others(all, from, shop).filter { !$0.apart && !locked($0) }
    }
    private static func others(_ all: [Folder], _ from: UUID, _ shop: (Folder) -> Bool) -> [Folder] {
        all.filter { $0.id != from && !shop($0) && ($0.state == .kept || $0.state == .closed) }
    }
}
