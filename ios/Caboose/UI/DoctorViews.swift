import SwiftUI

/// The People part after Diagnoses, with Find a doctor and one card per candidate.
struct HealthPeoplePart: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    let canSearch: Bool
    let onAddPerson: () -> Void
    let onRole: (FolderEntry) -> Void
    let onFind: (String) -> Void
    let notForMe: [NotForMe.Place]
    let onMyDoctor: (FolderEntry) -> Void
    let onBook: (FolderEntry) -> Void
    let onNotForMe: (DoctorFind.CandidateInfo) -> Void
    let onSuggestAgain: (NotForMe.Place) -> Void
    let onSearchFurther: (Bool) -> Void
    let onStopSearch: () -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var sort = "near"

    private var status: DoctorDesk.Status? { app.folders.doctorState(folder.id) }
    private func personRank(_ e: FolderEntry) -> Int {
        let info = HealthPeople.parse(e)
        if info.role == "gp" { return 0 }
        if info.role == "preferred" { return 1 }
        if HealthPeople.isReferral(e) { return 2 }
        if info.role == "pharmacy" { return 4 }
        return 3
    }
    private var people: [FolderEntry] { state.people.filter { HealthPeople.isPersonRow($0) && $0.sure && !HealthPeople.isOwnDoctor($0) }.sorted { a, b in personRank(a) == personRank(b) ? a.id < b.id : personRank(a) < personRank(b) } }
    private var candidates: [FolderEntry] { state.candidates.filter { !$0.gone } }
    private var shown: DoctorFind.Shown<FoundDoctor> {
        DoctorFind.arrange(candidates.map { FoundDoctor(key: $0.id, info: DoctorFind.decodeCandidate($0.plan ?? "")) }, info: \.info, notForMe: notForMe,
                           own: HealthPeople.ownPlaces(folder.entries), origin: nil, soonest: sort == "soon")
    }

    private func dayText(_ d: Date) -> String {
        HealthDates.day(Day(d, .current))
    }

    private func activeLine(_ raw: String) -> some View {
        let base = raw.isEmpty ? HealthWords.findingDoctors : raw
        let text = base.hasSuffix("...") || base.hasSuffix(".") ? base : "\(base)..."
        return HStack(alignment: .center, spacing: 8) {
            ProgressView().controlSize(.small).tint(Ink.soft)
            Text(text).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }

    var body: some View {
        Stencil(HealthWords.people)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow().listRowSeparator(.hidden).id(HealthWords.people)

        let arranged = shown
        let found = !arranged.rows.isEmpty || !arranged.hidden.isEmpty
        if people.isEmpty && !found {
            VStack(alignment: .leading, spacing: 10) {
                if status?.running == true {
                    activeLine(status?.line ?? "")
                } else if !(status?.fault ?? "").isEmpty {
                    Text(status!.fault).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                } else if let noResults = status?.noResults, !noResults.isEmpty {
                    Text(noResults).voice(.body).fixedSize(horizontal: false, vertical: true)
                    ButtonPairView {
                        Button(HealthWords.searchFurther) { onSearchFurther(false) }.buttonStyle(OutlineButton(fill: true))
                        Button(HealthWords.anyInsurance) { onSearchFurther(true) }.buttonStyle(OutlineButton(fill: true))
                    }
                    Rule().padding(.vertical, 4)
                }
                if open {
                    ButtonPairView {
                        Button(HealthWords.addPerson) { onAddPerson() }.buttonStyle(OutlineButton(fill: true))
                        if status?.running == true {
                            Button(HealthWords.stopSearch) { onStopSearch() }.buttonStyle(OutlineButton(fill: true))
                        } else if canSearch {
                            Button(HealthWords.findADoctor) { onFind("") }.buttonStyle(MainButton())
                        }
                    }
                }
            }
            .padding(.vertical, 8).padding(.trailing, 8)
            .plainRow().listRowSeparator(.hidden)
        } else {
            ForEach(people) { e in personRow(e).plainRow().listRowSeparator(.hidden).id("person:\(e.value)") }
            if status?.running == true {
                activeLine(status?.line ?? "")
                    .padding(.vertical, 6).padding(.trailing, 8).plainRow().listRowSeparator(.hidden).id("doctor-search")
            } else if !(status?.fault ?? "").isEmpty {
                Text(status!.fault).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 6).padding(.trailing, 8).plainRow().listRowSeparator(.hidden).id("doctor-search")
            }
            if found { foundList(arranged) }
            let noResults = status?.noResults ?? ""
            if status?.running != true, !noResults.isEmpty, arranged.rows.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text(noResults).voice(.body).fixedSize(horizontal: false, vertical: true)
                    ButtonPairView {
                        Button(HealthWords.searchFurther) { onSearchFurther(false) }.buttonStyle(OutlineButton(fill: true))
                        Button(HealthWords.anyInsurance) { onSearchFurther(true) }.buttonStyle(OutlineButton(fill: true))
                    }
                }
                .padding(.vertical, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden).id("no-doctors")
                Rule().padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            }
            if open {
                Rule().padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                VStack(alignment: .leading, spacing: 10) {
                    ButtonPairView {
                        if !people.isEmpty {
                            Button(HealthWords.addPerson) { onAddPerson() }.buttonStyle(OutlineButton(fill: true))
                        }
                        if status?.running == true {
                            Button(HealthWords.stopSearch) { onStopSearch() }.buttonStyle(OutlineButton(fill: true))
                        } else if canSearch {
                            Button(HealthWords.findADoctor) { onFind("") }.buttonStyle(MainButton())
                        }
                    }
                }
                .padding(.vertical, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            }
        }
    }

    private func personRow(_ e: FolderEntry) -> some View {
        let info = HealthPeople.parse(e)
        let ref = HealthPeople.isReferral(e)
        let role = HealthPeople.roleLabel(info.role)
        let source = e.added || e.said ? HealthWords.addedByYou : HealthWords.fromLetter(dayText(state.mail(e)?.at ?? e.at))
        let away = !ref && role == HealthWords.rolePreferred ? HealthPeople.awayLine(e, notices: folder.entries.filter { $0.kind == .notice }) : nil
        return VStack(alignment: .leading, spacing: 5) {
            Text(e.value.isEmpty ? e.words : e.value).voice(.strong).fixedSize(horizontal: false, vertical: true)
            let what = ref ? e.words : e.words
            if !what.isEmpty {
                Text(what).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            if !source.isEmpty { Text(source).voice(.small, Ink.soft) }
            let place = HealthPeople.placeLine(words: e.words, place: info.place)
            if !place.isEmpty { Text(place).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if !info.phone.isEmpty { Text(info.phone).voice(.small, Ink.soft) }
            if let away { Text(away).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
            if open {
                let compact = !type.isAccessibilitySize
                if ref {
                    if canSearch { Button(HealthWords.findKind(e.value)) { onFind(e.value) }.buttonStyle(OutlineButton(inline: compact)) }
                } else {
                    Button(role.isEmpty ? HealthWords.setRole : role) { onRole(e) }.buttonStyle(OutlineButton(inline: compact))
                        .accessibilityLabel("\(HealthWords.setRole): \(e.value)")
                }
            }
        }
        .padding(.vertical, 6).padding(.trailing, 8)
    }

    @ViewBuilder private func foundList(_ shown: DoctorFind.Shown<FoundDoctor>) -> some View {
        if !people.isEmpty {
            Rule().padding(.top, 8).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        }
        let kind = status?.spec?.kind ?? shown.rows.first?.info.searched ?? ""
        Stencil(HealthWords.foundTitle(kind, shown.rows.count), Ink.soft)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 10)
            .accessibilityAddTraits(.isHeader)
            .plainRow().listRowSeparator(.hidden).id("doctors")
        if shown.rows.count > 1 {
            Wrap(gap: 8) {
                Chip(text: HealthWords.sortNearest, on: sort == "near", action: { sort = "near" })
                Chip(text: HealthWords.sortSoonest, on: sort == "soon", action: { sort = "soon" })
            }
            .padding(.vertical, 4).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
        }
        let byKey = Dictionary(uniqueKeysWithValues: candidates.map { ($0.id, $0) })
        FoundDoctorList(shown: shown, origin: nil, open: open,
                        onMyDoctor: { d in byKey[d.key].map(onMyDoctor) },
                        onBook: { d in byKey[d.key].map(onBook) },
                        onNotForMe: { d in onNotForMe(d.info) },
                        onSuggestAgain: onSuggestAgain)
            .padding(.vertical, 4).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
    }
}

/// The sheet that adds a person by hand.
struct AddPersonSheet: View {
    let onSaved: (String, String, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var what = ""
    @State private var phone = ""
    @Environment(\.dynamicTypeSize) private var type

    private var buttons: some View {
        Button(HealthWords.save) { onSaved(name.trimmingCharacters(in: .whitespacesAndNewlines), what.trimmingCharacters(in: .whitespacesAndNewlines), phone.trimmingCharacters(in: .whitespacesAndNewlines)) }
            .buttonStyle(MainButton()).disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Stencil(HealthWords.personName, Ink.soft)
                    TextField(HealthWords.personName, text: $name, prompt: Text("Dr Lena Beispiel").foregroundStyle(Ink.faint)).voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.personName)
                    Stencil(HealthWords.personRoleOptional, Ink.soft)
                    TextField(HealthWords.personRoleOptional, text: $what, prompt: Text(HealthWords.personRoleHint).foregroundStyle(Ink.faint)).voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.personRoleOptional)
                    Stencil(HealthWords.personPhoneOptional, Ink.soft)
                    TextField(HealthWords.personPhoneOptional, text: $phone, prompt: Text("0221 5550100").foregroundStyle(Ink.faint)).voice(.body).keyboardType(.phonePad).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.personPhoneOptional)
                    if type.isAccessibilitySize { buttons.padding(.top, 6) }
                }.padding(20).id("end")
            }
            #if DEBUG
            .seedScroll()
            #endif
            .grounded().navigationTitle(HealthWords.addPerson).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !type.isAccessibilitySize { buttons.padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() } }
            }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.medium, .large])
    }
}

