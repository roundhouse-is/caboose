import SwiftUI

/// The words of the Voice page that depend on what the servers can do.
nonisolated enum VoiceWords {
    static let anytime = "Hears you and answers by voice. What you choose below is for dictation and for reading answers aloud."
    static let choseTurns = "You chose One at a time in Live, so it uses your chat model and what you choose below."
    static let turns = "Goes one at a time: it hears you, asks your chat model and reads the answer aloud, with what you choose below."
    static let nobodyHears = "Live cannot hear you yet. Choose who listens below."
    /// `hears`: somebody writes down what is said, which Live needs where no model `talks`.
    static func live(talks: Bool, way: LiveWay, hears: Bool) -> String { talks && way != .turns ? anytime : !hears ? nobodyHears : talks ? choseTurns : turns }

    static let reads = "Reads your answers aloud."
    /// Said of the iPhone where no server that is set up can do it. `only` is the name of the one server, nil where there are more.
    static func mute(only: String?) -> String { "\(reads) \(only.map { "\($0) has no" } ?? "None of your servers has a") voice for that." }
    /// The same for writing down what is said.
    static func deaf(only: String?) -> String { "\(only.map { "\($0) does not write" } ?? "None of your servers writes") down speech." }
}
extension AppModel {
    /// Who else can do `job`, each with its model for it: the other servers. For reading aloud also what talks in Live and has voices on the
    /// server of that job, or the way back from it, and the other servers only where that one does not do it.
    func others(_ job: Job) -> [(server: ModelServer, model: String)] {
        let own = settings.of(job)
        let there = settings.servers.filter { $0.id != own.id && !$0.needsKey }.compactMap { s in states[s.url].list?.offered(for: job).first.map { (s, $0.id) } }
        guard job == .speak else { return there }
        let does = caps.speak, used = does ? model(.speak) : ""
        guard !own.needsKey, let l = states[own.url].list else { return does ? [] : there }
        let back = l.models.contains { $0.id == used && $0.speaks } ? usual(.speak, own.url, l) : nil
        let here = ([back].compactMap(\.self) + l.offered(for: .speak).filter(\.speaks).map(\.id)).filter { $0 != used }
        return here.map { (own, $0) } + (does ? [] : there)
    }
    /// The name of the only server, for a line about what it cannot do.
    var onlyServer: String? { settings.servers.count == 1 ? jobName(.chat) : nil }
    /// Why the iPhone writes down speech itself. Empty where a server that is set up could.
    var deafLine: String { others(.hear).isEmpty ? VoiceWords.deaf(only: onlyServer) : "" }
}

/// What Live talks with. The choice is that of Models, and opens here too.
struct TalksSection: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let s = app.settings.of(.live), given = app.settings.servers.contains { app.can(.live, $0) }
        // Before its list has come nothing is said about it.
        if given || app.states[s.url].list != nil {
            Section {
                if given { NavigationLink { ModelPicker(job: .live) } label: { JobRow(job: .live, name: "Talks with") } }
            } header: { head("Live") } footer: { foot(VoiceWords.live(talks: app.talker() != nil, way: app.settings.liveWay, hears: !app.hearers.isEmpty)) }
        }
    }
}

/// Who reads aloud and in which voice. Who speaks is a choice when both can, or when another server could.
struct VoiceSection: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        @Bindable var app = app
        let others = app.others(.speak)
        let both = app.caps.speak && app.phone.ready, phone = !app.caps.speak || both && app.settings.phoneSpeaks
        if app.caps.aloud {
            Section {
                if both || !others.isEmpty { who(others, phone: phone) }
                else { valueRow("Who speaks", phone ? "This iPhone" : app.jobName(.speak)) }
                ChoiceRow("Speed", SpeechSpeed.all.map { ($0, SpeechSpeed.name($0)) }, SpeechSpeed.nearest(app.settings.speed)) { app.settings.speed = $0 }
                if phone { NavigationLink { PhoneVoicesView() } label: { valueRow("Voice", PhoneVoices.pick(app.phone.voices ?? [], nil, own: app.phone.own, chosen: app.settings.phoneVoices)?.name ?? "") } }
                else if app.allVoices.count > 1 {
                    ChoiceRow("Voice", app.allVoices.map { ($0, $0) }, app.settings.voice) { app.settings.voice = $0 }.onAppear { if !app.allVoices.contains(app.settings.voice) { app.settings.voice = app.voice } }
                } else if app.allVoices.isEmpty, app.wantsVoice {
                    HStack(spacing: 12) { Text("Voice").voice(.body); TextField("Name", text: $app.settings.voice, prompt: Text("Name").foregroundStyle(Ink.faint)).voice(.mono).multilineTextAlignment(.trailing).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityLabel("Voice") }
                }
            } header: { head("Voice") } footer: { if !app.caps.speak { foot(others.isEmpty ? VoiceWords.mute(only: app.onlyServer) : VoiceWords.reads) } }
        }
    }
    /// The one in use first, then the others and the iPhone. Beside another model of the same server the model's own name tells them apart.
    private func who(_ others: [(server: ModelServer, model: String)], phone: Bool) -> some View {
        let own = app.settings.of(.speak), used = JobPick(server: own.id, model: app.model(.speak)), iPhone = JobPick()
        let servers = (app.caps.speak ? [(own, used)] : []) + others.map { ($0.server, JobPick(server: $0.server.id, model: $0.model)) }
        let rows = servers.map { s, p in (p, servers.filter { $0.0.id == s.id }.count > 1 ? app.title(p.model, on: s) : p == used ? app.jobName(.speak) : app.settings.label(s)) }
        return ChoiceRow("Who speaks", rows + (app.phone.ready ? [(iPhone, "This iPhone")] : []), phone ? iPhone : used) { p in
            app.settings.phoneSpeaks = p == iPhone
            if p != iPhone, p != used, let s = app.settings.server(p.server) { app.choose(.speak, p.model, on: s) }
        }
    }
}

