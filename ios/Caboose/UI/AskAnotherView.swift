import SwiftUI

/// Lists who can be asked the same question. A tap on a name asks it, once.
struct AskAnotherSheet: View {
    let chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var words = ""
    var body: some View {
        NavigationStack {
            List {
                // It goes away with the answer that closes this sheet.
                if let o = chat.offer {
                    let all = chat.choices(o), why = chat.second(o).why, typed = app.unlisted
                    Section { VStack(alignment: .leading, spacing: 8) {
                        if !why.isEmpty { Text(why).voice(.strong) }
                        Text("The same question goes to one other model, once." + (o.failed ? "" : " Your first answer stays.")).voice(.body)
                        Text("The first answer of a model can take a minute." + (o.photo && !typed ? " Models that cannot read photos are left out." : "")).voice(.small, Ink.soft)
                    } }
                    .listRowBackground(Color.clear).listRowInsets(.init(top: 8, leading: 4, bottom: 8, trailing: 4)).listRowSeparator(.hidden)
                    Section {
                        ForEach(all.filter { ComputerAsServer.row($0.model.id) ? words.isEmpty || $0.server.name.localizedCaseInsensitiveContains(words) : $0.model.fits(words) }) { m in ModelChoice(name: ChatModel.named(m.model.id, m.server), detail: detail(m)) { ask(m.model.id, m.server.id) } }
                        if typed { ModelName(word: "Ask", name: "", none: false) { ask($0) } }
                        else if app.list == nil { Text(app.link == .checking ? "Asking your server what it has" : "The list of models has not come yet.").voice(.small, Ink.soft).listRowBackground(Color.clear) }
                        else if all.isEmpty { Text("Your server lists no other chat model" + (o.photo ? " that reads photos." : ".")).voice(.small).listRowBackground(Color.clear) }
                    }
                }
            }
            .listSectionSpacing(8).contentMargins(.top, 0, for: .scrollContent).scrollContentBackground(.hidden).grounded()
            .modifier(Searching(on: chat.offer.map { chat.choices($0).count > 8 } ?? false, words: $words))
            .navigationTitle("Ask another model").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .task { await app.refresh() }
    }
    private func ask(_ model: String, _ server: String? = nil) { dismiss(); chat.ask(another: model, on: server) }
    private func detail(_ m: ChatModel.Other) -> String? {
        let parts = [ComputerAsServer.row(m.model.id) ? "" : app.settings.label(m.server), m.model.can ?? ""].filter { !$0.isEmpty }
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
    }
}

/// Stands above an answer that was asked for as another one, so that two answers are never taken for one.
struct AnotherAnswer: View {
    let model: String
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Rule()
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: 6) { by }
                VStack(alignment: .leading, spacing: 2) { by }
            }
        }
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
    }
    @ViewBuilder private var by: some View { Stencil("Another answer, by", Ink.soft); Text(model).voice(.mono) }
}
