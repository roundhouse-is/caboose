import SwiftUI

/// The Check these part of a health folder page, hidden when empty.
struct HealthCheckPart: View {
    let folder: Folder
    let state: FolderState
    let onKeep: (FolderEntry) -> Void
    let onNotRight: (FolderEntry) -> Void
    let onOpenPaper: (FolderMail) -> Void

    private var waiting: [FolderEntry] {
        state.given.filter {
            !$0.gone && ($0.kind == .medicine || $0.kind == .diagnosis) && $0.doubt == .awaits && !$0.confirmed
        }
    }

    var body: some View {
        if !waiting.isEmpty {
            Stencil(HealthWords.checkTheseTitle)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 24)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)

            Text(HealthWords.checkTheseIntro)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.bottom, 4)
                .plainRow()
                .listRowSeparator(.hidden)

            ForEach(waiting) { entry in
                checkRow(entry)
                    .plainRow()
            }
        }
    }

    private func rowTitle(_ e: FolderEntry) -> String {
        if e.kind == .medicine {
            let matchesKept = state.medicines.contains {
                $0.id != e.id && $0.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == e.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            }
            if matchesKept {
                return HealthWords.againFrom(e.value, HealthRead.shortDate(Day(e.at, .current)))
            }
            let info = HealthOrders.parseInfo(e)
            let name = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
            if info.asNeeded { return "\(name), \(HealthWords.asNeeded.lowercased())" }
            if let pd = info.perDay {
                let pdText = pd == floor(pd) ? "\(Int(pd))" : "\(pd)"
                return "\(name), \(pdText) a day"
            }
            return name
        } else {
            let info = HealthRead.parseInfo(e)
            let cert = HealthRead.certaintyText(info.certainty)
            return [e.value, info.code, cert].filter { !$0.isEmpty }.joined(separator: ", ")
        }
    }

    private func checkRow(_ e: FolderEntry) -> some View {
        let paper = state.mail(e)
        return VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                Text(rowTitle(e)).voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                if e.kind == .diagnosis, !e.words.isBlank {
                    Text(HealthWords.translationPrefix(e.words)).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let paper {
                    Text(FolderWords.subject(paper)).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .multilineTextAlignment(.leading)
            Wrap(gap: 10) {
                Button(HealthWords.keep) { onKeep(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.keep): \(e.value)")
                Button(HealthWords.notRight) { onNotRight(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.notRight): \(e.value)")
                if let paper {
                    Button(HealthWords.openItsPaper) { onOpenPaper(paper) }
                        .buttonStyle(WordButton(color: Ink.text))
                        .accessibilityLabel("\(HealthWords.openItsPaper): \(e.value)")
                }
            }
        }
        .padding(.vertical, 8)
        .padding(.trailing, 8)
    }
}

/// The Medicines part of a health folder page.
struct HealthMedicinesPart: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    /// The medicine the Your turn card above already acts on; its row has no buttons of its own.
    var cardMedicine: FolderEntry.ID? = nil
    let onAdd: () -> Void
    let onEdit: (FolderEntry) -> Void
    let onOrder: (FolderEntry) -> Void
    let onOrdered: (FolderEntry) -> Void
    let onCollected: (FolderEntry) -> Void
    let onPractice: () -> Void
    let onLink: (FolderEntry) -> Void

    @Environment(AppModel.self) private var app
    @ScaledMetric(relativeTo: .body) private var body17: CGFloat = 17
    @State private var redeemNote = ""

    var body: some View {
        let closed = HealthOrders.closed(state.given), trips = app.folders.work.away(folder, state)
        let rows = HealthOrders.sorted(state.medicines, region: region, closed: closed, trips: trips)
        Stencil(HealthWords.medicinesTitle)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow()
            .listRowSeparator(.hidden)

        if rows.isEmpty {
            Text(HealthWords.medicinesEmpty)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.vertical, 8)
                .plainRow()
                .listRowSeparator(.hidden)
        } else {
            ForEach(rows) { entry in
                medicineRow(entry, trips)
                    .plainRow()
            }
        }

        if open {
            ButtonPairView {
                Button(HealthWords.addMedicine, action: onAdd).buttonStyle(OutlineButton(fill: true))
                if HealthOrders.practice(in: state.given) == nil {
                    Button(HealthWords.addYourPractice, action: onPractice).buttonStyle(OutlineButton(fill: true))
                }
            }
            .padding(.top, 8)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
        }
    }

    private func medicineRow(_ e: FolderEntry, _ trips: [HealthOrders.Away]) -> some View {
        let closed = HealthOrders.closed(state.given)
        let info = HealthOrders.parseInfo(e)
        let plan = HealthOrders.plan(name: e.value, info: info, region: region, closed: closed, trips: trips)
        let title = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
        let subtitle = HealthOrders.rowSubtitle(info: info, plan: plan, region: region, closed: closed)
        let spoken = HealthOrders.spokenRow(name: e.value, strength: e.words, info: info, plan: plan, region: region)
        let past = plan.turnDue.map { $0 < Day(.now, .current) } ?? false

        return VStack(alignment: .leading, spacing: 8) {
            Button { if open { onEdit(e) } } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    if past, let splitIdx = ["Order by", "Pick up by", "Collect by"].compactMap({ subtitle.range(of: $0)?.lowerBound }).min() {
                        let before = String(subtitle[..<splitIdx])
                        let due = String(subtitle[splitIdx...])
                        (Text(before).foregroundStyle(Ink.soft) + Text(due).font(Voice.strong.font(body17)).foregroundStyle(Ink.redText))
                            .voice(.body)
                            .fixedSize(horizontal: false, vertical: true)
                    } else {
                        Text(subtitle).voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if info.stage != "collect" || region.uppercased() != "DE", let line = plan.line {
                        Text(line).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if let linkText = linkedText(info) {
                        Text(linkText).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityLabel(spoken)

            if open, linkedText(info) == nil, !state.diagnoses.isEmpty {
                Button(HealthWords.linkIt) { onLink(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.linkIt): \(e.value)")
            }

            if open, plan.turnDue != nil, e.id != cardMedicine {
                if info.stage == "collect" {
                    if region.uppercased() == "DE" {
                        let choice = HealthRedeem.ios(saved: app.settings.rxRedeem)
                        VStack(alignment: .leading, spacing: 8) {
                            if !choice.line.isEmpty {
                                Text(choice.line).voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            if !redeemNote.isEmpty {
                                Text(redeemNote).voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            switch choice.state {
                            case .ask:
                                ButtonPairView {
                                    Button(HealthWords.withMyCard) {
                                        app.settings.rxRedeem = "card"
                                        redeemNote = ""
                                    }
                                    .buttonStyle(OutlineButton(fill: true))
                                    Button(HealthWords.inApp) {
                                        UIApplication.shared.open(HealthRedeem.gematikURL, options: [.universalLinksOnly: true]) { ok in
                                            Task { @MainActor in
                                                if ok {
                                                    app.settings.rxRedeem = "app"
                                                    redeemNote = ""
                                                } else {
                                                    app.settings.rxRedeem = "card"
                                                    redeemNote = HealthWords.noERezeptAppIOS
                                                }
                                            }
                                        }
                                    }
                                    .buttonStyle(OutlineButton(fill: true))
                                }
                            case .app:
                                Button(HealthWords.openERezeptApp) {
                                    UIApplication.shared.open(HealthRedeem.gematikURL, options: [.universalLinksOnly: true]) { ok in
                                        if !ok {
                                            Task { @MainActor in
                                                app.settings.rxRedeem = "card"
                                                redeemNote = HealthWords.noERezeptAppIOS
                                            }
                                        }
                                    }
                                }
                                .buttonStyle(OutlineButton())
                            case .card:
                                EmptyView()
                            }
                            Button(HealthWords.collected) { onCollected(e) }
                                .buttonStyle(OutlineButton())
                                .accessibilityLabel("\(HealthWords.collected) \(e.value)")
                        }
                        .fixedSize(horizontal: false, vertical: true)
                    } else {
                        Button(HealthWords.collected) { onCollected(e) }
                            .buttonStyle(OutlineButton())
                            .accessibilityLabel("\(HealthWords.collected) \(e.value)")
                    }
                } else {
                    Pair {
                        Button(HealthWords.orderNow) { onOrder(e) }
                            .buttonStyle(MainButton())
                            .accessibilityLabel("\(HealthWords.orderNow): \(e.value)")
                        Button(HealthWords.iOrdered) { onOrdered(e) }
                            .buttonStyle(OutlineButton())
                            .accessibilityLabel("\(HealthWords.iOrdered): \(e.value)")
                    }
                }
            }
        }
        .padding(.vertical, 6)
        .padding(.trailing, 8)
    }

    private func linkedText(_ info: MedicineInfo) -> String? {
        guard let link = info.links.first,
              let diag = state.diagnoses.first(where: { $0.id == link.diagnosis }) else { return nil }
        return HealthWords.forConditionLine(diag.value, HealthRead.linkLine(by: link.by, date: link.day))
    }
}

/// The Diagnoses part of a health folder page.
struct HealthDiagnosesPart: View {
    let state: FolderState
    let onTap: (HealthRead.DiagnosisRow) -> Void

    var body: some View {
        let rows = HealthRead.diagnosisRows(state.diagnoses)
        Stencil(HealthWords.diagnosesTitle)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 24)
            .accessibilityAddTraits(.isHeader)
            .plainRow()
            .listRowSeparator(.hidden)
            .id(HealthWords.diagnosesTitle)

        if rows.isEmpty {
            Text(HealthWords.diagnosesEmpty)
                .voice(.body, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.vertical, 8)
                .plainRow()
                .listRowSeparator(.hidden)
        } else {
            ForEach(rows) { row in
                diagnosisRow(row)
                    .plainRow()
            }
        }
    }

    private func linkedMedicines(for row: HealthRead.DiagnosisRow) -> [String] {
        let ids = Set(row.entries.map(\.id))
        return state.medicines.filter { med in
            HealthOrders.parseInfo(med).links.contains { ids.contains($0.diagnosis) }
        }.map(\.value)
    }

    private func diagnosisRow(_ row: HealthRead.DiagnosisRow) -> some View {
        let meds = linkedMedicines(for: row)
        return Button { onTap(row) } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(row.words).voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                if !row.translation.isBlank {
                    Text(HealthWords.translationPrefix(row.translation)).voice(.body, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !row.status.isBlank {
                    Text(row.status).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let timeline = row.timeline {
                    Text(timeline).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if !meds.isEmpty {
                    Text("\(HealthWords.medicinesLabel): \(meds.joined(separator: ", "))").voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.vertical, 8)
            .padding(.trailing, 8)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}

/// Detail sheet for a diagnosis row: chronic toggle (only when not letter-marked), Open its paper, and optional Explain the letter.
struct DiagnosisDetailSheet: View {
    let row: HealthRead.DiagnosisRow
    let sourceMail: FolderMail?
    let linkedMedicines: [String]
    let open: Bool
    let onToggleChronic: () -> Void
    var onMoveToFindings: (() -> Void)? = nil
    let onOpenPaper: (FolderMail) -> Void
    let onExplain: ((FolderMail) -> Void)?

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetPage(title: row.words) {
            if !row.translation.isBlank {
                Text(HealthWords.translationPrefix(row.translation)).voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !row.code.isBlank {
                Text(row.code).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !row.status.isBlank {
                Text(row.status).voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let timeline = row.timeline {
                Text(timeline).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !linkedMedicines.isEmpty {
                Text("\(HealthWords.medicinesLabel): \(linkedMedicines.joined(separator: ", "))").voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if open, row.chronic != "letter" {
                Button(row.chronic == "person" ? HealthWords.notChronic : HealthWords.markAsChronic) {
                    onToggleChronic()
                    dismiss()
                }
                .buttonStyle(OutlineButton())
            }

            if open, let onMoveToFindings {
                Button(HealthWords.moveToFindings) {
                    dismiss()
                    onMoveToFindings()
                }
                .buttonStyle(OutlineButton())
            }

            if let sourceMail {
                Button(HealthWords.openItsPaper) {
                    dismiss()
                    onOpenPaper(sourceMail)
                }
                .buttonStyle(OutlineButton())

                if let onExplain {
                    Button(HealthWords.explainTheLetter) {
                        dismiss()
                        onExplain(sourceMail)
                    }
                    .buttonStyle(MainButton())
                }
            }
        }
    }
}

/// Single-choice sheet to link a medicine to a kept diagnosis.
struct LinkDiagnosisSheet: View {
    let medicine: FolderEntry
    let diagnoses: [FolderEntry]
    let onPick: (FolderEntry) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetPage(title: HealthWords.linkConditionTitle) {
            if diagnoses.isEmpty {
                Text(HealthWords.noLinkedDiagnoses).voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                ForEach(diagnoses) { diag in
                    Button {
                        onPick(diag)
                        dismiss()
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(diag.value).voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                            if !diag.words.isBlank {
                                Text(HealthWords.translationPrefix(diag.words)).voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .card(Ink.edge)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
        }
    }
}

/// Fixed outlined card under an Explain chat answer, never generated by the model.
struct ExplainCallCard: View {
    let ref: ExplainRef
    let region: String
    var showNumbers = true
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let rows = HealthWords.callCard(region: region)
        VStack(alignment: .leading, spacing: 12) {
            if showNumbers {
                Stencil(HealthWords.whomToCall, Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)

                VStack(alignment: .leading, spacing: 10) {
                    ForEach(rows, id: \.self) { row in
                        callRow(row)
                    }
                }

                Rule()
            }

            Text(HealthWords.explainNote)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            if ref.leads {
                Button(HealthWords.openPaper) {
                    // After a restore it can be unknown which paper it was, and then its folder opens.
                    router.path.append(ref.mail == 0 ? .folder(ref.folder) : .mail(FolderPlace(folder: ref.folder, mail: ref.mail)))
                }
                .buttonStyle(OutlineButton())
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    @ViewBuilder private func callRow(_ row: CallRow) -> some View {
        let layout = type.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
        layout {
            Text(row.label)
                .voice(.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            if let phone = row.phone {
                let url = URL(string: "tel:\(phone)")
                if let url, UIApplication.shared.canOpenURL(url) {
                    Button(HealthWords.callNumber(phone)) { openURL(url) }
                        .buttonStyle(OutlineButton())
                } else {
                    Text(phone)
                        .voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityLabel("\(row.label), \(phone)")
                }
            }
        }
    }
}

/// Top urgent strip rendered strictly from app code when model line 1 starts with "Urgent:".
struct UrgentCallStrip: View {
    let reason: String
    let region: String
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let callRows = HealthWords.callCard(region: region).filter { $0.phone != nil }
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(Ink.redText)
                    .accessibilityHidden(true)
                Stencil(HealthWords.explainUrgentTitle, Ink.redText)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
            }
            Text(reason)
                .voice(.body)
                .fixedSize(horizontal: false, vertical: true)
            if !callRows.isEmpty {
                let layout = type.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                    : AnyLayout(HStackLayout(spacing: 8))
                layout {
                    ForEach(callRows, id: \.self) { row in
                        if let phone = row.phone {
                            let url = URL(string: "tel:\(phone)")
                            if let url, UIApplication.shared.canOpenURL(url) {
                                Button(HealthWords.callNumber(phone)) { openURL(url) }
                                    .buttonStyle(MainButton())
                            } else {
                                Text("\(row.label): \(phone)")
                                    .voice(.strong, Ink.redText)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                    }
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.red, fill: Ink.redFill)
    }
}

/// Summary-first Explain this report v2 card (#543), anchored to the first assistant message of an Explain chat.
struct ExplainReportCard: View {
    let text: String
    let ref: ExplainRef
    let paperMeta: String
    let region: String
    var streaming = false
    var alreadySaved = false
    var onSaveToPaper: ((String) -> Void)? = nil

    @Environment(Router.self) private var router
    @State private var openSections: Set<String> = []
    @State private var showFull = false
    @State private var copiedSummary = false
    @State private var copiedQuestions = false
    @State private var saved = false

    private var parsed: ExplainParse.Parsed {
        ExplainParse.parse(text, streaming: streaming)
    }

    var body: some View {
        let p = parsed
        VStack(alignment: .leading, spacing: 12) {
            if let urgent = p.urgent {
                UrgentCallStrip(reason: urgent, region: region)
            }

            if p.structured {
                structuredCard(p)
            } else {
                fallbackCard(p)
            }

            if !streaming {
                ExplainCallCard(ref: ref, region: region, showNumbers: p.urgent == nil)
            }
        }
        .sheetUnderLock(isPresented: $showFull, covered: ref.leads) {
            ExplainFullSheet(
                parsed: p,
                paperMeta: paperMeta,
                ref: ref,
                onOpenPaper: openExactPaper
            )
        }
        .task(id: copiedSummary) {
            if copiedSummary, (try? await Task.sleep(for: .seconds(2))) != nil { copiedSummary = false }
        }
        .task(id: copiedQuestions) {
            if copiedQuestions, (try? await Task.sleep(for: .seconds(2))) != nil { copiedQuestions = false }
        }
    }

    private func openExactPaper() {
        router.path.append(ref.mail == 0 ? .folder(ref.folder) : .mail(FolderPlace(folder: ref.folder, mail: ref.mail)))
    }

    private func header(meta: String) -> some View {
        HStack(alignment: .center, spacing: 8) {
            Text(meta)
                .voice(.label, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            if ref.leads {
                Button(HealthWords.openPaper, action: openExactPaper)
                    .buttonStyle(OutlineButton(inline: true))
            }
        }
    }

    private func fallbackCard(_ p: ExplainParse.Parsed) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if !paperMeta.isEmpty || ref.leads {
                Wrap(gap: 8) {
                    if !paperMeta.isEmpty {
                        Text(paperMeta)
                            .voice(.label, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if ref.leads {
                        Button(HealthWords.openPaper, action: openExactPaper)
                            .buttonStyle(OutlineButton(inline: true))
                    }
                }
                Rule()
            }
            if !p.fallbackText.isEmpty {
                MarkdownView(text: p.fallbackText, written: streaming, ended: !streaming)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    private func structuredCard(_ p: ExplainParse.Parsed) -> some View {
        let disclosureSections = p.sections.filter { $0.key != "bottom_line" && $0.key != "at_a_glance" }
        return VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                header(meta: paperMeta)
                Rule()

                if let bottom = p.bottomLine {
                    Text(bottom.heading)
                        .voice(.strong)
                        .accessibilityAddTraits(.isHeader)
                    MarkdownView(text: bottom.body, written: streaming, ended: !streaming)
                }

                if let banner = p.checkBanner {
                    Button {
                        if ref.leads { openExactPaper() }
                    } label: {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: "exclamationmark.circle.fill")
                                .foregroundStyle(Ink.amberText)
                                .accessibilityHidden(true)
                            Text(banner)
                                .voice(.smallStrong, Ink.amberText)
                                .multilineTextAlignment(.leading)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .padding(10)
                        .frame(minHeight: 44, alignment: .leading)
                        .background(Ink.amberFill, in: .rect(cornerRadius: 10))
                        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.amber, lineWidth: 1.5) }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .disabled(!ref.leads)
                }

                if let glance = p.atAGlance {
                    Stencil(glance.heading, Ink.soft)
                        .accessibilityAddTraits(.isHeader)
                        .padding(.top, 2)
                    MarkdownView(text: glance.body, written: streaming, ended: !streaming)
                }

                if streaming && disclosureSections.isEmpty {
                    Text(HealthWords.explainAddingSections)
                        .voice(.small, Ink.faint)
                }
            }
            .padding(14)

            ForEach(disclosureSections) { section in
                Rule()
                disclosureRow(section, parsed: p)
            }

            if !streaming {
                Rule()
                Wrap(gap: 8) {
                    Button(copiedSummary ? HealthWords.copied : HealthWords.explainCopySummary) {
                        UIPasteboard.general.string = p.plainSummary
                        copiedSummary = true
                        AccessibilityNotification.Announcement(HealthWords.copied).post()
                    }
                    .buttonStyle(OutlineButton(inline: true))

                    Button(HealthWords.explainOpenFull) {
                        showFull = true
                    }
                    .buttonStyle(OutlineButton(inline: true))

                    if ref.leads, ref.mail != 0, let onSaveToPaper {
                        let isSaved = saved || alreadySaved
                        Button(isSaved ? HealthWords.explainSavedToPaper : HealthWords.explainSaveToPaper) {
                            onSaveToPaper(p.plainSummary)
                            saved = true
                            AccessibilityNotification.Announcement(HealthWords.explainSavedToPaper).post()
                        }
                        .buttonStyle(OutlineButton(inline: true))
                        .disabled(isSaved)
                    }
                }
                .padding(14)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }

    private func disclosureRow(_ section: ExplainParse.Section, parsed p: ExplainParse.Parsed) -> some View {
        let isOpen = openSections.contains(section.key)
        let titleText = section.count > 0 ? "\(section.heading) (\(section.count))" : section.heading
        return VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .center, spacing: 4) {
                Button {
                    if isOpen { openSections.remove(section.key) } else { openSections.insert(section.key) }
                } label: {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "chevron.right")
                            .font(.caption.bold())
                            .foregroundStyle(Ink.soft)
                            .rotationEffect(.degrees(isOpen ? 90 : 0))
                            .padding(.top, 5)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(titleText)
                                .voice(.smallStrong)
                                .fixedSize(horizontal: false, vertical: true)
                            if !isOpen && !section.preview.isEmpty {
                                Text(section.preview)
                                    .voice(.small, Ink.soft)
                                    .lineLimit(1)
                            }
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.vertical, 10)
                    .padding(.leading, 14)
                    .padding(.trailing, section.key == "questions" ? 4 : 14)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityValue(isOpen ? "Expanded" : "Collapsed")

                if section.key == "questions", !p.questionsText.isEmpty {
                    Button(copiedQuestions ? HealthWords.copied : HealthWords.explainCopyQuestions) {
                        UIPasteboard.general.string = p.questionsText
                        copiedQuestions = true
                        AccessibilityNotification.Announcement(HealthWords.copied).post()
                    }
                    .buttonStyle(WordButton(color: Ink.text))
                    .padding(.trailing, 8)
                }
            }

            if isOpen {
                MarkdownView(text: section.body, written: streaming, ended: !streaming)
                    .padding(.leading, 34)
                    .padding(.trailing, 14)
                    .padding(.bottom, 12)
            }
        }
    }
}

/// Full expanded reading view for an Explain this report answer (#543).
struct ExplainFullSheet: View {
    let parsed: ExplainParse.Parsed
    let paperMeta: String
    let ref: ExplainRef
    let onOpenPaper: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var copied = false

    private var fullText: String {
        if !parsed.structured { return parsed.fallbackText }
        return parsed.sections.map { "## \($0.heading)\n\($0.body)" }.joined(separator: "\n\n")
    }

    var body: some View {
        SheetPage(title: HealthWords.explainFullTitle) {
            if !paperMeta.isEmpty {
                Text(paperMeta).voice(.label, Ink.soft)
            }
            if parsed.structured {
                ForEach(parsed.sections) { section in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(section.heading)
                            .voice(.strong)
                            .accessibilityAddTraits(.isHeader)
                        MarkdownView(text: section.body)
                            .textSelection(.enabled)
                    }
                }
            } else {
                MarkdownView(text: parsed.fallbackText)
                    .textSelection(.enabled)
            }
            Wrap(gap: 8) {
                Button(copied ? HealthWords.copied : HealthWords.explainCopyAll) {
                    UIPasteboard.general.string = fullText
                    copied = true
                    AccessibilityNotification.Announcement(HealthWords.copied).post()
                }
                .buttonStyle(OutlineButton(inline: true))
                if ref.leads {
                    Button(HealthWords.openPaper) {
                        dismiss()
                        onOpenPaper()
                    }
                    .buttonStyle(OutlineButton(inline: true))
                }
            }
        }
        .task(id: copied) {
            if copied, (try? await Task.sleep(for: .seconds(2))) != nil { copied = false }
        }
    }
}

/// The add/edit sheet for a health medicine.
struct MedicineEditSheet: View {
    let existing: FolderEntry?
    let sourceMail: FolderMail?
    let linkedLabel: String?
    let practiceInfo: PracticeInfo
    let onLink: (() -> Void)?
    let onOpenPaper: ((FolderMail) -> Void)?
    let onDelete: (() -> Void)?
    let onSave: (_ name: String, _ strength: String, _ info: MedicineInfo) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var strength: String
    @State private var perDay: String
    @State private var course: String
    @State private var durationDays: String
    @State private var hasEndDate: Bool
    @State private var endDate: Date
    @State private var pack: String
    @State private var began: Date
    @State private var needs: String
    @State private var leftToday: String
    @State private var way: String
    @State private var pickingWay = false
    @State private var pickingRedeem = false

    private static let calendar = Calendar(identifier: .gregorian)

    init(
        existing: FolderEntry?,
        sourceMail: FolderMail? = nil,
        linkedLabel: String? = nil,
        practiceInfo: PracticeInfo = PracticeInfo(),
        onLink: (() -> Void)? = nil,
        onOpenPaper: ((FolderMail) -> Void)? = nil,
        onDelete: (() -> Void)? = nil,
        onSave: @escaping (_ name: String, _ strength: String, _ info: MedicineInfo) -> Void
    ) {
        self.existing = existing
        self.sourceMail = sourceMail
        self.linkedLabel = linkedLabel
        self.practiceInfo = practiceInfo
        self.onLink = onLink
        self.onOpenPaper = onOpenPaper
        self.onDelete = onDelete
        self.onSave = onSave

        let info = existing.map(HealthOrders.parseInfo) ?? MedicineInfo()
        let eff = HealthOrders.effectiveCourse(info)
        let initialCourse = eff.isEmpty ? HealthOrders.courseOngoing : eff
        _name = State(initialValue: existing?.value ?? "")
        _strength = State(initialValue: existing?.words ?? "")
        _perDay = State(initialValue: info.perDay.map { $0 == floor($0) ? "\(Int($0))" : "\($0)" } ?? "")
        _course = State(initialValue: initialCourse)
        _durationDays = State(initialValue: info.durationDays.map(String.init) ?? "")
        let parsedEnd = Day(info.endDate)
        _hasEndDate = State(initialValue: parsedEnd != nil)
        let ed = parsedEnd ?? Day(.now, .current)
        _endDate = State(initialValue: Self.calendar.date(from: DateComponents(year: ed.year, month: ed.month, day: ed.day, hour: 12)) ?? .now)
        _pack = State(initialValue: info.pack.map(String.init) ?? "")
        let d = Day(info.began) ?? Day(.now, .current)
        _began = State(initialValue: Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now)
        _needs = State(initialValue: info.needs.map(String.init) ?? "")
        _leftToday = State(initialValue: info.left.map(String.init) ?? "")
        _way = State(initialValue: info.way)
    }

    private var canSave: Bool { !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private var sourceLine: String? {
        guard let existing, !existing.added, !existing.said else { return nil }
        return "From the letter of \(FolderWords.day(existing.at))"
    }

    var body: some View {
        SheetPage(title: existing == nil ? HealthWords.addMedicine : (existing!.value.isBlank ? HealthWords.medicinesTitle : existing!.value)) {
            if let sourceLine {
                VStack(alignment: .leading, spacing: 4) {
                    Text(sourceLine).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    if let sourceMail, let onOpenPaper {
                        Button(HealthWords.openItsPaper) { dismiss(); onOpenPaper(sourceMail) }
                            .buttonStyle(WordButton(color: Ink.text))
                    }
                }
            }

            field(HealthWords.fieldName, "Ramipril", $name)
            field(HealthWords.fieldStrength, HealthWords.hintStrength, $strength)

            Stencil(HealthWords.courseLabel, Ink.soft)
            Wrap(gap: 8) {
                Chip(text: HealthWords.ongoing, on: course == HealthOrders.courseOngoing) { course = HealthOrders.courseOngoing }
                Chip(text: HealthWords.shortCourse, on: course == HealthOrders.courseShortTerm) { course = HealthOrders.courseShortTerm }
                Chip(text: HealthWords.asNeeded, on: course == HealthOrders.courseAsNeeded) { course = HealthOrders.courseAsNeeded }
                Chip(text: HealthWords.courseNotConfirmed, on: course == HealthOrders.courseUnknown) { course = HealthOrders.courseUnknown }
            }

            if course != HealthOrders.courseAsNeeded {
                field(HealthWords.fieldPerDay, HealthWords.hintPerDay, $perDay)
                    .keyboardType(.decimalPad)
            }

            if course == HealthOrders.courseShortTerm {
                field(HealthWords.durationDaysLabel, "Like: 7", $durationDays)
                    .keyboardType(.numberPad)
                Toggle(isOn: $hasEndDate) {
                    Text(HealthWords.hasEndDate).voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .tint(Ink.green)
                .frame(minHeight: 48)
                if hasEndDate {
                    DatePicker(HealthWords.endDateLabel, selection: $endDate, displayedComponents: .date).datePickerStyle(.row)
                        .tint(Ink.redText)
                        .frame(minHeight: 48)
                }
            }

            if course == HealthOrders.courseOngoing {
                field(HealthWords.fieldPack, HealthWords.hintPack, $pack)
                    .keyboardType(.numberPad)
                DatePicker(HealthWords.fieldBegan, selection: $began, displayedComponents: .date).datePickerStyle(.row)
                    .tint(Ink.redText)
                    .frame(minHeight: 48)
                field(HealthWords.fieldNeeds, HealthWords.hintNeeds, $needs)
                    .keyboardType(.numberPad)

                let shownWay = HealthOrders.effectiveWay(medicineWay: way, practice: practiceInfo)
                Button(HealthWords.howYouOrder(HealthWords.wayLabel(shownWay))) { pickingWay = true }
                    .buttonStyle(OutlineButton())
                    .choices($pickingWay, HealthWords.howYouOrder) {
                        let codes = ["phone", "form", "app"] + (practiceInfo.mail.isEmpty ? [] : ["mail"]) + ["in_person"]
                        return codes.map { code in
                            Choice(label: HealthWords.wayLabel(code)) { way = code }
                        }
                    }
                if HealthRegion.current.uppercased() == "DE" {
                    Button(HealthWords.howYouRedeem(HealthRedeem.choiceLabel(saved: app.settings.rxRedeem))) { pickingRedeem = true }
                        .buttonStyle(OutlineButton())
                        .choices($pickingRedeem, HealthWords.howYouRedeem) {
                            [
                                Choice(label: HealthWords.withYourCard) { app.settings.rxRedeem = "card" },
                                Choice(label: HealthWords.inApp) { app.settings.rxRedeem = "app" },
                            ]
                        }
                }

                if existing != nil {
                    field(HealthWords.fieldPillCount, HealthWords.hintPillCount, $leftToday)
                        .keyboardType(.numberPad)
                }
            }

            if existing != nil {
                VStack(alignment: .leading, spacing: 8) {
                    if let linkedLabel {
                        Text(linkedLabel).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if let onLink {
                        Button(HealthWords.linkIt) { dismiss(); onLink() }
                            .buttonStyle(OutlineButton())
                    }
                }
            }

            if let onDelete, existing != nil {
                Button(HealthWords.takeItOut) { dismiss(); onDelete() }
                    .buttonStyle(OutlineButton())
                    .padding(.top, 4)
            }

            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(existing == nil ? HealthWords.save : HealthWords.saveChanges) { saveAndClose() }.buttonStyle(MainButton()).disabled(!canSave)
            }
            .padding(.top, 4)
        }
    }

    private func field(_ title: String, _ hint: String, _ value: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).voice(.smallStrong)
                .fixedSize(horizontal: false, vertical: true)
            TextField(title, text: value, prompt: Text(hint).foregroundStyle(Ink.faint))
                .voice(.body)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .card(Ink.edge)
                .accessibilityLabel(title)
        }
    }

    private func saveAndClose() {
        var info = existing.map(HealthOrders.parseInfo) ?? MedicineInfo()
        let isOngoing = course == HealthOrders.courseOngoing
        let isShort = course == HealthOrders.courseShortTerm
        let isAsNeeded = course == HealthOrders.courseAsNeeded
        info.course = course
        info.asNeeded = isAsNeeded
        let normalizedPerDay = perDay.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
        info.perDay = isAsNeeded ? nil : Double(normalizedPerDay).flatMap { $0 > 0 ? $0 : nil }
        if isShort {
            info.durationDays = Int(durationDays.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0 > 0 ? $0 : nil }
            info.endDate = hasEndDate ? Day(endDate, .current).iso : ""
        } else {
            info.durationDays = nil
            info.endDate = ""
        }
        if isOngoing {
            info.pack = Int(pack.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0 > 0 ? $0 : nil }
            info.began = Day(began, .current).iso
            let needsTrim = needs.trimmingCharacters(in: .whitespacesAndNewlines)
            info.needs = needsTrim.isEmpty ? nil : Int(needsTrim).flatMap { $0 >= 0 ? $0 : nil }
            info.way = way
            let leftTrim = leftToday.trimmingCharacters(in: .whitespacesAndNewlines)
            if let leftVal = Int(leftTrim), leftVal >= 0 {
                if info.left != leftVal || info.counted.isEmpty {
                    info.left = leftVal
                    info.counted = Day(.now, .current).iso
                }
            } else if leftTrim.isEmpty {
                info.left = nil
                info.counted = ""
            }
        } else {
            info.pack = nil
            info.needs = nil
            info.left = nil
            info.counted = ""
        }
        onSave(
            name.trimmingCharacters(in: .whitespacesAndNewlines),
            strength.trimmingCharacters(in: .whitespacesAndNewlines),
            info
        )
        dismiss()
    }
}

/// The practice part between Medicines and Diagnoses, hidden when no practice is kept.
struct HealthPracticePart: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let onChangePage: () -> Void
    let onNotRight: (FolderEntry) -> Void
    let onRemind: (FolderEntry) -> Void

    @Environment(\.openURL) private var openURL
    @State private var pastOpen = false

    private var practice: FolderEntry? {
        state.given.first { $0.kind == .person && $0.label == "practice" && !$0.gone }
    }

    private func failDayText(_ ms: Int64) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE d MMM"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    private func timeText(_ ms: Int64) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    var body: some View {
        // Your doctors names the practice; this part says only what its page says.
        if let practice, case let info = HealthOrders.parsePractice(practice), case let today = Day(.now, .current),
           case let current = HealthPage.currentNotices(state.given, today: today), case let past = HealthPage.pastNotices(state.given, today: today),
           info.checked > 0 || !info.fault.isEmpty || !current.isEmpty || !past.isEmpty {
            Stencil(HealthWords.practicePart)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 24)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)
            if info.fault == HealthPage.robots || !info.fault.isEmpty || info.checked > 0 {
            VStack(alignment: .leading, spacing: 4) {
                if info.fault == HealthPage.robots {
                    Text(HealthWords.robotsRefused).voice(.body, Ink.amberText)
                    if open { Button(HealthWords.changeThePage) { onChangePage() }.buttonStyle(OutlineButton()) }
                } else if !info.fault.isEmpty {
                    Text(HealthWords.pageFailLine(info.faultSince > 0 ? failDayText(info.faultSince) : ""))
                        .voice(.body, Ink.amberText)
                    if open { Button(HealthWords.changeThePage) { onChangePage() }.buttonStyle(WordButton(color: Ink.text)) }
                } else if info.checked > 0 {
                    Text(HealthWords.pageReadLine(timeText(info.checked))).voice(.small, Ink.soft)
                }
            }
            .padding(.vertical, 8)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
            }
            if info.fault != HealthPage.robots {
                ForEach(current) { e in
                    let n = HealthOrders.parseNotice(e)
                    let seen = dayMonth(n.seen)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(HealthPage.noticeTitle(e)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        Text(HealthWords.noticeSeen(seen)).voice(.small, Ink.soft)
                        if open {
                            Wrap(gap: 10) {
                                if n.kind == "offer" {
                                    Button(HealthWords.remindMe) { onRemind(e) }.buttonStyle(OutlineButton())
                                }
                                Button(HealthWords.notRight) { onNotRight(e) }.buttonStyle(OutlineButton())
                                if !info.page.isEmpty {
                                    Button(HealthWords.openThePage) {
                                        if let u = URL(string: info.page) { openURL(u) }
                                    }.buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                    .padding(.vertical, 8).padding(.trailing, 8)
                    .plainRow().listRowSeparator(.hidden)
                }
                if !past.isEmpty {
                    Button {
                        pastOpen.toggle()
                    } label: {
                        Text("\(HealthWords.past), \(past.count)").voice(.body).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .plainRow().listRowSeparator(.hidden)
                    if pastOpen {
                        ForEach(past) { e in
                            let n = HealthOrders.parseNotice(e)
                            let seen = dayMonth(n.seen)
                            VStack(alignment: .leading, spacing: 6) {
                                Text(HealthPage.noticeTitle(e)).voice(.strong)
                                Text(HealthWords.noticeSeen(seen)).voice(.small, Ink.soft)
                                if open {
                                    Wrap(gap: 10) {
                                        Button(HealthWords.notRight) { onNotRight(e) }.buttonStyle(OutlineButton())
                                        if !info.page.isEmpty {
                                            Button(HealthWords.openThePage) {
                                                if let u = URL(string: info.page) { openURL(u) }
                                            }.buttonStyle(OutlineButton())
                                        }
                                    }
                                }
                            }
                            .padding(.vertical, 6).padding(.trailing, 8)
                            .plainRow().listRowSeparator(.hidden)
                        }
                    }
                }
            }
        }
    }
}

private func dayMonth(_ iso: String) -> String {
    guard let d = Day(iso) else { return iso }
    let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "d MMM"
    return f.string(from: Moment(d, 0).date(.current))
}
/// A page by the practice's name and its title. The address is only behind Open, where the whole of it is asked about first.
private struct PageIdentity: View {
    let site: String, title: String, page: String
    @State private var asks = false
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if !site.isBlank { Text(site).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !title.isBlank { Text(title).voice(site.isBlank ? .strong : .body).fixedSize(horizontal: false, vertical: true) }
            Button(HealthWords.openThePage) { asks = true }
                .buttonStyle(WordButton(color: Ink.text))
        }
        .opens($asks, URL(string: page))
    }
}

/// The sheet to add, find or edit the person's practice, its page and its phone number.
struct PracticeEditSheet: View {
    let existingName: String
    let existingPhone: String
    let existingInfo: PracticeInfo
    let canSearch: Bool
    let onFind: (String, String?) async throws -> [HealthCheck.PracticeHit]
    let onPreview: (HealthCheck.PracticeHit) async throws -> HealthPage.Preview
    let onUsePage: (String, String, PracticeInfo, HealthCheck.PracticeHit, HealthPage.Preview) async -> Void
    let onSave: (String, PracticeInfo) -> Void
    let seededHits: [HealthCheck.PracticeHit]

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var phone: String
    @State private var address: String
    @State private var pageText: String
    @State private var info: PracticeInfo
    @State private var hits: [HealthCheck.PracticeHit]
    @State private var preview: HealthPage.Preview?
    @State private var anotherWay = false
    @State private var busy = false
    @State private var fault = ""

    init(
        existingName: String,
        existingPhone: String,
        existingInfo: PracticeInfo = PracticeInfo(),
        canSearch: Bool = true,
        seededHits: [HealthCheck.PracticeHit] = [],
        onFind: @escaping (String, String?) async throws -> [HealthCheck.PracticeHit],
        onPreview: @escaping (HealthCheck.PracticeHit) async throws -> HealthPage.Preview,
        onUsePage: @escaping (String, String, PracticeInfo, HealthCheck.PracticeHit, HealthPage.Preview) async -> Void,
        onSave: @escaping (String, PracticeInfo) -> Void
    ) {
        self.existingName = existingName
        self.existingPhone = existingPhone
        self.existingInfo = existingInfo
        self.canSearch = canSearch
        self.onFind = onFind
        self.onPreview = onPreview
        self.onUsePage = onUsePage
        self.onSave = onSave
        self.seededHits = seededHits
        _name = State(initialValue: existingName)
        _phone = State(initialValue: existingPhone.isEmpty ? existingInfo.phone : existingPhone)
        _address = State(initialValue: existingInfo.address)
        _pageText = State(initialValue: existingInfo.page)
        _info = State(initialValue: existingInfo)
        _hits = State(initialValue: seededHits)
    }

    private func runSearch() {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, !busy else { return }
        busy = true; fault = ""
        Task {
            do {
                let got = try await onFind(name.trimmingCharacters(in: .whitespacesAndNewlines), nil)
                await MainActor.run {
                    hits = got
                    if got.isEmpty { fault = HealthWords.noPractices }
                    busy = false
                }
            } catch {
                await MainActor.run { fault = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription; busy = false }
            }
        }
    }

    private func pick(_ hit: HealthCheck.PracticeHit) {
        guard !busy else { return }
        busy = true; fault = ""
        Task {
            do {
                let got = try await onPreview(hit)
                await MainActor.run { preview = got; anotherWay = false; hits = []; busy = false }
            } catch {
                await MainActor.run { fault = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription; busy = false }
            }
        }
    }

    private func confirmPage() {
        guard let pv = preview, !busy else { return }
        busy = true; fault = ""
        Task {
            let n = name.trimmingCharacters(in: .whitespacesAndNewlines), p = phone.trimmingCharacters(in: .whitespacesAndNewlines)
            await onUsePage(n, p, info, pv.hit, pv)
            await MainActor.run {
                info.page = pv.page; info.site = pv.hit.site; info.title = pv.title
                if info.minute == 0 { info.minute = HealthPage.minute(info) }
                preview = nil; busy = false
            }
        }
    }

    var body: some View {
        SheetPage(title: HealthWords.addYourPractice) {
            field(HealthWords.fieldPracticeName, "Praxis Beispiel", $name, label: HealthWords.fieldPracticeName)
            if canSearch {
                Button(HealthWords.findIt) { runSearch() }
                    .buttonStyle(OutlineButton())
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || busy)
            } else {
                field(HealthWords.itsPage, HealthWords.itsPageHint, $pageText, label: HealthWords.itsPage)
            }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
            if !hits.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(hits.enumerated()), id: \.offset) { i, h in
                        if i > 0 { Rule() }
                        Pair {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(h.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                                if !h.address.isEmpty { Text(h.address).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                            Button(HealthWords.thisOne) { pick(h) }
                                .buttonStyle(WordButton(color: Ink.text))
                                .accessibilityLabel("\(HealthWords.thisOne) \(h.name)")
                        }
                        .padding(14)
                    }
                }
                .card(Ink.edge)
                Button(HealthWords.noneOfThese) { hits = [] }.buttonStyle(OutlineButton())
            }
            if let pv = preview {
                VStack(alignment: .leading, spacing: 8) {
                    Stencil(HealthWords.wouldReadPage)
                    PageIdentity(site: pv.hit.name, title: pv.title, page: pv.page)
                    if !pv.wayQuote.isEmpty || !pv.ways.isEmpty {
                        Stencil(HealthWords.practicePageHow)
                        if !pv.wayQuote.isEmpty { Text(pv.wayQuote).voice(.body).fixedSize(horizontal: false, vertical: true) }
                        if !pv.ways.isEmpty { Text(pv.ways.map(HealthWords.wayLabel).joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        Button(HealthWords.anotherWay) { anotherWay.toggle() }
                            .buttonStyle(WordButton(color: Ink.text))
                        if anotherWay {
                            let codes = ["phone", "form", "app"] + (!pv.mail.isEmpty ? ["mail"] : []) + ["in_person"]
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(codes, id: \.self) { code in
                                    Button(HealthWords.wayLabel(code)) {
                                        preview?.ways = [code]
                                        anotherWay = false
                                    }
                                    .buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                    Pair {
                        Button(HealthWords.notThisPage) { preview = nil; anotherWay = false }.buttonStyle(OutlineButton())
                        Button(HealthWords.useThisPage) { confirmPage() }.buttonStyle(MainButton())
                    }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            } else if !info.page.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Stencil(HealthWords.wouldReadPage)
                    PageIdentity(site: name, title: info.title, page: info.page)
                    if !info.wayQuote.isEmpty || !info.ways.isEmpty {
                        Stencil(HealthWords.practicePageHow)
                        if !info.wayQuote.isEmpty { Text(info.wayQuote).voice(.body).fixedSize(horizontal: false, vertical: true) }
                        if !info.ways.isEmpty { Text(info.ways.map(HealthWords.wayLabel).joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        Button(HealthWords.anotherWay) { anotherWay.toggle() }
                            .buttonStyle(WordButton(color: Ink.text))
                        if anotherWay {
                            let codes = ["phone", "form", "app"] + (!info.mail.isEmpty ? ["mail"] : []) + ["in_person"]
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(codes, id: \.self) { code in
                                    Button(HealthWords.wayLabel(code)) {
                                        info.ways = [code]
                                        anotherWay = false
                                    }
                                    .buttonStyle(OutlineButton())
                                }
                            }
                        }
                    }
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
            }
            field(HealthWords.fieldPracticePhone, "0221 5550100", $phone, label: HealthWords.fieldPracticePhone, phone: true)
            if info.phoneFromPage { Text(HealthWords.fromItsWebPage).voice(.small, Ink.soft) }
            field(HealthWords.address, HealthWords.addressHint, $address, label: HealthWords.address)
            Pair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton())
                Button(HealthWords.save) {
                    var next = info
                    next.phone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
                    next.address = address.replacingOccurrences(of: "\n", with: ", ").trimmingCharacters(in: .whitespacesAndNewlines)
                    if !canSearch {
                        let raw = pageText.trimmingCharacters(in: .whitespacesAndNewlines)
                        let p = raw.isEmpty ? "" : (raw.hasPrefix("http://") || raw.hasPrefix("https://") ? raw : "https://\(raw)")
                        if p != info.page { next.site = ""; next.title = "" }
                        next.page = p
                    }
                    onSave(name.trimmingCharacters(in: .whitespacesAndNewlines), next)
                    dismiss()
                }
                .buttonStyle(MainButton())
                .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.top, 4)
        }
        .onChange(of: existingInfo) { _, new in
            info = new
            if phone.isEmpty { phone = new.phone }
            if !new.page.isEmpty { pageText = new.page }
        }
    }

    private func field(_ title: String, _ hint: String, _ text: Binding<String>, label: String, phone: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).voice(.smallStrong).fixedSize(horizontal: false, vertical: true)
            TextField(title, text: text, prompt: Text(hint).foregroundStyle(Ink.faint))
                .voice(.body)
                .keyboardType(phone ? .phonePad : .default)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(minHeight: 48)
                .card(Ink.edge)
                .accessibilityLabel(label)
        }
    }
}

/// The Order now sheet: drafted words to say/copy, the quarterly card line in Germany, and the practice's main action (phone, form, app, mail, or in person).
struct OrderNowSheet: View {
    let entry: FolderEntry
    let practiceName: String
    let practicePhone: String
    let practiceInfo: PracticeInfo
    let hasMailbox: Bool
    let region: String
    let orderedThisQuarter: Bool
    var patient = ""
    var initialDraftOpen = false
    let onOrdered: () -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var copied = false
    @State private var drafting = false
    @State private var busy = false
    @State private var statusLine = ""
    @State private var faultLine = ""

    private var effectivePractice: PracticeInfo {
        var p = practiceInfo
        if p.phone.isEmpty { p.phone = practicePhone }
        return p
    }

    private var telURL: URL? {
        let digits = effectivePractice.phone.filter { $0.isASCII && $0.isNumber || $0 == "+" }
        guard !digits.isEmpty else { return nil }
        return URL(string: "tel:\(digits)")
    }

    private var canDial: Bool {
        guard let telURL else { return false }
        #if targetEnvironment(simulator)
        return true
        #else
        return UIApplication.shared.canOpenURL(telURL)
        #endif
    }

    private var formURL: URL? {
        let raw = effectivePractice.form.isEmpty ? effectivePractice.page : effectivePractice.form
        return URL(string: raw.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    private var sender: Mailbox? { app.mail.all.first(where: { app.mail.works($0) }) }
    private var canSend: Bool {
        guard hasMailbox, let sender, sender.send else { return false }
        return Tools.named(MailTools.send).map { app.settings.level($0) != .off } ?? false
    }
    private var canDraft: Bool {
        guard hasMailbox, let sender, sender.read else { return false }
        return Tools.named(MailTools.draft).map { app.settings.level($0) != .off } ?? false
    }

    private func sendOrderMail(_ draft: HealthOrders.OrderMailDraft, saveOnly: Bool) {
        guard !busy, let sender else { return }
        busy = true; faultLine = ""
        Task {
            do {
                var fields: [JSON.Field] = [
                    .init("to", .string(draft.to)),
                    .init("subject", .string(draft.subject)),
                    .init("body", .string(draft.body)),
                    .init("account", .string(sender.address)),
                ]
                if saveOnly { fields.append(.init("mode", .string("drafts"))) }
                guard let args = Arguments(JSON.object(fields).encoded) else { throw ToolFault("That did not work.") }
                let settled = try app.mail.desk.settled(args, sends: !saveOnly)
                if saveOnly { _ = try await app.mail.desk.draft(settled.arguments) }
                else { _ = try await app.mail.desk.send(settled.arguments) }
                await MainActor.run {
                    statusLine = saveOnly ? HealthWords.draftSaved : HealthWords.mailSent
                    drafting = false
                    busy = false
                }
            } catch {
                await MainActor.run {
                    faultLine = app.told(error, "That did not work.")
                    busy = false
                }
            }
        }
    }

    var body: some View {
        let info = HealthOrders.parseInfo(entry)
        let way = HealthOrders.effectiveWay(medicineWay: info.way, practice: effectivePractice)
        let action = HealthOrders.orderMainAction(
            way: way,
            practice: effectivePractice,
            hasMailbox: hasMailbox,
            canDial: canDial,
            appInstalled: false,
            isAndroid: false
        )
        let orderWords = HealthOrders.words(
            region: region,
            name: entry.value,
            strength: entry.words,
            pack: info.pack,
            orderedThisQuarter: orderedThisQuarter
        )
        let joined = orderWords.lines.joined(separator: "\n\n")
        let draft = HealthOrders.mailDraft(to: effectivePractice.mail, lines: orderWords.lines)
        let orderButtons = VStack(spacing: 8) {
            ButtonPairView {
                Button(copied ? HealthWords.copied : HealthWords.copy) {
                    UIPasteboard.general.string = joined
                    copied = true
                    AccessibilityNotification.Announcement(HealthWords.copied).post()
                }
                .buttonStyle(OutlineButton(fill: true))
                if let mainLabel = action.button {
                    Button(mainLabel) {
                        switch action.way {
                        case "phone": if let telURL { openURL(telURL) }
                        case "form": if let formURL { openURL(formURL) }
                        case "mail": drafting = true
                        default: break
                        }
                    }
                    .buttonStyle(OutlineButton(fill: true))
                }
            }
            ButtonPairView {
                Button(HealthWords.cancel) { dismiss() }
                    .buttonStyle(OutlineButton(fill: true))
                Button(HealthWords.iOrdered) {
                    onOrdered()
                    dismiss()
                }
                .buttonStyle(MainButton())
            }
        }
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if drafting && action.way == "mail" {
                        VStack(alignment: .leading, spacing: 8) {
                            Stencil("Mail draft", Ink.soft)
                            Text("To: \(MailBuilder.shown(draft.to).replacingOccurrences(of: "@", with: "@\u{200B}"))").voice(.small).fixedSize(horizontal: false, vertical: true)
                            Text("Subject: \(draft.subject)").voice(.strong).fixedSize(horizontal: false, vertical: true)
                            Rule()
                            Text(draft.body).voice(.body).fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)

                        VStack(alignment: .leading, spacing: 8) {
                            Stencil(HealthWords.sendThisMail, Ink.amberText)
                            let who = practiceName.isEmpty ? draft.to : practiceName
                            let fromText = sender.map { "To \(who), from \($0.address.replacingOccurrences(of: "@", with: "@\u{200B}"))." } ?? "To \(who)."
                            Text(fromText).voice(.body).fixedSize(horizontal: false, vertical: true)
                            if !canSend {
                                Text(HealthWords.mailNoSender).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            }
                            if !faultLine.isEmpty {
                                Text(faultLine).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                            }
                            ButtonPairView {
                                Button(HealthWords.notNow) { drafting = false }
                                    .buttonStyle(OutlineButton(fill: true)).disabled(busy)
                                if canSend {
                                    Button(HealthWords.send) { sendOrderMail(draft, saveOnly: false) }
                                        .buttonStyle(MainButton()).disabled(busy)
                                } else if canDraft {
                                    Button(HealthWords.saveAsDraft) { sendOrderMail(draft, saveOnly: true) }
                                        .buttonStyle(MainButton()).disabled(busy)
                                }
                            }
                        }
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
                    } else {
                        if !patient.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            Text(HealthWords.sayWhoseRx)
                                .voice(.body)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        VStack(alignment: .leading, spacing: 8) {
                            if orderWords.lines.count == 2 {
                                Stencil(HealthWords.germanToSend, Ink.soft)
                                Text(orderWords.lines[0])
                                    .voice(.strong)
                                    .textSelection(.enabled)
                                    .fixedSize(horizontal: false, vertical: true)
                                Rule()
                                Stencil(HealthWords.englishForYou, Ink.soft)
                                Text(orderWords.lines[1])
                                    .voice(.body)
                                    .textSelection(.enabled)
                                    .fixedSize(horizontal: false, vertical: true)
                            } else {
                                Text(joined)
                                    .voice(.lead)
                                    .textSelection(.enabled)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .card(Ink.edge)
                        if let card = orderWords.card {
                            Text(card)
                                .voice(.body, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if action.way == "form", let formURL {
                            let label = (action.note ?? formURL.absoluteString).replacingOccurrences(of: "/", with: "/\u{200B}")
                            Button { openURL(formURL) } label: {
                                Text(label)
                                    .voice(.body, Ink.redText)
                                    .underline()
                                    .multilineTextAlignment(.leading)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                    .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        } else if action.way == "mail", !effectivePractice.mail.isEmpty {
                            let label = effectivePractice.mail.replacingOccurrences(of: "@", with: "@\u{200B}")
                            Button {
                                if hasMailbox { drafting = true }
                                else {
                                    UIPasteboard.general.string = effectivePractice.mail
                                    copied = true
                                    AccessibilityNotification.Announcement(HealthWords.copied).post()
                                }
                            } label: {
                                Text(label)
                                    .voice(.body, Ink.redText)
                                    .underline()
                                    .multilineTextAlignment(.leading)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                    .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        } else if action.way == "phone", !effectivePractice.phone.isEmpty {
                            Button {
                                if let telURL { openURL(telURL) }
                                else {
                                    UIPasteboard.general.string = effectivePractice.phone
                                    copied = true
                                    AccessibilityNotification.Announcement(HealthWords.copied).post()
                                }
                            } label: {
                                Text(effectivePractice.phone)
                                    .voice(.body, Ink.redText)
                                    .underline()
                                    .multilineTextAlignment(.leading)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                    .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        } else if let note = action.note {
                            Text(note)
                                .voice(.body, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if !statusLine.isEmpty {
                            Text(statusLine).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true)
                        }
                        if !faultLine.isEmpty {
                            Text(faultLine).voice(.small, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                        }
                        if type.isAccessibilitySize {
                            orderButtons.padding(.top, 8)
                        }
                    }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)
            .scrollDismissesKeyboard(.interactively).grounded()
            .navigationTitle(HealthWords.orderTitle(entry.value, patient: patient)).toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !drafting && !type.isAccessibilitySize {
                    orderButtons
                        .padding(.horizontal, 16).padding(.vertical, 12)
                        .background(Ink.ground).overlay(alignment: .top) { Rule() }
                }
            }
        }
        .onAppear {
            if initialDraftOpen && action.way == "mail" && hasMailbox { drafting = true }
        }
        .task(id: copied) {
            if copied, (try? await Task.sleep(for: .seconds(2))) != nil { copied = false }
        }
    }
}
