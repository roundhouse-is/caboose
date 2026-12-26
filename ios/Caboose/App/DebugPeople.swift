#if DEBUG
import SwiftUI

/// Your people with invented people, for the walk through its pages and their pictures: `CABOOSE_SEED_PEOPLE` with `empty`, `list`,
/// `dates` (the list with birthdays in the calendar and gift reminders on), `chat` (a few people and a new chat), `private` (the list with private notes about Sam) or `search` (the same on Chats).
extension Debug {
    static var peopleSeed: String? { env["CABOOSE_SEED_PEOPLE"].flatMap { $0.isEmpty ? nil : $0 } }
    @MainActor static func seedPeople(_ app: AppModel, router: Router) {
        if peopleSeed != "chat" { app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Roundhouse")]; app.settings.out = false }; app.greeting = false
        if lockMode == "off" { app.settings.lockOn = false }
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        for old in app.store.everyFolder where old.isPeople { app.store.context.delete(old) }
        let work = app.folders.work, f = work.startPeople(), today = Day(.now, .current)
        router.path = [.folder(f.id)]
        func e(_ kind: FolderEntry.Kind, _ value: String = "", _ words: String = "", _ label: String = "", about: Int? = nil, due: String = "") -> FolderEntry {
            var e = FolderEntry(kind: kind, label: label, words: words, value: value, due: due, quote: "", mail: 0, at: .distantPast); e.about = about; return e
        }
        func near(_ days: Int, _ year: Int? = nil) -> String { let d = today.plus(days: days).iso; return year.map { "\($0)" + d.dropFirst(4) } ?? d }
        func put(_ l: FolderEntry...) -> Int { work.savePeople(f, add: l)?.added.first ?? 0 }
        if peopleSeed == "chat" || peopleSeed == "search" {
            for (n, r) in [("Ada Berg", "my sister"), ("Anna Keller", "a colleague"), ("Anna Vogt", "our neighbour"), ("Lea Brandt", ""), ("Sam Okafor", "a friend from school")] { _ = put(e(.person, n, r)) }
            router.path = []; if peopleSeed == "chat" { router.new(); return }
            if let sam = f.entries.first(where: { $0.value == "Sam Okafor" }) { _ = put(e(.person, "Tobi", "son", about: sam.id)) }
            _ = put(e(.person, "Samira Haddad", "", "away")); return
        }
        guard ["list", "dates", "private"].contains(peopleSeed) else { return }
        if peopleSeed == "dates" {
            func event(_ id: String, _ title: String, _ days: Int) -> GiftDays.Event { GiftDays.Event(calendar: "1", id: id, title: title, day: near(days, 2024), yearly: true, allDay: true) }
            ShopDebug.giftEventsSeed = [event("a", "Bruno Keller's birthday", 1), event("b", "Geburtstag von Noor Haddad", 9), event("c", "Sam's birthday", 3), event("d", "Wedding anniversary", 2), event("e", "Kofi's birthday", 50)]
            app.settings.shopGifts = true; app.settings.giftCalendars = ["1"]; app.shop.giftEvents = ShopDebug.giftEventsSeed ?? []
        }
        let sam = put(e(.person, "Sam Okafor", "a friend from school"), e(.date, near(3, 1987), "", "birthday", about: FolderWork.first))
        _ = put(e(.person, "Mira", "daughter", about: sam), e(.date, "age:5", "", "birthday", about: FolderWork.first))
        _ = put(e(.person, "Ines", "partner", about: sam))
        _ = put(e(.next, "", "Ask how the interview went", about: sam)); _ = put(e(.next, "", "Tell him about the cabin by the lake", about: sam, due: near(6)))
        _ = put(e(.owe, "", "He has my drill", about: sam)); _ = put(e(.date, near(40), "Moves to the new flat", "once", about: sam)); _ = put(e(.like, "", "Dark chocolate, no nuts", about: sam))
        if peopleSeed == "private" { for w in ["Waiting for the result of a scan. Do not ask in front of the children.", "They live apart since October"] { _ = work.keepPrivate(f, sam, w) } }
        let ada = put(e(.person, "Ada Lindner", "my neighbour"))
        _ = put(e(.person, "Tobi", "son", about: ada), e(.date, near(8, today.year - 4), "", "birthday", about: FolderWork.first))
        for (n, r) in [("Aunt Vera", "my aunt"), ("Bruno Keller", "from the choir"), ("Chidi Eze", "a colleague"), ("Farah Haddad", "Mira's teacher"), ("Jonas Weber", ""), ("Yuki Tanaka", "met on the train")] { _ = put(e(.person, n, r)) }
        _ = put(e(.person, "Piet de Vries", "landlord until May", "away"))
    }
}
#endif
