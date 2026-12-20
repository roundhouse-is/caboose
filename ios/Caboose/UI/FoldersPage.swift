import SwiftData
import SwiftUI

/// All folders, in the order that matters: those that need the person, the rest open, then closed.
struct FoldersPage: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query(sort: \Folder.created, order: .reverse) private var all: [Folder]
    @State private var renaming: Folder?
    @State private var sharing: Folder?

    var body: some View {
        let orderIds = app.store.orderFolderIds()
        let folders = (all.filter { $0.state == .kept } + all.filter { $0.state == .closed }).filter { !orderIds.contains($0.id) }
        List {
            Section {
                NavigationLink(value: Router.Page.newFolder) {
                    HStack(spacing: 12) {
                        Image(systemName: "plus").foregroundStyle(Ink.text).frame(minWidth: 24).accessibilityHidden(true)
                        Text("New folder").voice(.strong)
                    }.frame(minHeight: 48)
                }.plainRow()
            }
            FolderShelf(folders: folders, home: false, rename: { renaming = $0 }, share: { sharing = $0 })
        }
        .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
        .navigationTitle("Folders").toolbarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .principal) { Text("FOLDERS").voice(.display(24)).accessibilityLabel("Folders") } }
        .sheet(item: $renaming) { f in FolderRenameSheet(folder: f) { _, _ in } }
        .sheet(item: $sharing) { f in FolderShare(folder: f, state: FolderState(f.mails, f.entries)) }
    }
}
