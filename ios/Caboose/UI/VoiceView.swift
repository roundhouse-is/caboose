import SwiftUI

/// Who reads aloud and in which voice. Who speaks is a choice only when both can.
struct VoiceSection: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        @Bindable var app = app
        let both = app.caps.speak && app.phone.ready, phone = !app.caps.speak || both && app.settings.phoneSpeaks
        if app.caps.aloud {
            Section {
                if both { ChoiceRow("Who speaks", [(false, app.jobName(.speak)), (true, "This iPhone")], phone) { app.settings.phoneSpeaks = $0 } }
                else { valueRow("Who speaks", phone ? "This iPhone" : app.jobName(.speak)) }
                ChoiceRow("Speed", SpeechSpeed.all.map { ($0, SpeechSpeed.name($0)) }, SpeechSpeed.nearest(app.settings.speed)) { app.settings.speed = $0 }
                if phone { NavigationLink { PhoneVoicesView() } label: { valueRow("Voice", PhoneVoices.pick(app.phone.voices ?? [], nil, own: app.phone.own, chosen: app.settings.phoneVoices)?.name ?? "") } }
                else if app.allVoices.count > 1 {
                    ChoiceRow("Voice", app.allVoices.map { ($0, $0) }, app.settings.voice) { app.settings.voice = $0 }.onAppear { if !app.allVoices.contains(app.settings.voice) { app.settings.voice = app.voice } }
                } else if app.allVoices.isEmpty, app.wantsVoice {
                    HStack(spacing: 12) { Text("Voice").voice(.body); TextField("Name", text: $app.settings.voice, prompt: Text("Name").foregroundStyle(Ink.faint)).voice(.mono).multilineTextAlignment(.trailing).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityLabel("Voice") }
                }
            } header: { head("Voice") } footer: { if !app.caps.speak { foot("\(app.jobName(.speak)) has no voice.") } }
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