/// Selects Your GP, Preferred doctor or Pharmacy for a person row.
struct PersonRoleSheet: View {
    let person: FolderEntry
    let onPick: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let current = HealthPeople.parse(person).role
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text(person.value).voice(.strong)
                    ForEach(["gp", "preferred", "pharmacy", ""], id: \.self) { code in
                        let label = code == "gp" ? HealthWords.roleGP : code == "preferred" ? HealthWords.rolePreferred : code == "pharmacy" ? HealthWords.rolePharmacy : HealthWords.roleNone
                        let isCurrent = !code.isEmpty && current == code
                        Button { onPick(code) } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(label).voice(.strong).fixedSize(horizontal: false, vertical: true)
                                if isCurrent { Text("Current").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            }
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                            .padding(.horizontal, 14).padding(.vertical, 10)
                            .card(Ink.edge)
                        }
                        .buttonStyle(.plain)
                        .accessibilityValue(isCurrent ? "Current" : "")
                    }
                }.padding(20).id("end")
            }
            #if DEBUG
            .seedScroll()
            #endif
            .grounded().navigationTitle(HealthWords.setRole).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .presentationDetents([.medium, .large])
    }
}

/// The start card of Find a doctor: kind, place, insurance, languages and depth.
struct FindDoctorSheet: View {
    let region: String
    let initialKind: String
    let initialInsurance: String
    let onFind: (DoctorDesk.Spec) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var kind: String
    @State private var custom: String
    @State private var whereMode = "town"
    @State private var town = ""
    @State private var insurance: String
    @State private var langs: [String]
    @State private var selectedLangs: [String]
    @State private var depth = "normal"

