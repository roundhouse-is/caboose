import SwiftUI

/// Sub-destinations pushed from the calm health overview hub.
nonisolated enum HealthDest: Hashable, Identifiable, Sendable {
    case review
    case medicines
    case conditions
    case careTeam
    case documents
    case episode(Int)
    case pastEpisodes

    var id: Self { self }
}

/// Route payload for a pushed health sub-destination.
nonisolated struct HealthPlace: Hashable, Sendable {
    let folder: UUID
    let dest: HealthDest
}

/// Calm overview hub shown on a health folder's main page (#538, #539, #540).
struct HealthOverviewHub: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    let trips: [HealthOrders.Away]
    let onNavigate: (HealthDest) -> Void
    let onOrder: (FolderEntry) -> Void
    let onOrdered: (FolderEntry) -> Void
    let onCollected: (FolderEntry) -> Void
    let onMarkBooked: (FolderEntry) -> Void
    let onBook: (FolderEntry) -> Void
    let onArchiveEpisode: (Int) -> Void

    @State private var dismissedArchivePrompts: Set<Int> = []

    var body: some View {
        let told = folder.told
        let today = Day(.now, .current)
        let closed = HealthOrders.closed(state.given)
        let pending = HealthReview.counts(in: state)
        let actions = HealthHub.todayAndNext(
            state: state,
            told: told,
            region: region,
            closed: closed,
            trips: trips,
            today: today
        )
        let activeEpisodes = HealthHub.activeEpisodes(state: state, told: told)
        let pastEpisodes = HealthHub.pastEpisodes(state: state, told: told)
        let meds = HealthHub.groupedMedicines(
            state: state,
            told: told,
            region: region,
            closed: closed,
            trips: trips,
            today: today
        )
        let condCount = HealthHub.conditionsCount(state: state)
        let teamCount = HealthHub.careTeamCount(state: state)
        let docCount = HealthHub.documentsCount(state: state)

        if open, pending.items > 0 {
            Button { onNavigate(.review) } label: {
                HStack(spacing: 12) {
                    Lamp(color: Ink.amber)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(HealthWords.reviewFromPapers).voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                        Text(HealthWords.reviewBanner(items: pending.items, papers: pending.papers))
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right")
                        .font(.caption.bold())
                        .foregroundStyle(Ink.soft)
                        .accessibilityHidden(true)
                }
                .padding(14)
                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                .card(Ink.amber, fill: Ink.amberFill)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .padding(.top, 8)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
        }

        if !actions.isEmpty {
            let primaryActionId = open ? actions.first(where: { $0.due <= today })?.id : nil
            Stencil(HealthWords.todayAndNext)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 20)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)
                .id(FolderSpot.Part.next)

            VStack(alignment: .leading, spacing: 10) {
                ForEach(actions) { item in
                    actionCard(item, today: today, isPrimary: item.id == primaryActionId)
                }
            }
            .padding(.top, 4)
            .padding(.trailing, 8)
            .plainRow()
            .listRowSeparator(.hidden)
        }

        if let episode = activeEpisodes.first {
            Stencil(HealthWords.activeEpisode)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 20)
                .accessibilityAddTraits(.isHeader)
                .plainRow()
                .listRowSeparator(.hidden)

            activeEpisodeCard(episode, told: told, today: today)
                .padding(.top, 4)
                .padding(.trailing, 8)
                .plainRow()
                .listRowSeparator(.hidden)
        }

        VStack(alignment: .leading, spacing: 0) {
            GoRow(
                title: HealthWords.medicinesTitle,
                line: medicinesLine(meds)
            ) { onNavigate(.medicines) }
                .inPanel()
            Rule()
            GoRow(
                title: HealthWords.conditionsAndFindings,
                line: condCount == 0 ? HealthWords.conditionsEmpty : countLabel(condCount, singular: "item", plural: "items")
            ) { onNavigate(.conditions) }
                .inPanel()
            Rule()
            GoRow(
                title: HealthWords.careTeam,
                line: teamCount == 0 ? HealthWords.addYourPractice : countLabel(teamCount, singular: "contact", plural: "contacts")
            ) { onNavigate(.careTeam) }
                .inPanel()
            Rule()
            GoRow(
                title: HealthWords.documents,
                line: docCount == 0 ? HealthWords.overviewDocsEmpty : countLabel(docCount, singular: "document", plural: "documents")
            ) { onNavigate(.documents) }
                .inPanel()
            if !pastEpisodes.isEmpty {
                Rule()
                GoRow(
                    title: HealthWords.pastEpisodes,
                    line: countLabel(pastEpisodes.count, singular: "episode", plural: "episodes")
                ) { onNavigate(.pastEpisodes) }
                    .inPanel()
            }
        }
        .card()
        .padding(.top, 20)
        .padding(.trailing, 8)
        .plainRow()
        .listRowSeparator(.hidden)
    }

    private func countLabel(_ n: Int, singular: String, plural: String) -> String {
        n == 1 ? "1 \(singular)" : "\(n) \(plural)"
    }

    private func medicinesLine(_ meds: HealthHub.GroupedMedicines) -> String {
        if meds.activeCount == 0 && meds.pastCourses.isEmpty {
            return HealthWords.medicinesEmpty
        }
        var parts: [String] = []
        if meds.activeCount > 0 { parts.append(countLabel(meds.activeCount, singular: "active", plural: "active")) }
        if !meds.pastCourses.isEmpty { parts.append(HealthWords.finishedCount(meds.pastCourses.count)) }
        return parts.joined(separator: " \u{00B7} ")
    }

    @ViewBuilder private func actionCard(_ item: HealthHub.ActionItem, today: Day, isPrimary: Bool) -> some View {
        switch item {
        case .medicine(let entry, let plan, let due):
            let info = HealthOrders.parseInfo(entry)
            let isCollect = info.stage == "collect"
            let overdue = due < today
            let dueText = isCollect
                ? (region.uppercased() == "DE" ? HealthWords.pickUpByLine(HealthOrders.shortDay(due)) : HealthWords.collectByLine(HealthOrders.shortDay(due)))
                : HealthWords.orderByLine(HealthOrders.shortDay(due))
            VStack(alignment: .leading, spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(plan.turnTitle ?? entry.value).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(dueText)
                        .voice(.body, overdue ? Ink.redText : Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    if let line = plan.line {
                        Text(line).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                if open {
                    if isCollect {
                        if isPrimary {
                            Button(HealthWords.collected) { onCollected(entry) }
                                .buttonStyle(MainButton())
                                .accessibilityLabel("\(HealthWords.collected): \(entry.value)")
                        } else {
                            Button(HealthWords.collected) { onCollected(entry) }
                                .buttonStyle(OutlineButton())
                                .accessibilityLabel("\(HealthWords.collected): \(entry.value)")
                        }
                    } else {
                        ActionPair {
                            Button(HealthWords.iOrdered) { onOrdered(entry) }
                                .buttonStyle(OutlineButton(fill: true))
                                .accessibilityLabel("\(HealthWords.iOrdered): \(entry.value)")
                        } main: {
                            if isPrimary {
                                Button(HealthWords.orderNow) { onOrder(entry) }
                                    .buttonStyle(MainButton())
                                    .accessibilityLabel("\(HealthWords.orderNow): \(entry.value)")
                            } else {
                                Button(HealthWords.orderNow) { onOrder(entry) }
                                    .buttonStyle(OutlineButton(fill: true))
                                    .accessibilityLabel("\(HealthWords.orderNow): \(entry.value)")
                            }
                        }
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(overdue ? Ink.amber : Ink.edge, fill: overdue ? Ink.amberFill : Ink.surface)

        case .followUp(let entry, let due):
            let overdue = due < today
            VStack(alignment: .leading, spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    Stencil(HealthWords.followUp, Ink.soft)
                    Text(entry.words.isBlank ? entry.value : entry.words).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(HealthRead.shortDate(due))
                        .voice(.body, overdue ? Ink.redText : Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if open {
                    ActionPair {
                        Button(HealthWords.markBooked) { onMarkBooked(entry) }
                            .buttonStyle(OutlineButton(fill: true))
                    } main: {
                        Button(HealthWords.book) { onBook(entry) }
                            .buttonStyle(OutlineButton(fill: true))
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .card(Ink.edge)
        }
    }

    private func activeEpisodeCard(_ ep: HealthEpisodes.Episode, told: FolderTold, today: Day) -> some View {
        let promptArchive = open && !dismissedArchivePrompts.contains(ep.sourceId) && HealthHub.shouldPromptArchive(ep, told: told, today: today)
        let parts: [String] = [
            ep.medicines.isEmpty ? "" : countLabel(ep.medicines.count, singular: "medicine", plural: "medicines"),
            ep.careSteps.isEmpty ? "" : countLabel(ep.careSteps.count, singular: "step", plural: "steps"),
            (ep.diagnoses.count + ep.findings.count) == 0 ? "" : countLabel(ep.diagnoses.count + ep.findings.count, singular: "finding", plural: "findings"),
        ].filter { !$0.isEmpty }

        return VStack(alignment: .leading, spacing: 10) {
            Button { onNavigate(.episode(ep.sourceId)) } label: {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(HealthHub.episodeSummaryTitle(ep)).voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                        if !parts.isEmpty {
                            Text(parts.joined(separator: " \u{00B7} ")).voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right")
                        .font(.caption.bold())
                        .foregroundStyle(Ink.soft)
                        .accessibilityHidden(true)
                }
                .frame(minHeight: 44)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)

            if promptArchive {
                Rule()
                VStack(alignment: .leading, spacing: 8) {
                    Text(HealthWords.archivePrompt).voice(.smallStrong)
                    Text(HealthWords.archivePromptBody).voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    ActionPair {
                        Button(HealthWords.keepActive) { dismissedArchivePrompts.insert(ep.sourceId) }
                            .buttonStyle(OutlineButton(fill: true))
                    } main: {
                        Button(HealthWords.archiveEpisode) { onArchiveEpisode(ep.sourceId) }
                            .buttonStyle(OutlineButton(fill: true))
                    }
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }
}

/// Review from papers (#538): grouped by source paper, 44pt unchecked checkboxes, compact rows, single sticky primary CTA.
struct HealthReviewPage: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let canExplain: (FolderMail) -> Bool
    let onOpenPaper: (FolderMail) -> Void
    let onExplain: (FolderMail) -> Void
    let onAddSelected: ([Int]) -> Void
    let onSkip: ([Int]) -> Void
    let onEditMedicine: (FolderEntry) -> Void
    let onChangeCategory: (FolderEntry, FolderEntry.Kind) -> Void
    let undoBar: AnyView?

    @Environment(\.dynamicTypeSize) private var type
    @State private var selected: Set<Int> = []
    @State private var expandedExcerpts: Set<Int> = []
    @State private var menuEntry: FolderEntry?
    @State private var showMenu = false

    private var groups: [HealthReview.PaperGroup] {
        HealthReview.groups(state: state, zone: state.zone)
    }

    private var allIds: [Int] {
        groups.flatMap { $0.entries.map(\.id) }
    }

    private var validSelected: Set<Int> {
        selected.intersection(Set(allIds))
    }

    private var allSelected: Bool {
        !allIds.isEmpty && validSelected.count == allIds.count
    }

    private var skipRestIds: [Int] {
        let kept = validSelected
        if kept.isEmpty { return allIds }
        return allIds.filter { !kept.contains($0) }
    }

    var body: some View {
        let currentGroups = groups
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(HealthWords.reviewIntro)
                        .voice(.body, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)

                    if currentGroups.isEmpty {
                        Text(HealthWords.reviewEmpty)
                            .voice(.body, Ink.soft)
                            .padding(.vertical, 12)
                    } else {
                        if open {
                            Button(allSelected ? HealthWords.deselectAll : HealthWords.selectAll) {
                                if allSelected {
                                    selected.removeAll()
                                } else {
                                    selected = Set(allIds)
                                }
                            }
                            .buttonStyle(OutlineButton(inline: true))
                            .frame(minHeight: 44)
                        }

                        ForEach(currentGroups) { group in
                            groupBlock(group)
                        }

                        if open && type.isAccessibilitySize {
                            actionBar
                                .padding(.top, 8)
                        }
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.reviewFromPapers)
        .toolbarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if open && !currentGroups.isEmpty && !type.isAccessibilitySize {
                actionBar
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background(Ink.ground)
                    .overlay(alignment: .top) { Rule() }
            }
        }
        .choices($showMenu, menuEntry.map { HealthReview.rowPrimaryTitle($0, keptMedicines: state.medicines) } ?? "") {
            menuChoices(menuEntry)
        }
        .onChange(of: allIds) { _, ids in
            selected = selected.intersection(Set(ids))
        }
    }

    private var actionBar: some View {
        let count = validSelected.count
        let rest = skipRestIds
        return ActionPair {
            Button(HealthWords.skipRest) {
                selected.removeAll()
                onSkip(rest)
            }
            .buttonStyle(OutlineButton(fill: true))
            .disabled(rest.isEmpty)
        } main: {
            Button(HealthWords.addSelected(count)) {
                let chosen = allIds.filter { validSelected.contains($0) }
                selected.removeAll()
                onAddSelected(chosen)
            }
            .buttonStyle(MainButton())
            .disabled(count == 0)
        }
    }

    private func groupBlock(_ group: HealthReview.PaperGroup) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 6) {
                Text(group.title)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if !group.meta.isEmpty {
                    Text(group.meta)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let paper = group.paper {
                    Wrap(gap: 8) {
                        Button(group.openLabel) { onOpenPaper(paper) }
                            .buttonStyle(OutlineButton(inline: true))
                        if canExplain(paper) {
                            Button(HealthWords.explain) { onExplain(paper) }
                                .buttonStyle(OutlineButton(inline: true))
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(group.entries.enumerated()), id: \.element.id) { idx, entry in
                    if idx > 0 { Rule() }
                    reviewRow(entry, paper: group.paper)
                }
            }
            .card(Ink.edge)
        }
    }

    private func reviewRow(_ entry: FolderEntry, paper: FolderMail?) -> some View {
        let isOn = validSelected.contains(entry.id)
        let title = HealthReview.rowPrimaryTitle(entry, keptMedicines: state.medicines)
        let badge = HealthReview.typeBadge(entry)
        let dest = HealthReview.destinationLine(entry)
        let excerptOpen = expandedExcerpts.contains(entry.id)
        let hasTranslation = !entry.words.isBlank && entry.kind != .medicine && entry.words != title

        return HStack(alignment: .top, spacing: 6) {
            if open {
                Button {
                    if isOn { selected.remove(entry.id) } else { selected.insert(entry.id) }
                } label: {
                    Image(systemName: isOn ? "checkmark.square.fill" : "square")
                        .font(.system(size: 22))
                        .foregroundStyle(isOn ? Ink.green : Ink.edge)
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(title)
                .accessibilityAddTraits(isOn ? [.isToggle, .isSelected] : .isToggle)
                .accessibilityValue(isOn ? "Selected" : "Not selected")
            }

            VStack(alignment: .leading, spacing: 4) {
                Text(badge)
                    .voice(.label, Ink.soft)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Ink.raised, in: .rect(cornerRadius: 6))

                Text(title)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)

                if hasTranslation {
                    Text(HealthWords.translationPrefix(entry.words))
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Text(dest)
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)

                if !entry.quote.isBlank {
                    Button {
                        if excerptOpen { expandedExcerpts.remove(entry.id) } else { expandedExcerpts.insert(entry.id) }
                    } label: {
                        Text(entry.quote)
                            .voice(.small, Ink.faint)
                            .lineLimit(excerptOpen ? nil : 2)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(HealthWords.reviewExcerpt): \(entry.quote)")
                    .accessibilityValue(excerptOpen ? "Expanded" : "Collapsed")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 10)
            .padding(.trailing, open ? 0 : 12)

            if open {
                Button("More", systemImage: "ellipsis") {
                    menuEntry = entry
                    showMenu = true
                }
                .labelStyle(.iconOnly)
                .foregroundStyle(Ink.soft)
                .target()
                .accessibilityLabel("More for \(title)")
            }
        }
        .padding(.leading, open ? 4 : 12)
        .padding(.trailing, open ? 4 : 0)
    }

    private func menuChoices(_ entry: FolderEntry?) -> [Choice] {
        guard let entry else { return [] }
        var out: [Choice] = []
        if entry.kind == .medicine {
            out.append(Choice(label: HealthWords.edit, detail: HealthWords.courseLabel, icon: "pencil") {
                onEditMedicine(entry)
            })
        } else if entry.kind == .diagnosis {
            out.append(Choice(label: HealthWords.changeCategory, detail: HealthWords.moveToFindings, icon: "arrow.left.arrow.right") {
                onChangeCategory(entry, .finding)
            })
        } else if entry.kind == .finding {
            out.append(Choice(label: HealthWords.changeCategory, detail: HealthWords.moveToDiagnoses, icon: "arrow.left.arrow.right") {
                onChangeCategory(entry, .diagnosis)
            })
        }
        if let paper = state.mail(entry) {
            out.append(Choice(label: HealthWords.openPaper, icon: "doc.text") {
                onOpenPaper(paper)
            })
        }
        out.append(Choice(label: HealthWords.skip, icon: "minus.circle") {
            selected.remove(entry.id)
            onSkip([entry.id])
        })
        return out
    }
}

/// Edit course/duration of a medicine entry from Review from papers without committing it yet.
struct ReviewCourseEditSheet: View {
    let entry: FolderEntry
    let onSave: (_ course: String, _ durationDays: Int?, _ endDate: String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var course: String
    @State private var durationDays: String
    @State private var hasEndDate: Bool
    @State private var endDate: Date

    private static let calendar = Calendar(identifier: .gregorian)

    init(entry: FolderEntry, onSave: @escaping (_ course: String, _ durationDays: Int?, _ endDate: String) -> Void) {
        self.entry = entry
        self.onSave = onSave
        let info = HealthOrders.parseInfo(entry)
        let eff = HealthOrders.effectiveCourse(info)
        _course = State(initialValue: eff.isEmpty ? HealthOrders.courseShortTerm : eff)
        _durationDays = State(initialValue: info.durationDays.map(String.init) ?? "")
        let parsedEnd = Day(info.endDate)
        _hasEndDate = State(initialValue: parsedEnd != nil)
        let d = parsedEnd ?? Day(.now, .current)
        _endDate = State(initialValue: Self.calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) ?? .now)
    }

    var body: some View {
        SheetPage(title: entry.value.isBlank ? HealthWords.typeMedicine : entry.value) {
            Stencil(HealthWords.courseLabel, Ink.soft)
            Wrap(gap: 8) {
                Chip(text: HealthWords.shortCourse, on: course == HealthOrders.courseShortTerm) { course = HealthOrders.courseShortTerm }
                Chip(text: HealthWords.ongoing, on: course == HealthOrders.courseOngoing) { course = HealthOrders.courseOngoing }
                Chip(text: HealthWords.asNeeded, on: course == HealthOrders.courseAsNeeded) { course = HealthOrders.courseAsNeeded }
                Chip(text: HealthWords.courseNotConfirmed, on: course == HealthOrders.courseUnknown) { course = HealthOrders.courseUnknown }
            }

            if course == HealthOrders.courseShortTerm {
                VStack(alignment: .leading, spacing: 4) {
                    Text(HealthWords.durationDaysLabel).voice(.smallStrong)
                    TextField(HealthWords.durationDaysLabel, text: $durationDays, prompt: Text("Like: 7").foregroundStyle(Ink.faint))
                        .voice(.body)
                        .keyboardType(.numberPad)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                        .frame(minHeight: 48)
                        .card(Ink.edge)
                        .accessibilityLabel(HealthWords.durationDaysLabel)
                }

                Toggle(isOn: $hasEndDate) {
                    Text(HealthWords.hasEndDate).voice(.body)
                }
                .tint(Ink.green)
                .frame(minHeight: 48)

                if hasEndDate {
                    DatePicker(HealthWords.endDateLabel, selection: $endDate, displayedComponents: .date)
                        .datePickerStyle(.row)
                        .tint(Ink.redText)
                        .frame(minHeight: 48)
                }
            }

            ActionPair {
                Button(HealthWords.cancel) { dismiss() }.buttonStyle(OutlineButton(fill: true))
            } main: {
                Button(HealthWords.save) {
                    let days = Int(durationDays.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0 > 0 ? $0 : nil }
                    let end = (course == HealthOrders.courseShortTerm && hasEndDate) ? Day(endDate, .current).iso : ""
                    onSave(course, days, end)
                    dismiss()
                }
                .buttonStyle(MainButton())
            }
        }
    }
}

/// Dedicated Medicines page grouped by Ongoing, Short courses, As needed, and Past courses (#539).
struct HealthMedicinesPage: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    let trips: [HealthOrders.Away]
    let onAdd: () -> Void
    let onEdit: (FolderEntry) -> Void
    let onOrder: (FolderEntry) -> Void
    let onOrdered: (FolderEntry) -> Void
    let onCollected: (FolderEntry) -> Void
    let onFinish: (FolderEntry) -> Void
    let onStop: (FolderEntry) -> Void
    let onRemove: (FolderEntry) -> Void
    let onRestore: (FolderEntry) -> Void
    let onPractice: () -> Void
    let onLink: (FolderEntry) -> Void
    let undoBar: AnyView?

    @Environment(AppModel.self) private var app
    @ScaledMetric(relativeTo: .body) private var body17: CGFloat = 17
    @State private var pastOpen = false
    @State private var menuEntry: FolderEntry?
    @State private var showMenu = false
    @State private var redeemNote = ""

    var body: some View {
        let told = folder.told
        let today = Day(.now, .current)
        let closed = HealthOrders.closed(state.given)
        let grouped = HealthHub.groupedMedicines(
            state: state,
            told: told,
            region: region,
            closed: closed,
            trips: trips,
            today: today
        )

        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if grouped.activeCount == 0 && grouped.pastCourses.isEmpty {
                        Text(HealthWords.medicinesEmpty)
                            .voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if !grouped.ongoing.isEmpty {
                        section(HealthWords.ongoing, grouped.ongoing, closed: closed, today: today, isPast: false)
                    }

                    if !grouped.shortCourses.isEmpty {
                        section(HealthWords.shortCourses, grouped.shortCourses, closed: closed, today: today, isPast: false)
                    }

                    if !grouped.asNeeded.isEmpty {
                        section(HealthWords.asNeeded, grouped.asNeeded, closed: closed, today: today, isPast: false)
                    }

                    if !grouped.pastCourses.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Button {
                                pastOpen.toggle()
                            } label: {
                                HStack(spacing: 8) {
                                    Text("\(HealthWords.pastCourses) (\(grouped.pastCourses.count))")
                                        .voice(.strong)
                                    Spacer()
                                    Image(systemName: "chevron.right")
                                        .font(.caption.bold())
                                        .foregroundStyle(Ink.soft)
                                        .rotationEffect(.degrees(pastOpen ? 90 : 0))
                                        .accessibilityHidden(true)
                                }
                                .frame(minHeight: 44)
                                .contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .accessibilityValue(pastOpen ? "Expanded" : "Collapsed")

                            if pastOpen {
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(Array(grouped.pastCourses.enumerated()), id: \.element.id) { idx, e in
                                        if idx > 0 { Rule() }
                                        medicineRow(e, closed: closed, today: today, isPast: true)
                                    }
                                }
                                .card(Ink.edge)
                            }
                        }
                    }

                    if open {
                        ButtonPairView {
                            Button(HealthWords.addMedicine, action: onAdd)
                                .buttonStyle(OutlineButton(fill: true))
                            if HealthOrders.practice(in: state.given) == nil {
                                Button(HealthWords.addYourPractice, action: onPractice)
                                    .buttonStyle(OutlineButton(fill: true))
                            }
                        }
                        .padding(.top, 4)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.medicinesTitle)
        .toolbarTitleDisplayMode(.inline)
        .choices($showMenu, menuEntry.map { [$0.value, $0.words].filter { !$0.isEmpty }.joined(separator: " ") } ?? "") {
            menuChoices(menuEntry, told: told, today: today)
        }
    }

    private func section(_ title: String, _ entries: [FolderEntry], closed: [HealthOrders.Closed], today: Day, isPast: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil(title)
                .accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(entries.enumerated()), id: \.element.id) { idx, e in
                    if idx > 0 { Rule() }
                    medicineRow(e, closed: closed, today: today, isPast: isPast)
                }
            }
            .card(Ink.edge)
        }
    }

    private func medicineRow(_ e: FolderEntry, closed: [HealthOrders.Closed], today: Day, isPast: Bool) -> some View {
        let info = HealthOrders.parseInfo(e)
        let course = HealthOrders.effectiveCourse(info)
        let plan = HealthOrders.plan(name: e.value, info: info, region: region, closed: closed, trips: trips)
        let title = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")
        let subtitle = rowSubtitle(e, info: info, course: course, plan: plan, closed: closed, today: today, isPast: isPast)
        let pastDue = !isPast && (plan.turnDue.map { $0 < today } ?? false)
        let progress = (!isPast && course == HealthOrders.courseShortTerm) ? HealthHub.shortCourseProgress(info, today: today) : nil

        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 4) {
                Button { if open { onEdit(e) } } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(title).voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                        if pastDue, let splitIdx = ["Order by", "Pick up by", "Collect by"].compactMap({ subtitle.range(of: $0)?.lowerBound }).min() {
                            let before = String(subtitle[..<splitIdx])
                            let due = String(subtitle[splitIdx...])
                            (Text(before).foregroundStyle(Ink.soft) + Text(due).font(Voice.strong.font(body17)).foregroundStyle(Ink.redText))
                                .voice(.body)
                                .fixedSize(horizontal: false, vertical: true)
                        } else {
                            Text(subtitle).voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if let progress {
                            Text(HealthWords.courseProgress(day: progress.day, total: progress.total))
                                .voice(.small, Ink.soft)
                            ProgressView(value: Double(progress.day), total: Double(max(progress.total, 1)))
                                .tint(Ink.green)
                                .accessibilityHidden(true)
                        }
                        if let line = plan.line, !isPast, (info.stage != "collect" || region.uppercased() != "DE") {
                            Text(line).voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if let linkText = linkedText(info) {
                            Text(linkText).voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)

                if open {
                    Button("More", systemImage: "ellipsis") {
                        menuEntry = e
                        showMenu = true
                    }
                    .labelStyle(.iconOnly)
                    .foregroundStyle(Ink.soft)
                    .target()
                    .accessibilityLabel("More for \(e.value)")
                }
            }

            if !isPast, course == HealthOrders.courseUnknown, open {
                Button(HealthWords.setDuration) { onEdit(e) }
                    .buttonStyle(WordButton(color: Ink.text))
            }

            let isCollect = info.stage == "collect"
            let isDue = plan.turnDue.map { $0 <= today } ?? false
            if open, !isPast, HealthOrders.repeats(info), (isCollect || isDue) {
                ongoingActions(e, info: info)
            }
        }
        .padding(14)
    }

    @ViewBuilder private func ongoingActions(_ e: FolderEntry, info: MedicineInfo) -> some View {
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
                        .accessibilityLabel("\(HealthWords.collected): \(e.value)")
                }
            } else {
                Button(HealthWords.collected) { onCollected(e) }
                    .buttonStyle(OutlineButton())
                    .accessibilityLabel("\(HealthWords.collected): \(e.value)")
            }
        } else {
            Button(HealthWords.orderNow) { onOrder(e) }
                .buttonStyle(OutlineButton())
                .accessibilityLabel("\(HealthWords.orderNow): \(e.value)")
        }
    }

    private func rowSubtitle(_ e: FolderEntry, info: MedicineInfo, course: String, plan: HealthOrders.OrderPlan, closed: [HealthOrders.Closed], today: Day, isPast: Bool) -> String {
        if isPast {
            let status = course == HealthOrders.courseShortTerm ? HealthWords.finished : HealthWords.stopped
            if let end = HealthHub.effectiveEndDay(info) {
                return "\(status) \u{00B7} \(HealthRead.shortDate(end))"
            }
            return status
        }
        return HealthOrders.rowSubtitle(info: info, plan: plan, region: region, closed: closed)
    }

    private func menuChoices(_ e: FolderEntry?, told: FolderTold, today: Day) -> [Choice] {
        guard let e else { return [] }
        let info = HealthOrders.parseInfo(e)
        let course = HealthOrders.effectiveCourse(info)
        let isPast = HealthHub.isEnded(e, told: told, today: today)
        var out: [Choice] = [
            Choice(label: HealthWords.edit, icon: "pencil") { onEdit(e) },
        ]
        if !isPast, HealthOrders.repeats(info) {
            if info.stage == "collect" {
                out.append(Choice(label: HealthWords.collected, icon: "checkmark.circle") { onCollected(e) })
            } else {
                out.append(Choice(label: HealthWords.orderNow, icon: "envelope") { onOrder(e) })
                out.append(Choice(label: HealthWords.iOrdered, icon: "checkmark.circle") { onOrdered(e) })
            }
        }
        if !state.diagnoses.isEmpty {
            out.append(Choice(label: HealthWords.linkIt, icon: "link") { onLink(e) })
        }
        if isPast {
            out.append(Choice(label: HealthWords.restoreMedicine, icon: "arrow.uturn.backward") { onRestore(e) })
        } else if course == HealthOrders.courseShortTerm {
            out.append(Choice(label: HealthWords.markFinished, icon: "checkmark.circle") { onFinish(e) })
        } else {
            out.append(Choice(label: HealthWords.stopMedicine, icon: "pause.circle") { onStop(e) })
        }
        out.append(Choice(label: HealthWords.removeEntry, icon: "trash", red: true) { onRemove(e) })
        return out
    }

    private func linkedText(_ info: MedicineInfo) -> String? {
        guard let link = info.links.first,
              let diag = state.diagnoses.first(where: { $0.id == link.diagnosis }) else { return nil }
        return HealthWords.forConditionLine(diag.value, HealthRead.linkLine(by: link.by, date: link.day))
    }
}

/// Conditions & findings page: Diagnoses vs Findings from reports grouped by report date (#539).
struct HealthConditionsPage: View {
    let state: FolderState
    let open: Bool
    let canExplain: (FolderMail) -> Bool
    let onTapDiagnosis: (HealthRead.DiagnosisRow) -> Void
    let onChangeCategory: (FolderEntry, FolderEntry.Kind) -> Void
    let onOpenPaper: (FolderMail) -> Void
    let onExplain: (FolderMail) -> Void
    let onRemove: (FolderEntry) -> Void
    let undoBar: AnyView?

    @State private var menuFinding: FolderEntry?
    @State private var showMenu = false

    var body: some View {
        let diagRows = HealthRead.diagnosisRows(state.diagnoses)
        let findingGroups = HealthHub.findingsByDate(state: state)

        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text(HealthWords.conditionsDisclaimer)
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Ink.raised, in: .rect(cornerRadius: 10))

                    VStack(alignment: .leading, spacing: 8) {
                        Stencil(HealthWords.diagnosesTitle)
                            .accessibilityAddTraits(.isHeader)
                        if diagRows.isEmpty {
                            Text(HealthWords.diagnosesEmpty)
                                .voice(.body, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        } else {
                            VStack(alignment: .leading, spacing: 0) {
                                ForEach(Array(diagRows.enumerated()), id: \.element.id) { idx, row in
                                    if idx > 0 { Rule() }
                                    diagnosisRow(row)
                                }
                            }
                            .card(Ink.edge)
                        }
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Stencil(HealthWords.findingsFromReports)
                            .accessibilityAddTraits(.isHeader)
                        if findingGroups.isEmpty {
                            Text(HealthWords.findingsEmpty)
                                .voice(.body, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
                        } else {
                            ForEach(findingGroups) { group in
                                VStack(alignment: .leading, spacing: 6) {
                                    Text(group.title)
                                        .voice(.smallStrong, Ink.soft)
                                        .accessibilityAddTraits(.isHeader)
                                    VStack(alignment: .leading, spacing: 0) {
                                        ForEach(Array(group.entries.enumerated()), id: \.element.id) { idx, e in
                                            if idx > 0 { Rule() }
                                            findingRow(e)
                                        }
                                    }
                                    .card(Ink.edge)
                                }
                            }
                        }
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.conditionsAndFindings)
        .toolbarTitleDisplayMode(.inline)
        .choices($showMenu, menuFinding?.value ?? "") {
            findingMenu(menuFinding)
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
        return Button { onTapDiagnosis(row) } label: {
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
            .padding(14)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    private func findingRow(_ e: FolderEntry) -> some View {
        let info = HealthOrders.parseFinding(e)
        let paper = state.mail(e)
        let detail = [info.area, info.side].filter { !$0.isEmpty }.joined(separator: " \u{00B7} ")

        return VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 4) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(e.value).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    if !e.words.isBlank {
                        Text(HealthWords.translationPrefix(e.words)).voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if !detail.isEmpty {
                        Text(detail).voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if open {
                    Button("More", systemImage: "ellipsis") {
                        menuFinding = e
                        showMenu = true
                    }
                    .labelStyle(.iconOnly)
                    .foregroundStyle(Ink.soft)
                    .target()
                    .accessibilityLabel("More for \(e.value)")
                }
            }
            if let paper {
                Wrap(gap: 8) {
                    Button(HealthWords.openPaper) { onOpenPaper(paper) }
                        .buttonStyle(OutlineButton(inline: true))
                    if canExplain(paper) {
                        Button(HealthWords.explain) { onExplain(paper) }
                            .buttonStyle(OutlineButton(inline: true))
                    }
                }
            }
        }
        .padding(14)
    }

    private func findingMenu(_ e: FolderEntry?) -> [Choice] {
        guard let e else { return [] }
        var out: [Choice] = [
            Choice(label: HealthWords.changeCategory, detail: HealthWords.moveToDiagnoses, icon: "arrow.left.arrow.right") {
                onChangeCategory(e, .diagnosis)
            },
        ]
        if let paper = state.mail(e) {
            out.append(Choice(label: HealthWords.openPaper, icon: "doc.text") { onOpenPaper(paper) })
            if canExplain(paper) {
                out.append(Choice(label: HealthWords.explain, icon: "text.bubble") { onExplain(paper) })
            }
        }
        out.append(Choice(label: HealthWords.removeEntry, icon: "trash", red: true) { onRemove(e) })
        return out
    }
}

/// Care team destination: keeps practice, notices, doctors, people, and Find a doctor.
struct HealthCareTeamPage: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let region: String
    let canSearch: Bool
    let notForMe: [NotForMe.Place]
    let onPractice: () -> Void
    let onDoctor: (FolderEntry) -> Void
    let onAddDoctor: () -> Void
    let onNotRightNotice: (FolderEntry) -> Void
    let onRemindNotice: (FolderEntry) -> Void
    let onAddPerson: () -> Void
    let onRole: (FolderEntry) -> Void
    let onFind: (String) -> Void
    let onMyDoctor: (FolderEntry) -> Void
    let onBook: (FolderEntry) -> Void
    let onNotForMe: (DoctorFind.CandidateInfo) -> Void
    let onSuggestAgain: (NotForMe.Place) -> Void
    let onSearchFurther: (Bool) -> Void
    let onStopSearch: () -> Void
    let undoBar: AnyView?

    var body: some View {
        VStack(spacing: 0) {
            List {
                YourDoctorsPart(folder: folder, open: open, onPractice: onPractice, onDoctor: onDoctor, onAdd: onAddDoctor)
                HealthPracticePart(folder: folder, state: state, open: open, onChangePage: onPractice, onNotRight: onNotRightNotice, onRemind: onRemindNotice)
                HealthPeoplePart(
                    folder: folder,
                    state: state,
                    open: open,
                    region: region,
                    canSearch: canSearch,
                    onAddPerson: onAddPerson,
                    onRole: onRole,
                    onFind: onFind,
                    notForMe: notForMe,
                    onMyDoctor: onMyDoctor,
                    onBook: onBook,
                    onNotForMe: onNotForMe,
                    onSuggestAgain: onSuggestAgain,
                    onSearchFurther: onSearchFurther,
                    onStopSearch: onStopSearch
                )
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            #if DEBUG
            .seedScroll()
            #endif

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.careTeam)
        .toolbarTitleDisplayMode(.inline)
    }
}

/// Documents destination: papers, Explain report, mails, waiting mails, and reminders switch.
struct HealthDocumentsPage<PaperContent: View, MailsContent: View, ExtraContent: View>: View {
    @ViewBuilder let papers: () -> PaperContent
    @ViewBuilder let mails: () -> MailsContent
    @ViewBuilder let extra: () -> ExtraContent
    let undoBar: AnyView?

    var body: some View {
        VStack(spacing: 0) {
            List {
                papers()
                mails()
                extra()
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            #if DEBUG
            .seedScroll()
            #endif

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.documents)
        .toolbarTitleDisplayMode(.inline)
    }
}

/// Visit-level care episode page (#540).
struct HealthEpisodePage: View {
    let sourceId: Int
    let folder: Folder
    let state: FolderState
    let open: Bool
    let canExplain: (FolderMail) -> Bool
    let onOpenPaper: (FolderMail) -> Void
    let onExplain: (FolderMail) -> Void
    let onEditMedicine: (FolderEntry) -> Void
    let onFinishMedicine: (FolderEntry) -> Void
    let onMarkBooked: (FolderEntry) -> Void
    let onBook: (FolderEntry) -> Void
    let onHideCareStep: (FolderEntry) -> Void
    let onChangeCategory: (FolderEntry, FolderEntry.Kind) -> Void
    let onArchive: () -> Void
    let onRestore: () -> Void
    let undoBar: AnyView?

    @State private var helpOpen = false
    @State private var dismissArchivePrompt = false

    private var episode: HealthEpisodes.Episode? {
        HealthHub.allConfirmedEpisodes(state: state).first { $0.sourceId == sourceId }
    }

    var body: some View {
        let told = folder.told
        let today = Day(.now, .current)
        let archived = told.archivedEpisodes.contains(sourceId)

        VStack(spacing: 0) {
            ScrollView {
                if let ep = episode {
                    let hidden = Set(told.hiddenCareSteps)
                    let booked = Set(told.bookedCareSteps)
                    let followUps = ep.careSteps.filter {
                        let k = HealthOrders.parseCareStep($0).kind
                        return (k == "follow_up" || k == "appointment") && !hidden.contains($0.id)
                    }
                    let devicesAndSelfCare = ep.careSteps.filter {
                        let k = HealthOrders.parseCareStep($0).kind
                        return k != "follow_up" && k != "appointment" && !hidden.contains($0.id)
                    }
                    let visibleHelp = ep.safetyNets.filter { !hidden.contains($0.id) }
                    let promptArchive = open && !archived && !dismissArchivePrompt && HealthHub.shouldPromptArchive(ep, told: told, today: today)

                    VStack(alignment: .leading, spacing: 18) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(HealthHub.episodeSummaryTitle(ep))
                                .voice(.title)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityAddTraits(.isHeader)
                            Text(HealthWords.episodeSources(1))
                                .voice(.small, Ink.soft)
                            if let paper = ep.paper {
                                Wrap(gap: 8) {
                                    Button(paper.file?.kind == PaperFile.pdf ? HealthWords.openPdf : HealthWords.openPaper) { onOpenPaper(paper) }
                                        .buttonStyle(OutlineButton(inline: true))
                                    if canExplain(paper) {
                                        Button(HealthWords.explain) { onExplain(paper) }
                                            .buttonStyle(OutlineButton(inline: true))
                                    }
                                }
                            }
                        }

                        if promptArchive {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(HealthWords.archivePrompt).voice(.strong)
                                Text(HealthWords.archivePromptBody).voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                                ActionPair {
                                    Button(HealthWords.keepActive) { dismissArchivePrompt = true }
                                        .buttonStyle(OutlineButton(fill: true))
                                } main: {
                                    Button(HealthWords.archiveEpisode) { onArchive() }
                                        .buttonStyle(MainButton())
                                }
                            }
                            .padding(14)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .card(Ink.edge)
                        }

                        if !ep.medicines.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Stencil(HealthWords.episodeMedicines)
                                    .accessibilityAddTraits(.isHeader)
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(Array(ep.medicines.enumerated()), id: \.element.id) { idx, e in
                                        if idx > 0 { Rule() }
                                        episodeMedicineRow(e, told: told, today: today)
                                    }
                                }
                                .card(Ink.edge)
                            }
                        }

                        if !followUps.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Stencil(HealthWords.followUp)
                                    .accessibilityAddTraits(.isHeader)
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(Array(followUps.enumerated()), id: \.element.id) { idx, e in
                                        if idx > 0 { Rule() }
                                        followUpRow(e, isBooked: booked.contains(e.id))
                                    }
                                }
                                .card(Ink.edge)
                            }
                        }

                        if !devicesAndSelfCare.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Stencil(HealthWords.careAndDevices)
                                    .accessibilityAddTraits(.isHeader)
                                VStack(alignment: .leading, spacing: 0) {
                                    ForEach(Array(devicesAndSelfCare.enumerated()), id: \.element.id) { idx, e in
                                        if idx > 0 { Rule() }
                                        quietCareRow(e)
                                    }
                                }
                                .card(Ink.edge)
                            }
                        }

                        if !visibleHelp.isEmpty {
                            VStack(alignment: .leading, spacing: 0) {
                                Button {
                                    helpOpen.toggle()
                                } label: {
                                    HStack(spacing: 8) {
                                        Text(HealthWords.whenToGetHelp).voice(.strong)
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .font(.caption.bold())
                                            .foregroundStyle(Ink.soft)
                                            .rotationEffect(.degrees(helpOpen ? 90 : 0))
                                            .accessibilityHidden(true)
                                    }
                                    .padding(14)
                                    .frame(minHeight: 44)
                                    .contentShape(.rect)
                                }
                                .buttonStyle(.plain)
                                .accessibilityValue(helpOpen ? "Expanded" : "Collapsed")

                                if helpOpen {
                                    Rule()
                                    VStack(alignment: .leading, spacing: 10) {
                                        Text(HealthWords.whenToGetHelpNote)
                                            .voice(.small, Ink.soft)
                                            .fixedSize(horizontal: false, vertical: true)
                                        ForEach(visibleHelp) { e in
                                            VStack(alignment: .leading, spacing: 3) {
                                                Text(e.words.isBlank ? e.value : e.words).voice(.body)
                                                    .fixedSize(horizontal: false, vertical: true)
                                                if open {
                                                    Button(HealthWords.hide) { onHideCareStep(e) }
                                                        .buttonStyle(WordButton(color: Ink.soft))
                                                }
                                            }
                                        }
                                    }
                                    .padding(14)
                                }
                            }
                            .card(Ink.edge)
                        }

                        if !ep.diagnoses.isEmpty || !ep.findings.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Stencil(HealthWords.conditionsAndFindings)
                                    .accessibilityAddTraits(.isHeader)
                                VStack(alignment: .leading, spacing: 0) {
                                    let all = ep.diagnoses + ep.findings
                                    ForEach(Array(all.enumerated()), id: \.element.id) { idx, e in
                                        if idx > 0 { Rule() }
                                        conditionRow(e)
                                    }
                                }
                                .card(Ink.edge)
                            }
                        }

                        if open {
                            Button(archived ? HealthWords.restoreEpisode : HealthWords.archiveEpisode) {
                                if archived { onRestore() } else { onArchive() }
                            }
                            .buttonStyle(OutlineButton())
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    Text(HealthWords.episodeNotFound)
                        .voice(.body, Ink.soft)
                        .padding(16)
                }
            }
            .scrollIndicators(.visible)

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(episode?.title ?? HealthWords.activeEpisode)
        .toolbarTitleDisplayMode(.inline)
    }

    private func episodeMedicineRow(_ e: FolderEntry, told: FolderTold, today: Day) -> some View {
        let info = HealthOrders.parseInfo(e)
        let ended = HealthHub.isEnded(e, told: told, today: today)
        let progress = (!ended && HealthOrders.effectiveCourse(info) == HealthOrders.courseShortTerm)
            ? HealthHub.shortCourseProgress(info, today: today)
            : nil
        let title = [e.value, e.words].filter { !$0.isEmpty }.joined(separator: " ")

        return VStack(alignment: .leading, spacing: 6) {
            Button { if open { onEditMedicine(e) } } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong)
                        .fixedSize(horizontal: false, vertical: true)
                    if ended {
                        Text(HealthWords.finished).voice(.small, Ink.soft)
                    } else if let progress {
                        Text(HealthWords.courseProgress(day: progress.day, total: progress.total))
                            .voice(.small, Ink.soft)
                    } else if let end = HealthHub.effectiveEndDay(info) {
                        Text(HealthWords.endsOn(HealthRead.shortDate(end)))
                            .voice(.small, Ink.soft)
                    }
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)

            if open && !ended {
                Button(HealthWords.markFinished) { onFinishMedicine(e) }
                    .buttonStyle(OutlineButton(inline: true))
            }
        }
        .padding(14)
    }

    private func followUpRow(_ e: FolderEntry, isBooked: Bool) -> some View {
        let info = HealthOrders.parseCareStep(e)
        let due = Day(e.due) ?? Day(info.due)
        return VStack(alignment: .leading, spacing: 8) {
            Text(e.words.isBlank ? e.value : e.words).voice(.strong)
                .fixedSize(horizontal: false, vertical: true)
            if isBooked {
                Text(HealthWords.booked).voice(.small, Ink.green)
            } else if let due {
                Text(HealthRead.shortDate(due)).voice(.small, Ink.soft)
            }
            if open && !isBooked {
                Wrap(gap: 8) {
                    Button(HealthWords.markBooked) { onMarkBooked(e) }
                        .buttonStyle(OutlineButton(inline: true))
                    Button(HealthWords.book) { onBook(e) }
                        .buttonStyle(OutlineButton(inline: true))
                    Button(HealthWords.hide) { onHideCareStep(e) }
                        .buttonStyle(WordButton(color: Ink.soft))
                }
            }
        }
        .padding(14)
    }

    private func quietCareRow(_ e: FolderEntry) -> some View {
        let info = HealthOrders.parseCareStep(e)
        return VStack(alignment: .leading, spacing: 4) {
            Text(e.words.isBlank ? e.value : e.words).voice(.body)
                .fixedSize(horizontal: false, vertical: true)
            if !info.durationQuote.isEmpty {
                Text(info.durationQuote).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if open {
                Button(HealthWords.hide) { onHideCareStep(e) }
                    .buttonStyle(WordButton(color: Ink.soft))
            }
        }
        .padding(14)
    }

    private func conditionRow(_ e: FolderEntry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(e.kind == .diagnosis ? HealthWords.typeDiagnosis : HealthWords.typeFinding)
                .voice(.label, Ink.soft)
            Text(e.value).voice(.strong)
                .fixedSize(horizontal: false, vertical: true)
            if !e.words.isBlank {
                Text(HealthWords.translationPrefix(e.words)).voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if open {
                Button(e.kind == .diagnosis ? HealthWords.moveToFindings : HealthWords.moveToDiagnoses) {
                    onChangeCategory(e, e.kind == .diagnosis ? .finding : .diagnosis)
                }
                .buttonStyle(WordButton(color: Ink.text))
            }
        }
        .padding(14)
    }
}

