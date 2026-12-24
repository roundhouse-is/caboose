import SwiftData
import SwiftUI

/// All folders, in the order that matters: those that need the person, the rest open, then closed.
struct FoldersPage: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query(sort: \Folder.created, order: .reverse) private var all: [Folder]
    @State private var renaming: Folder?
    @State private var sharing: Folder?
    @State private var tidying = false
    @State private var back: Back?
    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }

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
            FolderShelf(folders: folders, home: false, rename: { renaming = $0 }, share: { sharing = $0 }, tidy: { tidying = true })
        }
        .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
        .navigationTitle("Folders").toolbarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .principal) { Text("FOLDERS").voice(.display(24)).accessibilityLabel("Folders") } }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }).padding(.bottom, 8) }
        }
        .task(id: back?.id) {
            if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil }
        }
        .sheetUnderLock(item: $renaming, covered: { $0.isHealth }) { f in
            FolderRenameSheet(folder: f) { said, old in back = Back(said: said) { app.folders.restoreGiven(f, old) } }
        }
        .sheetUnderLock(item: $sharing, covered: { $0.pdfUnderLock(app.store) }, paper: sharing.map { !app.store.privates.ofHealth($0) } == true, when: .closes) { f in FolderShare(folder: f, state: FolderState(f.mails, f.entries)) }
        .fullScreenCover(isPresented: $tidying) {
            FolderTidyView(focusId: UUID(), all: true, onClose: { tidying = false }, onMade: { r in
                tidying = false
                back = Back(said: FolderTidy.doneLine(made: r.made, skipped: r.skipped)) { app.folders.work.undoMake(r) }
            }, onOpenFolder: { tid in tidying = false; router.path.append(.folder(tid)) }, onOpenMail: { fid, mid in tidying = false; router.path.append(.mail(FolderPlace(folder: fid, mail: mid))) })
        }
    }
}