    private static let kinds: [(String, String)] = [
        ("gp", HealthWords.kindGP), ("dermatologist", HealthWords.kindDerm), ("eye_doctor", HealthWords.kindEye),
        ("dentist", HealthWords.kindDentist), ("gynaecologist", HealthWords.kindGyn), ("psychotherapist", HealthWords.kindPsy),
        ("cardiologist", HealthWords.kindCardio), ("orthopaedist", HealthWords.kindOrtho), ("ent_doctor", HealthWords.kindEnt),
        ("paediatrician", HealthWords.kindPaed), ("other", HealthWords.kindOther),
    ]

    init(region: String, initialKind: String, initialInsurance: String, onFind: @escaping (DoctorDesk.Spec) -> Void) {
        self.region = region; self.initialKind = initialKind; self.initialInsurance = initialInsurance; self.onFind = onFind
        let mapped = initialKind.isEmpty ? "gp" : HealthWords.referralKindKey(initialKind)
        _kind = State(initialValue: mapped)
        _custom = State(initialValue: mapped == "other" ? initialKind : "")
        let appLang = "English"
        let regLang = region.uppercased() == "DE" ? "German" : "English"
        let def = Array(Set([appLang, regLang])).sorted()
        _langs = State(initialValue: def)
        _selectedLangs = State(initialValue: def)
        _insurance = State(initialValue: initialInsurance.isEmpty ? (region.uppercased() == "DE" ? "public" : "nhs") : initialInsurance)
    }

