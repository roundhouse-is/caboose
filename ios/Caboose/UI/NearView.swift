import SwiftUI

/// What a place alert leaves in the chat: whether it is still on, and the way to end it.
struct NearReceipt: View {
    let step: Step
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    private var on: NearAlert? { app.near.all.first { $0.id == step.alarm } }
    var body: some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 10))
        let color = on == nil ? Ink.faint : app.near.held == nil ? Ink.green : Ink.amber
        VStack(alignment: .leading, spacing: 0) {
            l {
                HStack(spacing: 10) {
                    Lamp(color: color)
                    Text(words).voice(.small).frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 10)
                if let on { Button { app.near.end([on.id]) } label: { Text("End").frame(minWidth: 48, minHeight: 48) }.buttonStyle(WordButton()).accessibilityLabel("End the alert for \(on.name)") }
            }
            if on != nil, app.near.held != nil { OpenSettings().buttonStyle(WordButton()) }
        }
        .padding(.horizontal, 14).frame(minHeight: 48).card(on == nil ? Ink.line : color, fill: on != nil && app.near.held == nil ? Ink.green.opacity(0.12) : .clear)
        .accessibilityElement(children: .contain)
        .task { await app.near.look() }
    }
    private var words: String {
        if let on { return app.near.held.map { "On hold: \(on.name). \($0)" } ?? "Active: tells you once within \(PlaceText.length(on.metres)) of \(on.full)" }
        if step.alarm == nil { return Arguments(step.arguments).flatMap { NearTool.ending($0.text("to")) } == nil ? "No place alert was set" : "Place alert ended" }
        return app.near.looked ? "Place alert is over: you got there, or it was ended" : "Place alert"
    }
}

/// All places that iOS watches for, also those of chats that are gone.
struct NearView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        Form {
            Group {
                if let held = app.near.held, !app.near.all.isEmpty {
                    Section {
                        Text(held).voice(.body)
                        OpenSettings().voice(.strong, Ink.redText)
                    }
                }
                Section {
                    ForEach(app.near.all) { a in
                        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
                        l {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(a.name).voice(.body)
                                Text("Within \(PlaceText.length(a.metres))" + (a.address.isEmpty || a.address == a.name ? "" : " of \(a.address)")).voice(.small, Ink.soft)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
                            Button { app.near.end([a.id]) } label: { Text("End").frame(minWidth: 48, minHeight: 48) }.buttonStyle(WordButton()).accessibilityLabel("End the alert for \(a.name)")
                        }
                    }
                    if app.near.all.isEmpty { Text("None right now. Ask in a chat, such as \"tell me when I am near the station\".").voice(.body, Ink.soft) }
                } footer: {
                    foot("iOS compares your position with the place on this iPhone and tells you once, also when Caboose is closed. \(NearTool.late) Indoors and without Wi-Fi it is less exact. Do not rely on it alone for your stop.")
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Places")
        .task { await app.near.look() }
    }
}
