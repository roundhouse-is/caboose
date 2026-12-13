import SwiftData
import SwiftUI

/// The history. It is the root of the app, under the open chat.
struct ChatsView: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query(sort: \Chat.updated, order: .reverse) private var chats: [Chat]
    @Query private var memories: [Memory]
    @State private var words = ""
    @State private var settings = false
    /// The chat that something is about to be done with.
    @State private var more: Chat?
    @State private var asks = false
    @ScaledMetric(relativeTo: .body) private var scaled = 48
    /// The button grows with the text, up to where it would take the line from the field.
    private var side: CGFloat { min(60, max(48, scaled)) }

    private var groups: [(String, [Chat])] {
        let found = (words.trimmingCharacters(in: .whitespaces).isEmpty ? chats : app.store.search(words)).filter { $0 != router.deleted }
        let by = Dictionary(grouping: found) { historyGroup($0.updated, pinned: $0.pinned) }
        return ["Pinned", "Today", "This week", "Earlier"].compactMap { g in by[g].map { (g, $0) } }
    }

    var body: some View {
        List {
            if words.isEmpty {
                VStack(alignment: .leading, spacing: 10) { Display("Chats", 44); Rule(heavy: true) }.padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                NavigationLink { MemoryView() } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "bookmark").foregroundStyle(Ink.soft).accessibilityHidden(true)
                        Text("Memory").voice(.strong).frame(maxWidth: .infinity, alignment: .leading)
                        Text("\(memories.count)").voice(.small, Ink.faint).accessibilityLabel("\(memories.count) saved")
                    }
                    .frame(minHeight: 44)
                }
                .plainRow()
            }
            ForEach(groups, id: \.0) { name, rows in
                Section { ForEach(rows) { row($0) } } header: { Stencil(name).padding(.top, 8) }
            }
            if groups.isEmpty {
                Text(words.isEmpty ? "No chats yet. What you ask is kept here, on this iPhone." : "Nothing found for \"\(words)\".").voice(.body, Ink.soft).padding(.vertical, 20).plainRow().listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .scrollDismissesKeyboard(.interactively)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { Button("Settings", systemImage: "gearshape") { settings = true }.tint(Ink.text) }
        }
        .navigationTitle("Chats").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .sheet(isPresented: $settings) { SettingsView() }
        .background { Color.clear.choices($asks, more?.title ?? "") { more.map(actions) ?? [] } }
        .onChange(of: router.granted) { settings = false }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            HStack(spacing: 10) {
                SearchBox(label: "Search chats", words: $words)
                Button("New chat", systemImage: "square.and.pencil") { router.new() }.labelStyle(.iconOnly).buttonStyle(.plain).font(.system(size: side * 0.4, weight: .medium)).foregroundStyle(Ink.text)
                    .frame(width: side, height: side).background(Ink.surface, in: .circle).overlay { Circle().strokeBorder(Ink.edge, lineWidth: 2) }.contentShape(.circle)
            }
            .padding(.horizontal, 16).padding(.vertical, 8).background(Ink.ground)
        }
        .safeAreaInset(edge: .bottom) {
            if router.deleted != nil {
                HStack { Text("Chat deleted.").voice(.small, Ink.ground).frame(maxWidth: .infinity, alignment: .leading); Button("Undo") { router.undoDelete() }.buttonStyle(WordButton(color: Ink.ground)) }
                    .padding(.horizontal, 16).background(Ink.text, in: .rect(cornerRadius: 14)).padding(.horizontal, 16).padding(.bottom, 8)
            }
        }
        .animation(.snappy(duration: 0.22), value: router.deleted?.id)
    }

    private func row(_ c: Chat) -> some View {
        HStack(spacing: 4) {
            Button { router.open(c) } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(c.title).voice(.strong).lineLimit(2).multilineTextAlignment(.leading)
                    Text(detail(c)).voice(.small, Ink.faint).lineLimit(2).multilineTextAlignment(.leading)
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            Button("More for \(c.title)", systemImage: "ellipsis") { more = c; asks = true }.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.soft).target()
        }
        .plainRow()
        .swipeActions(edge: .leading) { Button(c.pinned ? "Unpin" : "Pin", systemImage: c.pinned ? "pin.slash" : "pin") { pin(c) }.tint(Ink.soft) }
        .swipeActions { Button("Delete", systemImage: "trash", role: .destructive) { router.delete(c) }.tint(Ink.button) }
    }
    private func actions(_ c: Chat) -> [Choice] {
        [Choice(label: c.pinned ? "Unpin chat" : "Pin chat", icon: c.pinned ? "pin.slash" : "pin") { pin(c) }, Choice(label: "Delete chat", icon: "trash", red: true) { router.delete(c) }]
    }
    private func pin(_ c: Chat) { c.pinned.toggle(); try? app.store.context.save() }

    /// The time and what the chat did.
    private func detail(_ c: Chat) -> String {
        let when = Calendar.current.isDateInToday(c.updated) ? c.updated.formatted(date: .omitted, time: .shortened) : c.updated.formatted(.dateTime.day().month(.abbreviated))
        let did = c.ordered.flatMap(\.steps).filter { $0.state == .done }.map(\.label).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return ([when] + did.prefix(2) + (did.count > 2 ? ["\(did.count - 2) more"] : [])).joined(separator: ", ")
    }
}

extension View {
    func plainRow() -> some View { listRowBackground(Ink.ground).listRowSeparatorTint(Ink.line).listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 8)) }
}

/// Everything Caboose remembers. It can be added to and deleted here.
struct MemoryView: View {
    @Environment(AppModel.self) private var app
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @State private var new = ""
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display("Memory", 44); Rule(heavy: true)
                Text("What Caboose knows about you. New chats start with it. It stays on this iPhone.").voice(.small, Ink.soft)
            }
            .padding(.trailing, 8)
            .plainRow().listRowSeparator(.hidden)
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout())
            l {
                TextField("Add something to remember", text: $new, prompt: Text("Add something to remember").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit((type.isAccessibilitySize ? 2 : 1)...4).accessibilityLabel("Something to remember").submitLabel(.done).onSubmit(add)
                Button("Add", action: add).buttonStyle(WordButton()).disabled(new.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .plainRow().listRowSeparator(.hidden, edges: .bottom)
            ForEach(memories) { m in
                HStack(spacing: 4) {
                    VStack(alignment: .leading, spacing: 3) { Text(m.text).voice(.body); Text(m.learned ? "Learned in a chat" : "Added by you").voice(.small, Ink.faint) }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4).accessibilityElement(children: .combine)
                    Button("Forget", systemImage: "trash") { forget(m) }.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.faint).target().accessibilityLabel("Forget: \(m.text)")
                }
                .plainRow().swipeActions { Button("Forget", systemImage: "trash", role: .destructive) { forget(m) }.tint(Ink.button) }
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .navigationTitle("Memory").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
    }
    private func add() { app.memories.save(new, learned: false); new = "" }
    private func forget(_ m: Memory) { app.store.context.delete(m); try? app.store.context.save() }
}
