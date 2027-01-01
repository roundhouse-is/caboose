/// A thing that **Add** at the top of a folder page puts in, with the words of its row. See "One Add" in docs/design/dossiers.md.
enum FolderAdd: String, CaseIterable, Identifiable {
    case mail, camera, photos, file, files, statement, medicine, doctor, person, receipt, watch, idea, event, place, expense, note, date, contacts, birthdays, next, owe, close, allergy, like, pack
    var id: Self { self }

    var label: String {
        switch self {
        case .mail: "Mail"
        case .camera: "Camera"
        case .photos: "Photos"
        case .file: "File"
        case .files: "Several files"
        case .statement: "Bank statement"
        case .medicine: "Medicine"
        case .doctor: "Doctor"
        case .person: "Person"
        case .receipt: "Receipt or invoice"
        case .watch: "Watch"
        case .idea: "Gift idea"
        case .event: "Event"
        case .place: "Place"
        case .expense: "Expense"
        case .note: "Note"
        case .date: "Date"
        case .contacts: "From your contacts"
        case .birthdays: "Birthdays from your calendar"
        case .next: "For next time"
        case .owe: "Open between you"
        case .close: "Someone close"
        case .allergy: "Allergy"
        case .like: "What they like"
        case .pack: "Packing list"
        }
    }
    nonisolated var note: String {
        switch self {
        case .mail: "One or several from your mailbox"
        case .camera: "A paper, page after page"
        case .photos: "Pages or pictures you have"
        case .file: "A PDF, a picture or a pass, up to \(FolderPapers.mostMB) MB"
        case .files: "PDFs or pictures at once"
        case .statement: "Read once to mark bills paid, not kept"
        case .medicine: "From a letter, a photo or by hand"
        case .doctor: "A practice or a clinic you go to"
        case .person: "Who else is part of your care"
        case .receipt: "A photo or a PDF"
        case .watch: "A product or a kind of thing to follow the price of"
        case .idea: "Who it is for, and what"
        case .event: "A day, and a time if you know it"
        case .place: "A name and an address"
        case .expense: "Type it or photograph the receipt"
        case .note: "In your own words"
        case .date: "Once, or every year"
        case .contacts: "Caboose sees only whom you pick"
        case .birthdays: "You choose which come in"
        case .next: "Something to ask or to tell"
        case .owe: "A promise, or something lent"
        case .close: "Partner, child, parent, pet"
        case .allergy: "Cannot eat, or allergic to"
        case .like: "Or what they do not"
        case .pack: Packing.ask
        }
    }

    /// What kind of shopping page a folder is.
    /// Or `person`, the page of one of Your people.
    enum Page { case shopping, order, person }
    private static let papers: [FolderAdd] = [.camera, .photos, .file]
    private static let typed: [FolderAdd] = [.event, .place, .expense, .note]

    /// The rows of the sheet in two groups: what is read, and what fits the folder. Empty where nothing can be added: a folder that is
    /// closed, deleted or `locked`. `mail` says that a mailbox can be searched, and `pack` that a trip
    /// has no packing list on its page. The cases are in `folder-add.json`.
    static func rows(kind: String, page: Page?, state: Folder.State, locked: Bool, mail: Bool, pack: Bool = false) -> [[FolderAdd]] {
        guard state == .kept, !locked else { return [] }
        let mails: [FolderAdd] = mail ? [.mail] : []
        switch page {
        case .shopping: return [mails + [.receipt, .watch, .idea]]
        case .order: return [mails + papers, typed]
        case .person: return [[.next, .owe, .close, .date, .allergy, .like]]
        case nil: break
        }
        if kind == Folder.people { return [[.person, .contacts, .birthdays], [.date, .note]] }
        let own: [FolderAdd] = kind == Folder.healthKind ? [.medicine, .doctor, .person] : kind == Folder.bills ? [.statement] : kind == Folder.tripKind && pack ? [.pack] : []
        return [mails + papers + (kind == Folder.healthKind ? [.files] : []), own + typed]
    }
}
