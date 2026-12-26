import Foundation

/// What the person picked from the mailbox and where it went, so that Undo takes back exactly that.
struct MailsAdded {
    var put = 0, earlier = 0, had = 0, orders = 0, note = "", undo: [() -> Void] = []
    /// The numbers of the mails that went into the folder itself.
    var ids: [Int] = []
    static let notRead = "Your server did not answer, so no order was looked for."

    var any: Bool { !undo.isEmpty }
    var line: String {
        let head = orders > 0 ? (orders == 1 ? "Added 1 order" : "Added \(orders) orders") : put == 0 && had > 0 ? "Already in this folder" : MailPick.added(put)
        return head + (earlier > 0 ? " and \(earlier) earlier in the thread" : "") + (note.isEmpty ? "" : ". \(note)")
    }

    /// Puts the `picked` mails into `f`, one after the other. In Your shopping one that is an order becomes an order, and in Your bills the server
    /// looks for the bill in it. What is in already when one fails stays.
    static func into(_ app: AppModel, _ f: Folder, _ picked: [(box: Int, mail: Mail)]) async throws -> MailsAdded {
        var a = MailsAdded(), ordered = Set<Int>()
        let boxes = Dictionary(app.mail.desk.boxes().map { ($0.id, $0) }) { a, _ in a }
        if app.store.shopPage(for: f.id)?.isShopping == true {
            for (i, p) in picked.enumerated() {
                guard let box = boxes[p.box] else { continue }
                do { if let undo = try await app.shop.orderOf(box, p.mail) { ordered.insert(i); a.put += 1; if undo.isNew { a.orders += 1 }; a.undo.append(undo.back) } }
                catch is CancellationError { throw CancellationError() } catch { a.note = notRead; break }
            }
        }
        for (i, p) in picked.enumerated() where !ordered.contains(i) {
            guard let box = boxes[p.box] else { continue }
            let work = app.folders.work, r = f.isBills ? try await work.addBillMail(f, box, p.mail) : try await work.addMail(f, box, p.mail)
            if r.status == .already { a.had += 1; continue }
            let ids = [r.mail.id] + r.threadMails.map(\.id), old = r.oldMail.map { [$0] } ?? []
            a.put += 1; a.earlier += r.threadMails.count; a.ids += ids
            a.undo.append { app.folders.word(f) { $0.unadd(f, mailIds: ids, oldMails: old, entryIds: []) } }
        }
        if !ordered.isEmpty { app.shop.bump() }
        return a
    }
}

extension ShopDesk {
    /// Reads one mail that the person added. When it is an order it goes into that order, or into a new one, and Undo takes it out again.
    /// Nil when it is none. An error when the server did not answer.
    func orderOf(_ box: Mailbox, _ m: Mail) async throws -> (isNew: Bool, back: () -> Void)? {
        guard let (shopping, _) = app.store.shoppingFolder() else { return nil }
        var fm = ShopGate.judged(Self.folderMail(box, m))
        fm.id = 1
        if fm.own || fm.failed { return nil }
        guard let raw = try await readOrder(fm), let answer = OrderRead.decode(raw), !OrderRead.isBooking(answer), answer.kind.lowercased() != "alert" else { return nil }
        let before = app.store.orderPages(parent: shopping.id), had = Dictionary(before.map { ($0.0.id, Set($0.0.mails.map(\.id))) }) { a, _ in a }
        // One that is in an order already is there.
        if !m.id.isBlank, before.contains(where: { $0.0.mails.contains { $0.messageId == m.id } }) { return (false, {}) }
        let checked = OrderFit.carrierChecked(sender: fm.sender, text: fm.text, failed: fm.failed, orders: ShopLook.fitOrders(before))
        let accepted = OrderRead.accept(text: fm.text, sender: fm.sender, sentAt: fm.at, answer: answer, mailId: fm.id, carrierChecked: checked)
        guard applyLookMail(fm, accepted: accepted, answer: answer, start: .now) else { return nil }
        for (o, _) in app.store.orderPages(parent: shopping.id) {
            guard let old = had[o.id] else { return (true, { [weak self] in _ = self?.removeOrder(o) }) }
            let new = o.mails.map(\.id).filter { !old.contains($0) }
            if !new.isEmpty { return (false, { [weak self] in self?.app.folders.word(o) { $0.unadd(o, mailIds: new, oldMails: [], entryIds: []) } }) }
        }
        return nil
    }
}