/// Lists archived care episodes (#540).
struct HealthPastEpisodesPage: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let onOpenEpisode: (Int) -> Void
    let onRestore: (Int) -> Void
    let undoBar: AnyView?

    var body: some View {
        let past = HealthHub.pastEpisodes(state: state, told: folder.told)
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if past.isEmpty {
                        Text(HealthWords.episodesEmpty)
                            .voice(.body, Ink.soft)
                    } else {
                        VStack(alignment: .leading, spacing: 0) {
                            ForEach(Array(past.enumerated()), id: \.element.sourceId) { idx, ep in
                                if idx > 0 { Rule() }
                                Pair {
                                    GoRow(title: HealthHub.episodeSummaryTitle(ep), line: HealthWords.archived) {
                                        onOpenEpisode(ep.sourceId)
                                    }
                                    if open {
                                        Button(HealthWords.restoreEpisode) { onRestore(ep.sourceId) }
                                            .buttonStyle(WordButton(color: Ink.text))
                                    }
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 6)
                            }
                        }
                        .card(Ink.edge)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .scrollIndicators(.visible)

            if let undoBar {
                undoBar
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
            }
        }
        .grounded()
        .navigationTitle(HealthWords.pastEpisodes)
        .toolbarTitleDisplayMode(.inline)
    }
}
