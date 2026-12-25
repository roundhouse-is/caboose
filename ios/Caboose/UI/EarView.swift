import SwiftUI

/// The download of the hearing of the iPhone, from the offer to the end of it. `then` is what the person came for.
struct EarOffer: View {
    var why = "", then = ""
    var go: (() -> Void)?
    @Environment(AppModel.self) private var app
    private static let offer = "This iPhone can write down what you say. It understands German, English and 23 more languages, and your voice stays here."

    var body: some View {
        let ear = app.ear, size = megabytes(ear.bytes), far = "\(megabytes(ear.done).replacing(" MB", with: "")) of \(size)"
        VStack(alignment: .leading, spacing: 12) {
            switch ear.at {
            case .unfit: text(ear.note, Ink.soft)
            case .none, .broken:
                if ear.at == .broken { text(ear.note, Ink.redText) } else { text(why.isEmpty ? Self.offer : "\(why) \(Self.offer)", Ink.soft) }
                if ear.next == .delete {
                    text("The download is on this iPhone, but it did not start.", Ink.soft)
                    Button("Delete download") { app.settings.phoneHears = false; ear.delete() }.buttonStyle(MainButton())
                } else if ear.next == .start {
                    text("The download of \(size) is here. It has to start once.")
                    Button("Start it") { ear.load(mobile: false) }.buttonStyle(MainButton())
                } else {
                    text("One download of \(size)\(ear.done > 0 ? ", \(megabytes(ear.done)) of it is here" : "").")
                    if ear.metered {
                        text("You are on mobile data.")
                        Pair { Button("Wait for Wi-Fi") { ear.load(mobile: false) }.buttonStyle(OutlineButton()); mobile }
                    } else { Button("Download \(size)") { ear.load(mobile: false) }.buttonStyle(MainButton()) }
                    if ear.at == .broken, ear.done > 0 { Button("Delete download") { app.settings.phoneHears = false; ear.delete() }.buttonStyle(OutlineButton()) }
                }
            case .waiting:
                text("Waiting for \(ear.metered ? "Wi-Fi" : "a connection"), \(far). It goes on by itself.")
                Pair { stop; if ear.metered { mobile } }
            case .loading:
                text("Downloading, \(far)")
                ProgressView(value: min(1, Double(ear.done) / Double(max(1, ear.bytes)))).tint(Ink.red).accessibilityLabel("Download")
                Text("You can leave Caboose meanwhile.").voice(.small, Ink.soft)
                stop
            case .checking:
                text("Downloaded. Starting it once to see that it works.")
                ProgressView().accessibilityLabel("Starting")
            case .ready:
                text("This iPhone is ready to listen.")
                if let go { Button(then, action: go).buttonStyle(MainButton()) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onChange(of: ear.at) { _, now in
            if now == .ready || now == .broken { AccessibilityNotification.Announcement(now == .ready ? "This iPhone is ready to listen." : ear.note).post() }
        }
    }
    private func text(_ t: String, _ c: Color = Ink.text) -> some View { Text(t).voice(.body, c).fixedSize(horizontal: false, vertical: true) }
    private var mobile: some View { Button("Use mobile data") { app.ear.load(mobile: true) }.buttonStyle(MainButton()) }
    private var stop: some View { Button("Stop") { app.ear.stop() }.buttonStyle(OutlineButton()) }
}

/// Nobody hears yet, and a person has to say who should: nothing was begun.
extension PhoneEar {
    var choosing: Bool { at == .none || at == .broken }
    var title: String { choosing ? "How should Caboose listen?" : "Listen on this iPhone" }

    /// What the offer asks for: a whole download that broke when it started is deleted, never started or fetched again, unless Caboose
    /// ended while it started.
    enum Next { case delete, start, download }
    static func next(_ at: At, done: Int64, bytes: Int64, note: String) -> Next {
        if at == .broken, done >= bytes, note != ended { return .delete }
        return done >= bytes ? .start : .download
    }
    var next: Next { Self.next(at, done: done, bytes: bytes, note: note) }
}

/// The two ways to be heard when no server listens, side by side until one is taken. Neither stands out, and nothing begins by itself.
/// `then` is what the person came for, `service` adds a server.
struct EarChoice: View {
    let then: String, service: () -> Void, go: () -> Void
    @Environment(AppModel.self) private var app
    var body: some View {
        let ear = app.ear, size = megabytes(ear.bytes)
        if !ear.choosing { EarOffer(then: then, go: go) } else {
            VStack(alignment: .leading, spacing: 12) {
                text(ChatGpt.owns(app.settings.url) ? "Your ChatGPT plan answers chats. OpenAI does not let other apps use its voice with the plan." : "\(app.jobName(.hear)) cannot listen.", Ink.soft)
                way("With a voice service") {
                    text("Add a server that can listen and speak. Your voice then goes to it, and it may cost money.", Ink.soft)
                    Button("Add a voice service", action: service).buttonStyle(OutlineButton())
                }
                way("On this iPhone") {
                    text("Your voice stays here, at no extra cost. It knows German, English and 23 more languages.", Ink.soft)
                    if ear.at == .broken { text(ear.note, Ink.redText) }
                    if ear.next == .delete {
                        text("The download is on this iPhone, but it did not start.", Ink.soft)
                        Button("Delete download") { app.settings.phoneHears = false; ear.delete() }.buttonStyle(OutlineButton())
                    } else if ear.next == .start {
                        text("The download of \(size) is here. It has to start once.")
                        Button("Start it") { ear.load(mobile: false) }.buttonStyle(OutlineButton())
                    } else {
                        if ear.metered || ear.done > 0 { text("One download of \(size)\(ear.done > 0 ? ", \(megabytes(ear.done)) of it is here" : "").") }
                        if ear.metered {
                            text("You are on mobile data.")
                            Pair { Button("Wait for Wi-Fi") { ear.load(mobile: false) }.buttonStyle(OutlineButton()); Button("Use mobile data") { ear.load(mobile: true) }.buttonStyle(MainButton()) }
                        } else { Button("Download \(size)") { ear.load(mobile: false) }.buttonStyle(OutlineButton()) }
                        if ear.at == .broken, ear.done > 0 { Button("Delete download") { app.settings.phoneHears = false; ear.delete() }.buttonStyle(OutlineButton()) }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
    private func way(_ title: String, @ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10) { Text(title).voice(.strong).accessibilityAddTraits(.isHeader); content() }
            .padding(16).frame(maxWidth: .infinity, alignment: .leading).card()
    }
    private func text(_ t: String, _ c: Color = Ink.text) -> some View { Text(t).voice(.body, c).fixedSize(horizontal: false, vertical: true) }
}

/// Who writes down what is said, as one row of Settings.
struct ListenSection: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let who = switch app.hearers.first { case .server: app.jobName(.hear); case .phone: "This iPhone"; case .system: SystemEar.name; case nil: "Nobody yet" }
        Section { NavigationLink { ListenView() } label: { valueRow("Who listens", who) } } header: { head("Listening") }
    }
}

private struct ListenView: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let server = app.caps.hear, ready = app.ear.ready, fit = app.ear.fits, system = SystemEar.available
        let given = app.jobName(.hear), name = given == "Your server" ? "your server" : given, start = name.prefix(1).uppercased() + name.dropFirst()
        let own = fit ? ready : system
        let phone = !server || own && app.settings.phoneHears
        let label = fit ? "This iPhone" : SystemEar.name
        List {
            Group {
                if server || own {
                    Section {
                        if server { ModelChoice(name: "Your server", detail: "Your voice goes to \(name).", plain: true, on: !phone) { app.settings.phoneHears = false } }
                        if own {
                            let detail = fit ? "Your voice stays here.\(server ? "" : " \(start) does not listen.")" : "\(SystemEar.goes)\(server ? "" : " \(start) does not listen.")"
                            ModelChoice(name: label, detail: detail, plain: true, on: phone) { if server { app.settings.phoneHears = true } }
                        }
                    }
                }
                Section {
                    if fit && ready {
                        ViewThatFits(in: .horizontal) {
                            HStack { size; Spacer(); delete }
                            VStack(alignment: .leading, spacing: 4) { size; delete }
                        }
                    } else if fit || !system {
                        EarOffer(why: server ? "" : "\(start) does not listen.").padding(.vertical, 6)
                    }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Who listens")
    }
    private var size: some View { Text("\(megabytes(app.ear.bytes)) on this iPhone.").voice(.body) }
    private var delete: some View { Button { app.settings.phoneHears = false; app.ear.delete() } label: { Text("Delete").frame(minHeight: 48) }.buttonStyle(WordButton()).accessibilityLabel("Delete the download for listening") }
}

/// Whose work the iPhone listens with, and whose work the line to a computer is made of.
struct Credits: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        List {
            if app.ear.can != .no { Section {
                Text("Parakeet TDT 0.6B v3 by NVIDIA, CC BY 4.0, in the smaller int8 files of the sherpa-onnx project. It runs on sherpa-onnx, Apache 2.0, with ONNX Runtime, MIT.").voice(.body)
                link("Parakeet licence", "https://creativecommons.org/licenses/by/4.0/")
                link("sherpa-onnx licence", "https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.4/LICENSE")
                link("ONNX Runtime licence", "https://github.com/microsoft/onnxruntime/blob/main/LICENSE")
            } header: { head("Listening on this iPhone") }
            .listRowBackground(Ink.surface) }
            #if DEBUG
            if ComputerSwitch.on { Section {
                Text(LineLicences.words).voice(.body)
                NavigationLink { LineLicencesPage() } label: { Text(LineLicences.title).voice(.body).frame(minHeight: 48) }
            } header: { head(LineLicences.section) }
            .listRowBackground(Ink.surface) }
            #endif
        }
        .settingsPage("Credits")
    }
    private func link(_ name: String, _ to: String) -> some View { Link(name, destination: URL(string: to)!).voice(.body, Ink.redText).frame(minHeight: 48) }
}