    private var kindLabel: String { Self.kinds.first { $0.0 == kind }?.1 ?? HealthWords.kindOther }
    private var insChoices: [(String, String)] {
        if region.uppercased() == "DE" { return [("public", HealthWords.insPublic), ("private", HealthWords.insPrivate), ("self_pay", HealthWords.insSelf)] }
        if ["GB", "UK"].contains(region.uppercased()) { return [("nhs", HealthWords.insNHS), ("private", HealthWords.insPrivate)] }
        return []
    }
    private var hasHere: Bool { app.position.allowed() }
    private var canGo: Bool { (kind != "other" || !custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) && (whereMode == "here" || !town.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) }
    private var buttons: some View {
        Button(HealthWords.findDoctors) {
            let spec = DoctorDesk.Spec(
                kind: kind, custom: kind == "other" ? custom.trimmingCharacters(in: .whitespacesAndNewlines) : "",
                town: whereMode == "town" ? town.trimmingCharacters(in: .whitespacesAndNewlines) : "",
                region: region, insurance: insurance, languages: selectedLangs,
                depth: depth == "quick" ? 3 : depth == "deep" ? 10 : 6,
                language: app.settings.spoken, nearHere: whereMode == "here"
            )
            onFind(spec)
            dismiss()
        }.buttonStyle(MainButton()).disabled(!canGo)
    }
    private var fields: some View {
        VStack(alignment: .leading, spacing: 14) {
            Stencil(HealthWords.whatKind, Ink.soft)
            Menu {
                ForEach(Array(Self.kinds.enumerated()), id: \.offset) { _, pair in Button(pair.1) { kind = pair.0 } }
            } label: {
                HStack { Text(kindLabel).voice(.body); Spacer(); Image(systemName: "chevron.down") }
                    .padding(12).frame(minHeight: 50).card(Ink.edge)
            }.accessibilityLabel("\(HealthWords.whatKind) \(kindLabel)")
            if kind == "other" {
                TextField(HealthWords.kindOther, text: $custom, prompt: Text("Like: Dermatologe").foregroundStyle(Ink.faint)).voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.kindOther)
            }
            if hasHere {
                Stencil(HealthWords.whereQ, Ink.soft)
                Wrap(gap: 8) {
                    Chip(text: HealthWords.nearHere, on: whereMode == "here", action: { whereMode = "here" })
                    Chip(text: HealthWords.townHint, on: whereMode == "town", action: { whereMode = "town" })
                }
                if whereMode == "town" {
                    TextField(HealthWords.townHint, text: $town, prompt: Text("Like: Köln").foregroundStyle(Ink.faint)).voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.townHint)
                }
            } else {
                Stencil(HealthWords.townHint, Ink.soft)
                TextField(HealthWords.townHint, text: $town, prompt: Text("Like: Köln").foregroundStyle(Ink.faint)).voice(.body).padding(12).card(Ink.edge).accessibilityLabel(HealthWords.townHint)
            }
            if !insChoices.isEmpty {
                Stencil(HealthWords.insuranceQ, Ink.soft)
                Wrap(gap: 8) {
                    ForEach(Array(insChoices.enumerated()), id: \.offset) { _, pair in Chip(text: pair.1, on: insurance == pair.0, action: { insurance = pair.0 }) }
                }
            }
            Stencil(HealthWords.languagesQ, Ink.soft)
            Wrap(gap: 8) {
                ForEach(langs, id: \.self) { l in
                    Chip(text: l, on: selectedLangs.contains(l), action: {
                        if selectedLangs.contains(l) { selectedLangs.removeAll { $0 == l } } else { selectedLangs.append(l) }
                    })
                }
            }
            Text(HealthWords.languagesHint).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Stencil(HealthWords.howMany, Ink.soft)
            Wrap(gap: 8) {
                Chip(text: HealthWords.quick, on: depth == "quick", action: { depth = "quick" })
                Chip(text: HealthWords.normal, on: depth == "normal", action: { depth = "normal" })
                Chip(text: HealthWords.deep, on: depth == "deep", action: { depth = "deep" })
            }
            if type.isAccessibilitySize { buttons }
        }.padding(20).frame(maxWidth: .infinity, alignment: .leading).id("end")
    }

    var body: some View {
        NavigationStack {
            ScrollView { fields }
            #if DEBUG
                .seedScroll()
            #endif
                .grounded().navigationTitle(HealthWords.findADoctor).toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if !type.isAccessibilitySize { buttons.padding(.horizontal, 20).padding(.vertical, 12).background(Ink.ground).overlay(alignment: .top) { Rule() } }
                }
        }
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.large])
    }
}
