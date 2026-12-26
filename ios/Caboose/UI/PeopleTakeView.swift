import ContactsUI
import EventKit
import SwiftUI

extension CalendarRead {
    /// The birthdays in the calendars of this iPhone, by name. The year of an event is seldom that of the birth, so it is left out.
    static func birthdays() async -> [PeopleTake.Found] {
        var events = ShopDebug.giftEventsSeed ?? []
        if ShopDebug.giftEventsSeed == nil { events = await giftEvents(for: Set(giftCalendars().map(\.id))) }
        return events.compactMap { e in PeopleTake.whose(e.title).map { PeopleTake.Found(name: $0, birth: "--\(e.day.suffix(5))") } }.sorted { $0.name.lowercased() < $1.name.lowercased() }
    }
}

/// Opens the contact picker of iOS. It hands over those who were picked and nobody else, so no permission for the contacts is asked.
struct ContactTaker: UIViewControllerRepresentable {
    @Binding var open: Bool
    let picked: ([PeopleTake.Found]) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIViewController(context: Context) -> UIViewController { let c = UIViewController(); c.view.isHidden = true; return c }
    func updateUIViewController(_ c: UIViewController, context: Context) {
        context.coordinator.of = self
        guard open, c.presentedViewController == nil, c.view.window != nil else { return }
        let p = CNContactPickerViewController()
        p.delegate = context.coordinator
        c.present(p, animated: true)
        Task { open = false }
    }
    final class Coordinator: NSObject, CNContactPickerDelegate {
        var of: ContactTaker
        init(_ of: ContactTaker) { self.of = of }
        func contactPicker(_ picker: CNContactPickerViewController, didSelect contacts: [CNContact]) {
            let today = Day(.now, .current)
            of.picked(contacts.compactMap { c in
                let name = CNContactFormatter.string(from: c, style: .fullName) ?? ""
                let b = c.birthday, day = b.flatMap { b in b.month.flatMap { m in b.day.map { String(format: "%02d-%02d", m, $0) } } }
                return name.isBlank ? nil : PeopleTake.Found(name: PeopleTake.name(name), birth: day.map { d in PeopleTake.birth((b?.year.map { String(format: "%04d-", $0) } ?? "--") + d, today: today) } ?? "")
            })
        }
    }
}

/// The birthdays of the calendar that are new, to tick. Nothing is kept before Add.
struct CalendarBirthdays: View {
    let folder: Folder, book: People.Book
    let add: (_ picked: [PeopleTake.Found], _ off: Set<String>) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var found: [PeopleTake.Found]?
    @State private var off: Set<String> = []
    @State private var denied = false
    @ScaledMetric(relativeTo: .body) private var box: CGFloat = 24
    var body: some View {
        SheetPage(title: "Birthdays from your calendar") {
            if let found {
                if found.isEmpty {
                    Text(denied ? "Caboose may not read your calendar. You can allow it in Settings." : "There is no birthday that is not in Your people already.").voice(.body).fixedSize(horizontal: false, vertical: true)
                    if denied { OpenSettings().buttonStyle(OutlineButton()) }
                } else {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(found) { x in
                            let on = !off.contains(x.id)
                            if x.id != found.first?.id { Rule() }
                            Button { off = on ? off.union([x.id]) : off.subtracting([x.id]) } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: on ? "checkmark.square.fill" : "square").font(.system(size: min(box, 44))).foregroundStyle(Ink.text)
                                    VStack(alignment: .leading, spacing: 2) { Text(x.name).voice(.strong); Text(People.typed(x.birth)).voice(.small, Ink.soft) }.fixedSize(horizontal: false, vertical: true)
                                }
                                .padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 54, alignment: .leading).contentShape(.rect)
                            }
                            .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityValue(on ? "On" : "Off").accessibilityAddTraits(.isToggle)
                        }
                    }
                    .padding(.horizontal, 14).card()
                    let picked = found.filter { !off.contains($0.id) }
                    ActionPair { Button("Cancel") { dismiss() }.buttonStyle(OutlineButton()) } main: {
                        Button(picked.isEmpty ? "Add" : "Add \(picked.count)") { add(picked, off) }.buttonStyle(MainButton()).disabled(picked.isEmpty)
                    }
                }
            } else { HStack(alignment: .firstTextBaseline, spacing: 10) { Lamp(color: Ink.amber, pulse: true, size: 14).firstLine(of: .strong); Text("Reading your calendars").voice(.strong).fixedSize(horizontal: false, vertical: true) } }
        }
        .task {
            if !CalendarRead.allowed, ShopDebug.giftEventsSeed == nil { denied = await !CalendarRead.ask() }
            let l = PeopleTake.fresh(await CalendarRead.birthdays(), book), left = Set(folder.told.leftOut)
            off = Set(l.map(\.id)).intersection(left); found = l
        }
    }
}

/// What the calendar has and Your people has not, `new`, where Caboose may read the calendar already.
struct CalendarOffer: View {
    let new: [PeopleTake.Found]
    let no: () -> Void, choose: () -> Void
    static func found() async -> [PeopleTake.Found] { CalendarRead.allowed || ShopDebug.giftEventsSeed != nil ? await CalendarRead.birthdays() : [] }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(new.count == 1 ? "\(new[0].name) has a birthday in your calendar. Add it here?" : "\(new.count) birthdays in your calendar are not here yet.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Pair { Button("No thanks", action: no).buttonStyle(OutlineButton()); Button("Choose", action: choose).buttonStyle(OutlineButton()) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card().padding(.top, 14)
    }
}