/// How fast an answer is read, as on Android.
nonisolated enum SpeechSpeed {
    static let all = [0.8, 1, 1.25, 1.5]
    static func name(_ s: Double) -> String { "\(s.formatted(.number.locale(Locale(identifier: "en_US_POSIX"))))x" }
    /// A backup can have another one.
    static func nearest(_ s: Double) -> Double { all.min { abs($0 - s) < abs($1 - s) } ?? 1 }
}

/// The voices of the iPhone by language. A tap picks one and plays it, so it is heard before it is needed.
private struct PhoneVoicesView: View {
    @Environment(AppModel.self) private var app
    @State private var every = false
    @State private var whole: Set<String> = []
    @State private var trial = Trial()
    private let few = 5

    var body: some View {
        let all = app.phone.voices ?? [], own = app.phone.own, languages = PhoneVoices.languages(all, own: own)
        // An iPhone has voices for dozens of languages, and few people read in more than those it is set to.
        let mine = languages.enumerated().filter { $0.offset == 0 || app.settings.phoneVoices[$0.element] != nil || own.map(PhoneVoices.language).contains($0.element) }.map(\.element)
        List {
            Section { Text("\(languages.count > 1 ? "Each answer is read in its own language. " : "")Tap a voice to use it and hear it.").voice(.small, Ink.soft) }
                .listRowBackground(Color.clear).listRowInsets(.init(top: 8, leading: 4, bottom: 8, trailing: 4)).listRowSeparator(.hidden)
            if let f = trial.fault { Text(f).voice(.small, Ink.redText).listRowBackground(Ink.surface) }
            ForEach(every ? languages : mine, id: \.self) { language in
                let there = PhoneVoices.of(all, language, own: own), used = PhoneVoices.pick(all, language, own: own, chosen: app.settings.phoneVoices)?.id
                Section {
                    // The one in use is always among those on show.
                    ForEach(there.enumerated().filter { whole.contains(language) || $0.offset < few || $0.element.id == used }.map(\.element), id: \.id) { v in
                        let detail = [PhoneVoices.about(v, among: there), trial.id == v.id ? trial.playing ? "Playing" : "Getting the sound" : nil].compactMap(\.self).joined(separator: ", ")
                        ModelChoice(name: v.name, detail: detail.isEmpty ? nil : detail, plain: true, on: v.id == used) {
                            app.settings.phoneVoices[language] = v.id
                            trial.hear(v, app.phone, app.settings.speed)
                        }
                    }
                    if there.count > few, !whole.contains(language) { Button("All \(there.count) \(PhoneVoices.name(language)) voices") { whole.insert(language) }.voice(.body, Ink.redText).listRowBackground(Ink.surface) }
                } header: { head(PhoneVoices.name(language)) }
            }
            if !every, mine.count < languages.count { Button("All \(languages.count) languages") { every = true }.voice(.body, Ink.redText).listRowBackground(Ink.surface) }
        }
        .settingsPage("Voice")
        .onDisappear { trial.stop() }
    }
}

/// The voice that is being tried, one at a time.
@Observable private final class Trial {
    private(set) var id: String?
    private(set) var playing = false
    private(set) var fault: String?
    private let speaker = Speaker()
    private var work: Task<Void, Never>?

    /// Plays `v`, or stops it when it is the one that plays.
    func hear(_ v: LocalVoice, _ phone: PhoneVoice, _ speed: Double) {
        let again = id == v.id
        stop(); fault = nil
        guard !again else { return }
        id = v.id
        work = Task {
            do {
                let sound = try await phone.say(PhoneVoices.sample(v.tag), v)
                playing = true
                try await speaker.play(aloud: sound, speed: speed)
            } catch { if Task.isCancelled { return }; fault = Speech.why(error, voice: "") }
            id = nil; playing = false
        }
    }
    func stop() { work?.cancel(); work = nil; id = nil; playing = false }
}
