import SwiftData
import SwiftUI

extension ChatModel: Hashable {
    static func == (a: ChatModel, b: ChatModel) -> Bool { a === b }
    func hash(into h: inout Hasher) { h.combine(ObjectIdentifier(self)) }
}

/// Which chat is open. Chats are the root and an open chat stands on top, so a swipe back leads to the history.
@Observable final class Router {
    let app: AppModel
    var path: [ChatModel] = [] { didSet { oldValue.filter { !path.contains($0) }.forEach(left) } }
    /// Chats that were left while an answer was still coming. It goes on, and opening the chat again shows it.
    private var running: [ChatModel] = []
    private(set) var deleted: Chat?
    private var removal: Task<Void, Never>?

    init(_ app: AppModel) { self.app = app }

    private func left(_ c: ChatModel) {
        running.removeAll { !$0.busy }
        if c.temporary { c.close() } else if c.busy { running.append(c) }
    }
    func new() { path = [ChatModel(app)] }
    func open(_ chat: Chat) { path = [running.first { $0.chat?.id == chat.id && $0.busy } ?? ChatModel(app, chat: chat)] }

    /// Turns a chat that has not started into a temporary one, or back. What is typed stays.
    func setTemporary(_ on: Bool) {
        guard let now = path.last, now.empty, now.temporary != on else { return }
        let next = ChatModel(app, store: on ? try? Store.temporary() : nil)
        next.draft = now.draft; next.photo = now.photo; next.mode = now.mode
        path = [next]
    }

    /// Takes the chat out of sight at once and out of the store when the time for Undo is over.
    func delete(_ chat: Chat) {
        finishDelete()
        running.filter { $0.chat?.id == chat.id }.forEach { $0.stop() }
        deleted = chat
        removal = Task { try? await Task.sleep(for: .seconds(5)); if !Task.isCancelled { finishDelete() } }
    }
    func undoDelete() { removal?.cancel(); deleted = nil }
    func finishDelete() {
        removal?.cancel()
        if let d = deleted { deleted = nil; app.store.delete(d) }
    }
}

@main struct CabooseApp: App {
    @State private var app: AppModel
    @State private var router: Router

    init() {
        Store.sweep()
        if UserDefaults.standard.object(forKey: "settings") == nil { Keychain.clear() }
        #if DEBUG
        if Debug.fresh { Debug.reset() }
        #endif
        // Without its store the app has nowhere to keep a chat, so it starts with one that is not saved and not at all only when that fails too.
        guard let store = (try? Store.saved()) ?? (try? Store.temporary()) else { fatalError("No storage") }
        let app = AppModel(store: store)
        _app = State(initialValue: app)
        _router = State(initialValue: Router(app))
    }

    var body: some Scene {
        WindowGroup {
            RootView().environment(app).environment(router).modelContainer(app.store.container)
                .tint(Ink.redText)
                .preferredColorScheme(app.settings.look == .system ? nil : app.settings.look == .dark ? .dark : .light)
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    var body: some View {
        @Bindable var router = router
        Group {
            if app.ready {
                NavigationStack(path: $router.path) {
                    ChatsView().navigationDestination(for: ChatModel.self) { ChatScreen(chat: $0).id($0.id) }
                }
                .onAppear { if router.path.isEmpty { router.new() } }
            } else { SetupView() }
        }
        .task {
            #if DEBUG
            if !app.ready { await Debug.connect(app); Debug.search(app) }
            #endif
            await app.refresh()
        }
        .onChange(of: phase) { _, now in
            if now == .active, app.link != .unknown { Task { await app.refresh() } }
            if now == .background { router.finishDelete() }
        }
    }
}
