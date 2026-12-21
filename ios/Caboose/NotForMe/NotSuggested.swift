import Foundation
import SwiftData

/// A place the person said was not for them. On this phone only, in backups, never sent to Mem.
@Model final class NotSuggested {
    var number: Int64 = 0
    var name = ""
    var address = ""
    var host = ""
    var phone = ""
    var reason = ""
    /// Milliseconds, as on Android.
    var at: Int64 = 0

    init(number: Int64, name: String, address: String, host: String, phone: String, reason: String, at: Int64) {
        self.number = number; self.name = name; self.address = address; self.host = host; self.phone = phone; self.reason = reason; self.at = at
    }
    var place: NotForMe.Place { NotForMe.Place(name: name, address: address, host: host, phone: phone, reason: reason, at: at, id: number) }
}

/// The list as the rest of the app reads it, newest first.
struct NotSuggestedStore {
    let context: ModelContext

    private var rows: [NotSuggested] {
        (try? context.fetch(FetchDescriptor<NotSuggested>(sortBy: [SortDescriptor(\.at, order: .reverse), SortDescriptor(\.number, order: .reverse)]))) ?? []
    }
    var all: [NotForMe.Place] { rows.map(\.place) }

    private func insert(_ p: NotForMe.Place, number: Int64) {
        context.insert(NotSuggested(number: number, name: p.name, address: p.address, host: p.host, phone: p.phone, reason: p.reason, at: p.at))
    }
    private var next: Int64 { (rows.map(\.number).max() ?? 0) + 1 }

    /// Adds the place now; a row that is the same place goes, so a place is listed once, newest. Gives an undo that puts the list back.
    @discardableResult func add(_ p: NotForMe.Place, now: Date = .now) -> () -> Void {
        let gone = rows.filter { NotForMe.same($0.place, p) }
        let was = gone.map(\.place)
        gone.forEach(context.delete)
        let id = next
        insert(NotForMe.Place(name: p.name.trimmingCharacters(in: .whitespacesAndNewlines), address: p.address.trimmingCharacters(in: .whitespacesAndNewlines), host: NotForMe.host(p.host),
                              phone: p.phone.trimmingCharacters(in: .whitespacesAndNewlines), reason: p.reason.trimmingCharacters(in: .whitespacesAndNewlines), at: Int64(now.milliseconds)), number: id)
        try? context.save()
        return {
            rows.filter { $0.number == id }.forEach(context.delete)
            for w in was { insert(w, number: w.id) }
            try? context.save()
        }
    }

    /// Suggest again: takes out every row that is `p`. Gives an undo that lists them again.
    @discardableResult func remove(_ p: NotForMe.Place) -> () -> Void {
        let gone = rows.filter { $0.number == p.id && p.id != 0 || NotForMe.same($0.place, p) }
        let was = gone.map(\.place)
        gone.forEach(context.delete)
        try? context.save()
        return {
            for w in was { insert(w, number: w.id) }
            try? context.save()
        }
    }

    /// What a backup holds, in the fields of the Android app.
    var copy: [BackupDoc.Unsuggested] { rows.map { .init(id: Int($0.number), name: $0.name, address: $0.address, host: $0.host, phone: $0.phone, reason: $0.reason, at: Int($0.at)) } }

    /// The list of a backup in the place of the phone's.
    func replace(_ list: [BackupDoc.Unsuggested]) {
        rows.forEach(context.delete)
        for (i, u) in list.enumerated() {
            insert(NotForMe.Place(name: u.name, address: u.address ?? "", host: u.host ?? "", phone: u.phone ?? "", reason: u.reason ?? "", at: Int64(u.at)), number: Int64(list.count - i))
        }
        try? context.save()
    }
}
