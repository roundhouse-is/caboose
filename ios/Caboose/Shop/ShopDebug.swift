import Foundation
import SwiftData

#if DEBUG
/// Debug launch seeds for Your shopping screenshots and UI tests (`CABOOSE_SEED_SHOP`).
@MainActor
enum ShopDebug {
    static var giftCalendarsSeed: [GiftCalendarInfo]?
    static var giftEventsSeed: [GiftDays.Event]?
    static var seed: String? {
        ProcessInfo.processInfo.environment["CABOOSE_SEED_SHOP"].flatMap { $0.isEmpty ? nil : $0 }
    }

    static func apply(_ app: AppModel, router: Router) {
        guard let mode = seed else { return }
        app.shop.skipAutoCheck = true
        giftCalendarsSeed = nil
        giftEventsSeed = nil
        for g in app.store.allShopGifts { app.store.context.delete(g) }
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false
        app.greeting = false
        app.states.set(url, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: url))
        app.states.set(url, link: .ok)
        app.settings.saidIn = app.settings.spoken
        if let look = ProcessInfo.processInfo.environment["CABOOSE_SEED_THEME"]?.lowercased(),
           let l = Settings.Look(rawValue: look) {
            app.settings.look = l
        }

        for b in app.mail.all { app.mail.remove(b) }
        let box = Mailbox("alex@example.com", Provider(name: "Example", imap: "imap.example", smtp: "smtp.example"), user: "alex@example.com")
        _ = try? app.mail.keep(box, "pass")

        let now = Date.now
        let today = Day(now, .current)

        if let status = readingStatus(mode) {
            let shopping = app.shop.openOrCreateShopping()
            if mode != "read_nothing_found" {
                _ = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            }
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            FolderReadStatus.shared.set(shopping.id, status)
            try? app.store.context.save()
            router.path = [.folder(shopping.id)]
            return
        }
        if mode == "mailbox_choice" {
            for b in app.mail.all { app.mail.remove(b) }
            _ = try? app.mail.keep(Mailbox("lena.hartwig@mail.example", Providers.gmail), "pass")
            _ = try? app.mail.keep(Mailbox("lena@posteo.example", Provider(name: "Posteo", imap: "i", smtp: "s")), "pass")
            _ = try? app.mail.keep(Mailbox("l.hartwig@work.example", Provider(name: "Outlook", imap: "i", smtp: "s")), "pass")
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 0 }
            shopping.setBoxes([])
            try? app.store.context.save()
            router.path = [.folder(shopping.id)]
            return
        }

        if ShopDebugFood.apply(mode, app, router: router) { return }
        if ShopDebugGift.apply(mode, app, router: router) { return }

        switch mode {
        case "start":
            router.path = [.newFolder]

        case "empty":
            let shopping = app.shop.openOrCreateShopping()
            router.path = [.folder(shopping.id)]

        case "find", "find_keeping":
            let shopping = app.shop.openOrCreateShopping()
            app.shop.findResult = ShopDesk.FindResult(
                orders: [
                    .init(id: "vw", shopName: "Voltwerk", shopDomain: "voltwerk.example", number: "VW-418833", firstItem: "Halden Arc 7700 16 GB", orderedDay: today.plus(days: -3), mails: makeMails(3, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: now), entries: [], sure: true),
                    .init(id: "fb", shopName: "Fjellbrook", shopDomain: "fjellbrook.example", number: "FB-20931", firstItem: "Merino socks, 3 pairs", orderedDay: today.plus(days: -8), mails: makeMails(2, sender: "orders@fjellbrook.example", name: "Fjellbrook", subject: "Order FB-20931", at: now.addingTimeInterval(-86_400 * 5)), entries: [], sure: true),
                    .init(id: "bh", shopName: "Bytehaus", shopDomain: "bytehaus.example", number: "BH-90211", firstItem: "Tern NV2 2 TB", orderedDay: today.plus(days: -12), mails: makeMails(2, sender: "orders@bytehaus.example", name: "Bytehaus", subject: "Order BH-90211", at: now.addingTimeInterval(-86_400 * 9)), entries: [], sure: true),
                    .init(id: "kh", shopName: "Kornhaus", shopDomain: "kornhaus.example", number: "", firstItem: "Espresso beans 1 kg", orderedDay: today.plus(days: -5), mails: makeMails(1, sender: "shop@kornhaus.example", name: "Kornhaus", subject: "Payment received", at: now.addingTimeInterval(-86_400 * 5 - 1_800)), entries: [], sure: false),
                ],
                mailCount: 8
            )
            if mode == "find_keeping" { app.shop.keepingFound = 3 }
            router.path = [.folder(shopping.id)]

        // Three kept orders that are one, from before mails of one order were joined: they merge when the folder opens.
        case "merged":
            let shopping = app.shop.openOrCreateShopping()
            _ = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            for (days, subject, step) in [(4.0, "Order confirmed", "ordered"), (3.9, "Payment received", "paid"), (2.0, "Your order is packed", "packed")] {
                let at = now.addingTimeInterval(-86_400 * days)
                var m = FolderMail(id: 1, box: 1, uid: Int(days * 10), sender: "shop@kornhaus.example", name: "Kornhaus", subject: subject, at: at, text: "\(subject)\nEspresso beans 1 kg, 1 x 18.90 EUR")
                m.place = .inside
                m.read = true
                m.readAt = at
                let e = FolderEntry(id: 1, kind: .stage, value: step, quote: subject, mail: 1, at: at)
                app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Kornhaus", shopDomain: "kornhaus.example", orderNumber: "", firstItem: "Espresso beans 1 kg", mails: [m], entries: [e], foundAt: nil)
            }
            router.path = [.folder(shopping.id)]

        case "paypal", "watch_ends":
            if ProcessInfo.processInfo.environment["CABOOSE_SEED_SHOP"] == "watch_ends" {
                var asked = 0
                // Both searches of the first try are refused; after that nothing is found. No page can be drawn.
                app.find = { _ in asked += 1; if asked <= 2 { throw SearchRefused() }; return WebFound(hits: []) }
                app.shop.draw = { _ in nil }
            }
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            let at = now.addingTimeInterval(-86_400)
            var m = FolderMail(id: 1, box: 1, uid: 90, sender: "service@paypal.example", name: "service@paypal.example", subject: "Receipt for your payment", at: at, text: "You paid 89.00 EUR.\nGamma SSD 2 TB")
            m.place = .inside
            m.read = true
            m.readAt = at
            let entries = [
                FolderEntry(id: 1, kind: .stage, value: "paid", quote: "Receipt for your payment", mail: 1, at: at),
                FolderEntry(id: 2, kind: .money, label: "paid", words: "PayPal", value: "89.00 EUR", quote: "You paid 89.00 EUR.", mail: 1, at: at),
            ]
            app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "", shopDomain: "", orderNumber: "", firstItem: "Gamma SSD 2 TB", mails: [m], entries: entries, foundAt: nil)
            router.path = [.folder(shopping.id)]

        case "folder":
            let shopping = app.shop.openOrCreateShopping()
            _ = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            _ = seedFjellbrookDelivered(app, shoppingId: shopping.id, now: now, returnInDays: 3)
            _ = seedBytehausOrder(app, shoppingId: shopping.id, now: now)
            let w1 = seedTernWatch(app, shoppingId: shopping.id, now: now)
            _ = seedJacketWatch(app, shoppingId: shopping.id, now: now)
            let deal = ShopDeal(watchId: w1.id, priceId: 15, cents: 8490, at: now, toldAt: now, verdict: "lowest")
            app.store.context.insert(deal)
            try? app.store.context.save()
            router.path = [.folder(shopping.id)]

        case "relay":
            // A trip folder with two invented car rental mails that a relay brought, for the mail screens (`MailShotsUITests`).
            // No mailbox, and just looked at: the mails came by forward, and no look fails with a bar.
            for b in app.mail.all { app.mail.remove(b) }
            // The dates of the Android fixtures `relay-rentacar-*.eml`: 1 December 09:12 and 21 December 08:30, UTC.
            let booked = Date(timeIntervalSince1970: 1796116320), soon = Date(timeIntervalSince1970: 1797841800)
            let trip = Folder(name: "Trip", at: booked)
            trip.given = "Townname Trip December 2026"
            trip.state = .kept
            trip.checked = .now
            trip.said = "Your rental car is booked: pick-up on Sunday 27 December at Rentacar Example Townname Station, return on Sunday 3 January."
            app.store.context.insert(trip)
            app.store.number(trip)
            var m1 = FolderMail(id: trip.numbered(), box: 1, uid: 1, sender: "reply@rentacar.example", name: "Rentacar Example", subject: "Your booking 4400112233 is confirmed", at: booked,
                text: "Your car is booked\n\nHello Alex Example,\n\nThank you for your booking. Your booking number is 4400112233.\n\nPick-up: Sunday, 27 December 2026, 11:00, Rentacar Example Townname Station, Station Road 1, 12345 Townname\nReturn: Sunday, 3 January 2027, 09:00, Rentacar Example Townname Station")
            m1.place = .inside; m1.read = true; m1.filed = .now
            var m2 = FolderMail(id: trip.numbered(), box: 1, uid: 2, sender: "reply@rentacar.example", name: "Rentacar", subject: "Pick-up soon: booking 4400112233", at: soon,
                text: "Hello Alex Example,\n\nYour pick-up for booking 4400112233 is in a few days.\n\nPick-up: Sunday, 27 December 2026, 10:00, Rentacar Example Townname Station\nReturn: Sunday, 3 January 2027, 09:00, Rentacar Example Townname Station")
            m2.place = .inside; m2.read = true; m2.filed = .now
            trip.mails = [m1, m2]
            let leg = Leg(type: Leg.car, name: "Rentacar Example", booking: "4400112233", data: true)
            var car = FolderEntry(kind: .plan, words: "Car from Rentacar Example", value: "2026-12-27T10:00", quote: "Pick-up: Sunday, 27 December 2026, 11:00", mail: m1.id, at: booked)
            car.id = trip.numbered(); car.plan = leg.text
            trip.entries = [car]
            try? app.store.context.save()
            router.path = [.folder(trip.id)]

        case "mailcar", "mailhotel":
            // One kept mail with its look, a card of entries and a booking whose time differs from its words, for `MailPageUITests`.
            for b in app.mail.all { app.mail.remove(b) }
            let car = mode == "mailcar", at = Date(timeIntervalSince1970: 1796116320)
            let html = car ? #"""
<html><body>
<div style="font-size:11px"><a href="https://rentacar.example/view">View this mail in your browser</a></div>
<h1>Your booking 4400112233 is confirmed</h1>
<p>Hello Mara, thank you for booking with Rentacar Example. Your car is reserved.</p>
<table><tr><td>Booking number:</td><td>4400112233</td></tr><tr><td>Pick-up:</td><td>Sun 27 Dec 2026, 11:00 at Example Airport Station</td></tr>
<tr><td>Return:</td><td>Sun 3 Jan 2027, 09:00</td></tr><tr><td>Car:</td><td>Compact, manual</td></tr><tr><td>Total price:</td><td>312.40 EUR, paid</td></tr></table>
<p>Free cancellation until 24 December 2026, 18:00.</p>
<p>Please bring your driving licence and a credit card in the name of the driver.</p>
<p><a href="https://rentacar.example/manage?id=88a1">Manage booking</a></p>
<div><a href="https://rentacar.example/unsub">Unsubscribe</a> | <a href="https://rentacar.example/privacy">Privacy policy</a></div>
<p style="font-size:11px">Rentacar Example GmbH, Musterstrasse 1, 12345 Exampletown</p>
<p style="font-size:11px">(c) 2026 Rentacar Example GmbH. All rights reserved.</p></body></html>
"""# : #"""
<html><body>
<h1>Your stay at Hotel Example is booked</h1>
<p>Dear Mara, we look forward to welcoming you.</p>
<table><tr><td>Reservation:</td><td>HX-5521-88</td></tr><tr><td>Check-in:</td><td>Fri 8 Jan 2027, from 15:00</td></tr>
<tr><td>Check-out:</td><td>Sun 10 Jan 2027, by 11:00</td></tr><tr><td>Room:</td><td>Double room, breakfast included</td></tr><tr><td>Total:</td><td>268.00 EUR</td></tr></table>
<p>Free cancellation until 6 January 2027, 18:00. After that the first night is charged.</p>
<p>Reception is open day and night. Hotel Example, Beispielweg 5, 54321 Sampletown, +49 30 5550142.</p>
<div><a href="https://hotel.example/unsub">Unsubscribe</a> | <a href="https://hotel.example/privacy">Privacy policy</a></div>
<p style="font-size:11px">(c) 2026 Hotel Example AG</p></body></html>
"""#
            let trip = Folder(name: "Trip", at: at)
            trip.given = car ? "Car to Exampletown" : "Stay in Sampletown"
            trip.state = .kept; trip.checked = .now; trip.said = Folder.none
            app.store.context.insert(trip)
            app.store.number(trip)
            var m = FolderMail(id: trip.numbered(), box: 1, uid: 1, sender: car ? "service@rentacar.example" : "service@hotel.example", name: car ? "Rentacar Example" : "Hotel Example",
                subject: car ? "Your booking 4400112233 is confirmed" : "Your stay at Hotel Example is booked", at: at, text: MailText.seen(html))
            m.look = MailLook.encode(MailLook.of(html))
            m.place = .inside; m.read = true; m.filed = .now
            trip.mails = [m]
            func entry(_ kind: FolderEntry.Kind, _ value: String, _ quote: String, label: String = "", plan: String = "") -> FolderEntry {
                var e = FolderEntry(kind: kind, label: label, value: value, quote: quote, mail: m.id, at: at); e.id = trip.numbered(); e.plan = plan.isEmpty ? nil : plan; return e
            }
            let leg = car
                ? Leg(type: Leg.car, name: "Rentacar Example", booking: "4400112233", from: TripSpot(name: "Example Airport Station", address: "Flughafenallee 1, 12345 Exampletown", phone: "+49 30 5550100"), end: "2027-01-03T09:00", data: true)
                : Leg(type: Leg.stay, name: "Hotel Example", booking: "HX-5521-88", from: TripSpot(name: "Hotel Example", address: "Beispielweg 5, 54321 Sampletown", phone: "+49 30 5550142"), end: "2027-01-10T11:00", data: true)
            trip.entries = car ? [
                entry(.plan, "2026-12-27T10:00", "Pick-up: Sun 27 Dec 2026, 11:00", plan: leg.text),
                entry(.money, "312.40 EUR", "Total price: 312.40 EUR, paid", label: "Price"),
                entry(.deadline, "2026-12-24T18:00", "Free cancellation until 24 December 2026, 18:00", label: "Free cancellation")] : [
                entry(.plan, "2027-01-08T15:00", "Check-in: Fri 8 Jan 2027, from 15:00", plan: leg.text),
                entry(.money, "268.00 EUR", "Total: 268.00 EUR", label: "Price"),
                entry(.deadline, "2027-01-06T18:00", "Free cancellation until 6 January 2027, 18:00", label: "Free cancellation")]
            try? app.store.context.save()
            router.path = [.folder(trip.id)]

        case "order":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            router.path = [.folder(order.id)]

        case "order_paid", "order_track":
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            let at = Calendar.current.date(bySettingHour: 18, minute: 40, second: 0, of: now.addingTimeInterval(-86_400)) ?? now
            var m = FolderMail(id: 1, box: 1, uid: 91, sender: "service@paywell.example", name: "Paywell", subject: "Receipt for your payment", at: at,
                               text: "You paid 1.350,00 € to Marktfeld.\nLumen Kettle K2, condition: new\nQuantity: 1\nAmount: 1.344,00 €\nDelivery: 6,00 €\n")
            m.place = .inside
            m.read = true
            m.readAt = at
            let entries = [
                FolderEntry(id: 1, kind: .stage, value: "paid", quote: "You paid 1.350,00 € to Marktfeld.", mail: 1, at: at),
                FolderEntry(id: 2, kind: .item, label: "1", words: "Lumen Kettle K2", value: "1.344,00 €", quote: "1.344,00 €", mail: 1, at: at),
                FolderEntry(id: 3, kind: .money, label: "delivery", value: "6,00 €", quote: "6,00 €", mail: 1, at: at),
                FolderEntry(id: 4, kind: .money, label: "paid", words: "Paywell", value: "1.350,00 €", quote: "1.350,00 €", mail: 1, at: at),
            ]
            let order = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "", firstItem: "Lumen Kettle K2", mails: [m], entries: entries, foundAt: nil)
            if mode == "order_track" { app.shop.tracking = order.id }
            router.path = [.folder(order.id)]

        case "order_more":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            var invoice = FolderMail()
            invoice.id = order.numbered()
            invoice.subject = "Invoice VW-418833.pdf"
            invoice.paper = .mail
            invoice.part = 1
            invoice.text = "Invoice\nOrder VW-418833\nHalden Arc 7700 16 GB graphics card, 1 x 549.00 EUR\nTotal paid: 554.90 EUR"
            invoice.place = .inside
            invoice.at = now.addingTimeInterval(-86_400 * 3)
            invoice.read = true
            invoice.readAt = now
            invoice.filed = now
            order.mails = order.mails + [invoice]
            let tracked = Folder(name: order.shown, at: now.addingTimeInterval(-86_400 * 2))
            tracked.state = .kept
            app.store.context.insert(tracked)
            app.store.number(tracked)
            if let p = app.store.shopPage(for: order.id) { p.trackId = tracked.id }
            order.checked = now
            try? app.store.context.save()
            router.path = [.folder(order.id)]

        case "asked":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: today.plus(days: -2).iso, expectedTo: today.plus(days: -1).iso)
            if let p = app.store.shopPage(for: order.id) { p.lateAt = now }
            try? app.store.context.save()
            router.path = [.folder(order.id)]

        case "noreply":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: today.plus(days: -2).iso, expectedTo: today.plus(days: -1).iso)
            order.mails = order.mails.map { m in
                guard !m.own, !m.isPaper, m.sender.hasSuffix("voltwerk.example") else { return m }
                var c = m
                c.sender = "no-reply@voltwerk.example"
                c.replyTo = nil
                return c
            }
            try? app.store.context.save()
            router.path = [.timetable]

        case "delivered":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedFjellbrookDelivered(app, shoppingId: shopping.id, now: now, returnInDays: 3)
            router.path = [.folder(order.id)]

        case "chat":
            let chat = Chat(title: "Voltwerk order", system: "")
            app.store.context.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Where is my Voltwerk order VW-418833?")
            user.chat = chat
            user.created = now.addingTimeInterval(-60)
            app.store.context.insert(user)
            let reply = Entry(order: 1, role: .assistant, text: "Your Halden Arc 7700 16 GB order VW-418833 is packed at Voltwerk and ready for dispatch with Parcelway (PW 0148 2271 9935). Expected delivery is Mon 21 to Wed 23 Dec.")
            reply.chat = chat
            reply.created = now.addingTimeInterval(-30)
            app.store.context.insert(reply)
            try? app.store.context.save()

            let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: now, text: "Order VW-418833\nHalden Arc 7700 16 GB, 1 x 549.00 EUR\nStatus: Packed and ready for dispatch")
            let entries: [FolderEntry] = [
                FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: now),
                FolderEntry(id: 2, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB", mail: 1, at: now),
                FolderEntry(id: 3, kind: .stage, value: "packed", quote: "Packed and ready for dispatch", mail: 1, at: now),
            ]
            app.shop.chatOffers.put(
                chatId: chat.id,
                answerId: reply.id,
                shopName: "Voltwerk",
                shopDomain: "voltwerk.example",
                orderNumber: "VW-418833",
                firstItem: "Halden Arc 7700 16 GB",
                mails: [mail],
                entries: entries,
                existingFolderId: nil
            )
            router.open(router.model(chat))

        case "draft":
            let shopping = app.shop.openOrCreateShopping()
            app.shop.seedWatchDraft = AddWatchSheet.Draft(
                title: "Tern NV2 2 TB",
                host: "bytehaus.example",
                url: "https://bytehaus.example/p/tern-nv2-2tb",
                offer: PriceRead.Offer(cents: 10490, currency: "EUR", deliveryCents: 490, listCents: -1, title: "Tern NV2 2 TB"),
                markCents: 9000
            )
            router.path = [.folder(shopping.id)]

        case "deal":
            let shopping = app.shop.openOrCreateShopping()
            let watch = seedTernWatch(app, shoppingId: shopping.id, now: now)
            let deal = ShopDeal(watchId: watch.id, priceId: 15, cents: 8490, at: now, toldAt: now, verdict: "lowest")
            app.store.context.insert(deal)
            try? app.store.context.save()
            router.spotDeal = deal.id
            router.path = [.folder(shopping.id)]

        case "turn":
            let shopping = app.shop.openOrCreateShopping()
            _ = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: today.iso, expectedTo: today.iso)
            _ = seedFjellbrookDelivered(app, shoppingId: shopping.id, now: now, returnInDays: 3)
            let watch = seedTernWatch(app, shoppingId: shopping.id, now: now)
            let deal = ShopDeal(watchId: watch.id, priceId: 15, cents: 8490, at: now, toldAt: now, verdict: "lowest")
            app.store.context.insert(deal)
            try? app.store.context.save()
            router.path = [.timetable]

        case "late":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: today.plus(days: -2).iso, expectedTo: today.plus(days: -1).iso)
            if let p = app.store.shopPage(for: order.id) { p.missingAt = now }
            _ = seedCustomsOrder(app, shoppingId: shopping.id, now: now, today: today)
            try? app.store.context.save()
            router.path = [.timetable]

        case "chat_card":
            let shopping = app.shop.openOrCreateShopping()
            let order = seedVoltwerkOrder(app, shoppingId: shopping.id, now: now, expectedFrom: "2026-12-21", expectedTo: "2026-12-23")
            let chat = Chat(title: "Voltwerk order", system: "")
            app.store.context.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Where is my Voltwerk order VW-418833?")
            user.chat = chat
            user.created = now.addingTimeInterval(-60)
            app.store.context.insert(user)
            let reply = Entry(order: 1, role: .assistant, text: "Your Halden Arc 7700 16 GB order VW-418833 is packed at Voltwerk and ready for dispatch with Parcelway (PW 0148 2271 9935).")
            reply.chat = chat
            reply.created = now.addingTimeInterval(-30)
            app.store.context.insert(reply)
            try? app.store.context.save()
            let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833 packed", at: now, text: "Order VW-418833\nHalden Arc 7700 16 GB, 1 x 549.00 EUR\nStatus: Packed and ready for dispatch\nParcel number: PW 0148 2271 9935\nTrack it here: https://parcelway.example/track?parcel=PW014822719935")
            let carrierMail = FolderMail(id: 2, box: 1, uid: 2, sender: "news@parcelway.example", name: "Parcelway", subject: "Parcel PW 0148 2271 9935", at: now, text: "Parcelway has your parcel PW 0148 2271 9935.\nTrack it here: https://parcelway.example/track?parcel=PW014822719935")
            let entries: [FolderEntry] = [
                FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: now),
                FolderEntry(id: 2, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB", mail: 1, at: now),
                FolderEntry(id: 3, kind: .stage, value: "packed", quote: "Packed and ready for dispatch", mail: 1, at: now),
                FolderEntry(id: 4, kind: .number, label: "tracking", value: "PW 0148 2271 9935", quote: "PW 0148 2271 9935", mail: 1, at: now, who: "Parcelway"),
            ]
            app.shop.chatOffers.put(
                chatId: chat.id,
                answerId: reply.id,
                shopName: "Voltwerk",
                shopDomain: "voltwerk.example",
                orderNumber: "VW-418833",
                firstItem: "Halden Arc 7700 16 GB",
                mails: [mail, carrierMail],
                entries: entries,
                existingFolderId: order.id
            )
            router.open(router.model(chat))

        case "waiting", "waiting_row", "waiting_page":
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            let at = Moment(today, 14 * 60 + 5).date(.current)
            let mails = [FolderPapers.added(.shared, "receipt.png", PaperFile(name: "receipt.png", kind: "image/png", size: 68), now: at)]
            let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Receipt", shopDomain: "", orderNumber: "", firstItem: "", mails: mails, entries: [], foundAt: nil)
            folder.said = Folder.none
            app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: folder.id, key: "seed-waiting", since: at, failures: 0, nextAt: .now.addingTimeInterval(86_400)))
            try? app.store.context.save()
            router.path = mode == "waiting_page" ? [.folder(folder.id)] : [.folder(shopping.id)]
        case "receipt":
            let shopping = app.shop.openOrCreateShopping()
            let at = Moment(today.plus(days: -1), 12 * 60).date(.current)
            var paper = FolderMail()
            paper.id = 1
            paper.subject = "Receipt"
            paper.paper = .camera
            paper.place = .inside
            paper.byPerson = true
            paper.at = at
            paper.text = "Kornhaus GmbH\nReceipt\n18 December 2026\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\nPaid by card ending 4417\nThank you.\n"
            paper.filed = at
            paper.read = true
            paper.readAt = at
            if let png = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="),
               let file = try? FolderFiles.put(app.store, png, "image/png") {
                paper.file = file
            }
            let stageAt = Moment(today.plus(days: -1), 0).date(.current)
            let entries: [FolderEntry] = [
                FolderEntry(id: 1, kind: .stage, words: "Your receipt", value: "received", quote: "Your receipt", mail: 1, at: stageAt),
                FolderEntry(id: 2, kind: .item, label: "1", words: "Desk lamp", value: "24.90 EUR", quote: "Desk lamp, 1 x 24.90 EUR", mail: 1, at: at),
                FolderEntry(id: 3, kind: .money, label: "paid", words: "card ending 4417", value: "24.90 EUR", quote: "Total 24.90 EUR", mail: 1, at: at),
            ]
            let folder = app.shop.createOrderFolder(
                shoppingId: shopping.id,
                shopName: "Kornhaus",
                shopDomain: "",
                orderNumber: "",
                firstItem: "Desk lamp",
                mails: [paper],
                entries: entries,
                foundAt: nil
            )
            folder.said = Folder.none
            try? app.store.context.save()
            router.path = [.folder(folder.id)]

        // The page of a camera paper, a carrier's customer receipt: read on the phone upright, read by the server, or too poorly to show.
        case "paper_turned", "paper_server", "paper_poor":
            let shopping = app.shop.openOrCreateShopping()
            let at = Moment(today.plus(days: -1), 12 * 60).date(.current)
            var paper = FolderMail()
            paper.id = 1; paper.subject = "Customer receipt"; paper.paper = .camera; paper.place = .inside; paper.byPerson = true; paper.at = at
            paper.text = mode == "paper_poor" ? "" : "Paketdienst Beispiel GmbH\nKundenbeleg Nummer 4711\nAbsender Muster Handel\nEmpfaenger Erika Beispiel\nGewicht 2,4 kg\nZustellung Donnerstag 14 Uhr\nEntgelt Paket 5,90 EUR\nSumme 5,90 EUR\n"
            paper.filed = at; paper.read = true; paper.readAt = at
            paper.reader = mode == "paper_poor" ? .poor : mode == "paper_server" ? .server : .phone
            let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Beispiel", shopDomain: "", orderNumber: "", firstItem: "Parcel", mails: [paper], entries: [], foundAt: nil)
            folder.said = Folder.none
            try? app.store.context.save()
            router.path = [.folder(folder.id), .mail(FolderPlace(folder: folder.id, mail: 1))]

        case "share":
            let c = ChatModel(app)
            c.draft = "https://bytehaus.example/p/tern-nv2-2tb"
            c.sharedLink = "https://bytehaus.example/p/tern-nv2-2tb"
            router.open(c)

        case "shops":
            let shopping = app.shop.openOrCreateShopping()
            let picks = [
                AddWatchSheet.Draft.Pick(host: "pixelmarkt.example", url: "https://pixelmarkt.example/tern-nv2", title: "Tern NV2 2 TB", offer: PriceRead.Offer(cents: 9900, currency: "EUR", deliveryCents: -1, listCents: -1, title: "Tern NV2 2 TB")),
                AddWatchSheet.Draft.Pick(host: "bytehaus.example", url: "https://bytehaus.example/p/tern-nv2-2tb", title: "Tern NV2 2 TB", offer: PriceRead.Offer(cents: 10490, currency: "EUR", deliveryCents: 0, listCents: -1, title: "Tern NV2 2 TB")),
                AddWatchSheet.Draft.Pick(host: "datamax.example", url: "https://datamax.example/tern-nv2-2tb", title: "Tern NV2 2 TB", offer: PriceRead.Offer(cents: 10900, currency: "EUR", deliveryCents: 490, listCents: -1, title: "Tern NV2 2 TB")),
            ]
            app.shop.seedWatchDraft = AddWatchSheet.Draft(title: "Tern NV2 2 TB", host: picks[0].host, url: picks[0].url, offer: picks[0].offer, markCents: 9000, picks: picks, name: "Tern NV2 2 TB")
            router.path = [.folder(shopping.id)]

        case "group":
            let shopping = app.shop.openOrCreateShopping()
            let w1 = seedTernWatch(app, shoppingId: shopping.id, now: now)
            w1.groupId = w1.id
            let lastIndex = w1.prices.count - 1
            w1.prices = w1.prices.enumerated().map { idx, p in
                var p = p
                if idx == lastIndex { p.stated30Cents = 9990 }
                return p
            }
            let w2 = ShopWatch(folderId: shopping.id, url: "https://bytehaus.example/p/tern-nv2-2tb", host: "bytehaus.example", title: "Tern NV2 2 TB", currency: "EUR", markCents: 9000, state: "on", createdAt: now.addingTimeInterval(-86_400 * 12), checkedAt: now, groupId: w1.id)
            w2.prices = [ShopPrice(id: 1, at: now, cents: 10490, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
            let w3 = ShopWatch(folderId: shopping.id, url: "https://datamax.example/tern-nv2-2tb", host: "datamax.example", title: "Tern NV2 2 TB", currency: "EUR", markCents: 9000, state: "on", createdAt: now.addingTimeInterval(-86_400 * 11), checkedAt: now, groupId: w1.id)
            w3.prices = [ShopPrice(id: 1, at: now, cents: 10900, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
            app.store.context.insert(w2); app.store.context.insert(w3)
            let alert = ShopAlert(watchId: w1.id, mailKey: "seed-group-alert", sender: "alerts@idealo.example", title: "Your price alarm: Tern NV2 SSD 2TB now 84.90 EUR", currency: "EUR", state: "yes", cents: 8490, at: now.addingTimeInterval(-120))
            app.store.context.insert(alert)
            var list = w1.prices
            list.append(ShopPrice(id: (list.map(\.id).max() ?? 0) + 1, at: alert.at, cents: 8490, deliveryCents: 0, listCents: -1, currency: "EUR", source: "mail", stated30Cents: -1, ref: "seed-group-alert"))
            w1.prices = list
            try? app.store.context.save()
            router.spotWatch = w1.id
            router.path = [.folder(shopping.id)]

        case "piece":
            let shopping = app.shop.openOrCreateShopping()
            let ordered = Moment(Day("2026-03-03")!, 10 * 60).date(.current)
            var mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@fjellbrook.example", name: "Fjellbrook", subject: "Order FB-55102", at: ordered, text: "Order number: FB-55102\nMerino socks, 6 pairs, 6 x 5.83 EUR\nTotal 34.98 EUR")
            mail.place = .inside; mail.number = "FB-55102"; mail.read = true
            let entries: [FolderEntry] = [
                FolderEntry(id: 1, kind: .number, label: "order", value: "FB-55102", quote: "FB-55102", mail: 1, at: ordered),
                FolderEntry(id: 2, kind: .item, label: "6", words: "Merino socks, 6 pairs", value: "34.98 EUR", quote: "Merino socks, 6 pairs, 6 x 5.83 EUR", mail: 1, at: ordered),
                FolderEntry(id: 3, kind: .stage, value: "ordered", quote: "Order number: FB-55102", mail: 1, at: ordered),
            ]
            let order = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Fjellbrook", shopDomain: "fjellbrook.example", orderNumber: "FB-55102", firstItem: "Merino socks, 6 pairs", mails: [mail], entries: entries, foundAt: nil)
            order.said = Folder.none
            let w = ShopWatch(folderId: shopping.id, url: "https://fjellbrook.example/trail-merino-6", host: "fjellbrook.example", title: "Merino socks", currency: "EUR", markCents: -1, state: "on", createdAt: now.addingTimeInterval(-86_400 * 4), checkedAt: now, orderId: order.id, pieces: 6, unit: "pair")
            w.prices = [ShopPrice(id: 1, at: now, cents: 2490, deliveryCents: 490, listCents: -1, currency: "EUR", source: "page")]
            app.store.context.insert(w)
            try? app.store.context.save()
            router.spotWatch = w.id
            router.path = [.folder(shopping.id)]

        case "alert":
            let shopping = app.shop.openOrCreateShopping()
            let w = ShopWatch(folderId: shopping.id, url: "https://pixelmarkt.example/tern-nv2", host: "pixelmarkt.example", title: "Tern NV2 2 TB", currency: "EUR", markCents: 9000, state: "on", createdAt: now.addingTimeInterval(-86_400 * 14), checkedAt: now)
            w.prices = [ShopPrice(id: 1, at: now.addingTimeInterval(-300), cents: 8490, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
            app.store.context.insert(w)
            let alert = ShopAlert(watchId: w.id, mailKey: "seed-alert", sender: "alerts@idealo.example", title: "Your price alarm: Tern NV2 SSD 2TB now 86.49 €", currency: "EUR", state: "asked", cents: 8649, at: now.addingTimeInterval(-3600))
            app.store.context.insert(alert)
            try? app.store.context.save()
            router.path = [.folder(shopping.id)]

        case "listing":
            let chat = Chat(title: "Listing check", system: "")
            app.store.context.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Check this listing: marktplatz.example/a/2231907")
            user.chat = chat; user.created = now.addingTimeInterval(-60)
            app.store.context.insert(user)
            let reply = Entry(order: 1, role: .assistant, text: "I checked the listing for warning signs.")
            reply.chat = chat; reply.created = now.addingTimeInterval(-30)
            app.store.context.insert(reply)
            let note = ShopListingNote(title: "\"Tern NV2 2 TB NEU OVP\"", price: ShopMoney.euro(3900), place: "Harrowmere", host: "marktplatz.example", url: "https://marktplatz.example/a/2231907", lines: [
                .init(level: "Stop", text: "It asks for PayPal Friends: \"nur PayPal Freunde\"."),
                .init(level: "Ask", text: "The seller joined 12 days ago, with no ratings."),
                .init(level: "Seen", text: "A private seller: no 14-day return and no legal guarantee"),
                .init(level: "Seen", text: "Paying outside the marketplace loses its buyer protection"),
            ], at: Int64(now.milliseconds))
            let card = Entry(order: 2, role: .system, kind: .shopListing, text: note.encode())
            card.chat = chat; card.created = now
            app.store.context.insert(card)
            try? app.store.context.save()
            router.open(router.model(chat))

        case "gift_offer":
            app.shop.giftOffers.dismiss(chatId: UUID())
            giftSeeds()
            let chat = Chat(title: "Mia's birthday", system: "")
            app.store.context.insert(chat)
            let user = Entry(order: 0, role: .user, text: "When is Mia's birthday?")
            user.chat = chat; user.created = now.addingTimeInterval(-60)
            app.store.context.insert(user)
            let reply = Entry(order: 1, role: .assistant, text: "Mia's birthday is on Sat 16 Jan.")
            reply.chat = chat; reply.created = now.addingTimeInterval(-30)
            app.store.context.insert(reply)
            try? app.store.context.save()
            app.shop.giftOffers.put(chatId: chat.id, answerId: reply.id)
            app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: SuggestionKind.gifts.rawValue,
                offeredAt: Int64(now.timeIntervalSince1970 * 1000), chatId: chat.id.uuidString, messageId: reply.id.uuidString)
            router.open(router.model(chat))

        case "gift_turn":
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            giftSeeds()
            app.settings.shopGifts = true
            app.settings.giftCalendars = ["1"]
            app.shop.giftEvents = giftEventsSeed ?? []
            try? app.store.context.save()
            router.path = [.timetable]

        case "gift_calendars":
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            giftSeeds()
            app.settings.shopGifts = true
            app.settings.giftCalendars = ["1"]
            app.shop.giftEvents = giftEventsSeed ?? []
            try? app.store.context.save()
            router.path = [.timetable]
            app.shop.showGiftCalendars = true

        case "gift_settings":
            giftSeeds()
            app.settings.shopGifts = true
            app.settings.giftCalendars = ["1"]
            app.shop.giftEvents = giftEventsSeed ?? []
            router.settingsFocus = .shopping
            router.showSettings = true

        case "gift_stopped":
            giftSeeds()
            app.settings.shopGifts = true
            app.settings.giftCalendars = ["1"]
            app.shop.giftEvents = giftEventsSeed ?? []
            let shopping = app.shop.openOrCreateShopping()
            for (i, (occasion, title, key)) in [(ShopGift.birthday, "Noah Lindqvist's birthday", "1:noah"), (ShopGift.birthday, "Wedding anniversary", "1:wedding"),
                                                (ShopGift.christmas, GiftDays.endTitle, GiftDays.endKey)].enumerated() {
                app.store.context.insert(ShopGift(folderId: shopping.id, occasion: occasion, title: title, eventKey: key, person: GiftStop.person(title),
                    state: ShopGift.stop, createdAt: Date.now.addingTimeInterval(Double(i - 3))))
            }
            try? app.store.context.save()
            app.shop.bump()
            router.settingsFocus = .shopping
            router.showSettings = true

        case "gift_ideas":
            giftSeeds()
            let chat = Chat(title: "Gift ideas for Mia", system: "")
            app.store.context.insert(chat)
            let user = Entry(order: 0, role: .user, text: "Gift ideas for Mia's birthday on Sat 16 Jan")
            user.chat = chat; user.created = now.addingTimeInterval(-60)
            app.store.context.insert(user)
            let reply = Entry(order: 1, role: .assistant, text: "Here are a few ideas for Mia. Keep any you like.")
            reply.chat = chat; reply.created = now.addingTimeInterval(-40)
            app.store.context.insert(reply)
            let bday = nextBirthday(today)
            let target = GiftTarget(occasion: ShopGift.birthday, title: "Mia's birthday", day: bday.iso, eventKey: "cal1:mia", person: "")
            let note = ShopIdeasNote(kind: "ideas", forWhom: "Mia", ideas: [
                .init(idea: "Blue enamel moka pot", price: "30 to 40 €", link: "https://pixelmarkt.example/moka-blue", from: "search"),
                .init(idea: "Merino hiking socks", price: "18 to 24 €", link: "https://fjellbrook.example/merino-socks", from: "search"),
                .init(idea: "Star map of her birthday", price: "25 to 35 €", link: ""),
            ], occasion: target.occasion, title: target.title, day: target.day, eventKey: target.eventKey, person: target.person,
                at: Int64(now.timeIntervalSince1970 * 1000))
            let card = Entry(order: 2, role: .system, kind: .shopIdeas, text: note.encode())
            card.chat = chat; card.created = now.addingTimeInterval(-30)
            app.store.context.insert(card)
            GiftChats.mark(chat.id, target: target, app.links)
            try? app.store.context.save()
            router.open(router.model(chat))

        case "gift_lists":
            // An idea looks in shops when it is opened. Nothing is found here and no page can be drawn.
            app.find = { _ in WebFound(hits: []) }
            app.shop.draw = { _ in nil }
            let shopping = app.shop.openOrCreateShopping()
            if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1 }
            let bday = nextBirthday(today)
            app.store.context.insert(ShopGift(folderId: shopping.id, occasion: ShopGift.birthday, title: "Mia's birthday", day: bday.iso,
                eventKey: "cal1:mia", idea: "Blue enamel moka pot", price: "34 €", link: "https://pixelmarkt.example/moka-blue", state: ShopGift.idea,
                createdAt: now.addingTimeInterval(-5)))
            app.store.context.insert(ShopGift(folderId: shopping.id, occasion: ShopGift.birthday, title: "Mia's birthday", day: bday.iso,
                eventKey: "cal1:mia", idea: "Merino hiking socks", price: "18 to 24 €", link: "https://fjellbrook.example/merino-socks", state: ShopGift.bought,
                createdAt: now.addingTimeInterval(-4)))
            let christmas = Day("\(today.year)-12-25")! < today ? Day("\(today.year + 1)-12-25")! : Day("\(today.year)-12-25")!
            app.store.context.insert(ShopGift(folderId: shopping.id, occasion: ShopGift.christmas, title: GiftDays.endTitle, day: christmas.iso,
                eventKey: "christmas", idea: "Harbour Lanterns board game", price: "29 €", link: "https://bytehaus.example/harbour-lanterns", state: ShopGift.idea,
                createdAt: now.addingTimeInterval(-3)))
            app.store.context.insert(ShopGift(folderId: shopping.id, occasion: ShopGift.christmas, title: GiftDays.endTitle, day: christmas.iso,
                eventKey: "christmas", idea: "Linen apron", price: "22 €", link: "", state: ShopGift.given,
                createdAt: now.addingTimeInterval(-2)))
            try? app.store.context.save()
            router.path = [.folder(shopping.id)]

        default:
            break
        }
    }

    private static func giftSeeds() {
        let d = Day(.now, .current)
        giftCalendarsSeed = [GiftCalendarInfo(id: "1", name: "Family", account: "", ticked: true),
                             GiftCalendarInfo(id: "2", name: "Holidays", account: "", ticked: false)]
        giftEventsSeed = [GiftDays.Event(calendar: "1", id: "mia", title: "Mia's birthday", day: d.plus(days: 10).iso, yearly: true, allDay: true)]
    }

    private static func nextBirthday(_ d: Day) -> Day {
        let thisYear = Day("\(d.year)-01-16")!
        return d > thisYear ? Day("\(d.year + 1)-01-16")! : thisYear
    }

    private static func readingStatus(_ mode: String) -> ReadStatus? {
        switch mode {
        case "read_slow", "read_some_failing": return ReadStatus(state: .someFailing, cause: .slow, name: "Gmail", time: "18:40", others: "Posteo is read.")
        case "read_all_well": return ReadStatus(state: .allWell, time: "18:42")
        case "read_reading": return ReadStatus(state: .reading, name: "Gmail", count: 34, of: 120)
        case "read_nothing_found": return ReadStatus(state: .nothingFound)
        case "read_all_failing_same": return ReadStatus(state: .allFailingSame, cause: .slow, time: "18:40")
        case "read_all_failing_different": return ReadStatus(state: .allFailingDifferent, cause: .signedOut, name: "Gmail", time: "18:40", more: 1)
        case "read_recovered": return ReadStatus(state: .recovered, count: 12)
        case "read_none_on": return ReadStatus(state: .noneOn)
        default: return nil
        }
    }

    private static func makeMails(_ count: Int, sender: String, name: String, subject: String, at: Date) -> [FolderMail] {
        (0..<count).map { i in
            FolderMail(id: i + 1, box: 1, uid: i + 1, sender: sender, name: name, subject: "\(subject) (\(i + 1))", at: at.addingTimeInterval(Double(-i) * 3600), text: "\(subject) update \(i + 1).")
        }
    }

    private static func seedVoltwerkOrder(_ app: AppModel, shoppingId: UUID, now: Date, expectedFrom: String, expectedTo: String) -> Folder {
        let ordered = now.addingTimeInterval(-86_400 * 3)
        let packed = now.addingTimeInterval(-86_400)
        var m1 = FolderMail(
            id: 1, box: 1, uid: 1,
            sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833 confirmed", at: ordered,
            text: "Thank you for your order at Voltwerk.\nOrder number: VW-418833\nHalden Arc 7700 16 GB graphics card, 1 x 549.00 EUR\nTotal paid: 554.90 EUR with card ending 4417\nDelivery address:\nAlex Example\n1 Sample Street\n12345 Exampletown\nhttps://parcelway.example/track?parcel=PW014822719935"
        )
        m1.place = .inside
        m1.number = "VW-418833"
        m1.read = true
        var m2 = FolderMail(
            id: 2, box: 1, uid: 2,
            sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833 packed", at: packed,
            text: "Order VW-418833\nStatus: Packed and ready for dispatch\nParcel number: PW 0148 2271 9935\nhttps://parcelway.example/track?parcel=PW014822719935"
        )
        m2.place = .inside
        m2.number = "VW-418833"
        m2.read = true
        var m3 = FolderMail(
            id: 3, box: 1, uid: 3,
            sender: "news@parcelway.example", name: "Parcelway", subject: "Parcel PW 0148 2271 9935", at: packed.addingTimeInterval(3600),
            text: "Parcelway has received details for parcel PW 0148 2271 9935.\nTrack it here: https://parcelway.example/track?parcel=PW014822719935"
        )
        m3.place = .inside
        m3.byPerson = true
        m3.read = true

        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: ordered),
            FolderEntry(id: 2, kind: .stage, value: "ordered", quote: "Thank you for your order at Voltwerk.", mail: 1, at: ordered),
            FolderEntry(id: 3, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB graphics card", mail: 1, at: ordered),
            FolderEntry(id: 4, kind: .money, label: "paid", words: "card ending 4417", value: "554.90 EUR", quote: "Total paid: 554.90 EUR", mail: 1, at: ordered),
            FolderEntry(id: 5, kind: .number, label: "address", value: "Alex Example, 1 Sample Street, 12345 Exampletown", quote: "Alex Example", mail: 1, at: ordered),
            FolderEntry(id: 6, kind: .stage, value: "packed", quote: "Packed and ready for dispatch", mail: 2, at: packed),
            FolderEntry(id: 7, kind: .number, label: "tracking", value: "PW 0148 2271 9935", quote: "PW 0148 2271 9935", mail: 3, at: packed.addingTimeInterval(3600), who: "Parcelway"),
            FolderEntry(id: 8, kind: .expect, value: expectedFrom, due: expectedTo, quote: "Expected delivery", mail: 2, at: packed),
            FolderEntry(id: 9, kind: .returns, label: "delivery", value: "30", quote: "30 days from delivery", mail: 1, at: ordered),
        ]
        return app.shop.createOrderFolder(
            shoppingId: shoppingId,
            shopName: "Voltwerk",
            shopDomain: "voltwerk.example",
            orderNumber: "VW-418833",
            firstItem: "Halden Arc 7700 16 GB",
            mails: [m1, m2, m3],
            entries: entries,
            foundAt: nil
        )
    }

    private static func seedCustomsOrder(_ app: AppModel, shoppingId: UUID, now: Date, today: Day) -> Folder {
        let ordered = now.addingTimeInterval(-86_400 * 2)
        var m1 = FolderMail(
            id: 1, box: 1, uid: 11,
            sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-419901 confirmed", at: ordered,
            text: "Order number: VW-419901\nUSB-C hub, 1 x 39.90 EUR\nStatus: Packed and ready for dispatch\nParcel number: PW 7777 1234 5678"
        )
        m1.place = .inside
        m1.number = "VW-419901"
        m1.read = true
        var m2 = FolderMail(
            id: 2, box: 1, uid: 12,
            sender: "news@parcelway.example", name: "Parcelway", subject: "Customs for PW 7777 1234 5678", at: now,
            text: "Your parcel PW 7777 1234 5678 is held at customs. Please pay customs by \(ActionRules.dayText(today.plus(days: 2))).\nParcel number: PW 7777 1234 5678\nTrack it here: https://parcelway.example/track?parcel=PW777712345678"
        )
        m2.place = .inside
        m2.byPerson = true
        m2.read = true
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-419901", quote: "VW-419901", mail: 1, at: ordered),
            FolderEntry(id: 2, kind: .stage, value: "packed", quote: "Packed and ready for dispatch", mail: 1, at: ordered),
            FolderEntry(id: 3, kind: .item, label: "1", words: "USB-C hub", value: "39.90 EUR", quote: "USB-C hub", mail: 1, at: ordered),
            FolderEntry(id: 4, kind: .number, label: "tracking", value: "PW 7777 1234 5678", quote: "PW 7777 1234 5678", mail: 2, at: now, who: "Parcelway"),
            FolderEntry(id: 5, kind: .expect, value: today.plus(days: 1).iso, due: today.plus(days: 2).iso, quote: "Expected delivery", mail: 1, at: ordered),
            FolderEntry(id: 6, kind: .act, words: "Please pay customs by \(ActionRules.dayText(today.plus(days: 2))).", value: "customs", due: today.iso, quote: "Please pay customs by \(ActionRules.dayText(today.plus(days: 2))).", mail: 2, at: now),
        ]
        return app.shop.createOrderFolder(
            shoppingId: shoppingId,
            shopName: "Voltwerk",
            shopDomain: "voltwerk.example",
            orderNumber: "VW-419901",
            firstItem: "USB-C hub",
            mails: [m1, m2],
            entries: entries,
            foundAt: nil
        )
    }

    private static func seedFjellbrookDelivered(_ app: AppModel, shoppingId: UUID, now: Date, returnInDays: Int) -> Folder {
        let today = Day(now, .current)
        let lastReturn = today.plus(days: returnInDays)
        let arrivedDay = lastReturn.plus(days: -14)
        let arrived = Moment(arrivedDay, 11 * 60).date(.current)
        let ordered = arrived.addingTimeInterval(-86_400 * 4)
        var m = FolderMail(
            id: 1, box: 1, uid: 1,
            sender: "orders@fjellbrook.example", name: "Fjellbrook", subject: "Order FB-20931 delivered", at: arrived,
            text: "Order FB-20931\nMerino socks, 3 pairs, 1 x 59.90 EUR\nYour parcel was delivered."
        )
        m.place = .inside
        m.number = "FB-20931"
        m.read = true
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "FB-20931", quote: "FB-20931", mail: 1, at: ordered),
            FolderEntry(id: 2, kind: .stage, value: "ordered", quote: "Order FB-20931", mail: 1, at: ordered),
            FolderEntry(id: 3, kind: .item, label: "1", words: "Merino socks, 3 pairs", value: "59.90 EUR", quote: "Merino socks, 3 pairs", mail: 1, at: ordered),
            FolderEntry(id: 4, kind: .stage, value: "delivered", quote: "Your parcel was delivered.", mail: 1, at: arrived),
            FolderEntry(id: 5, kind: .returns, label: "delivery", value: "14", quote: "14 days from delivery", mail: 1, at: ordered),
        ]
        return app.shop.createOrderFolder(
            shoppingId: shoppingId,
            shopName: "Fjellbrook",
            shopDomain: "fjellbrook.example",
            orderNumber: "FB-20931",
            firstItem: "Merino socks, 3 pairs",
            mails: [m],
            entries: entries,
            foundAt: nil
        )
    }

    private static func seedBytehausOrder(_ app: AppModel, shoppingId: UUID, now: Date) -> Folder {
        let ordered = now.addingTimeInterval(-86_400 * 6)
        var m = FolderMail(
            id: 1, box: 1, uid: 1,
            sender: "orders@bytehaus.example", name: "Bytehaus", subject: "Order BH-90211", at: ordered,
            text: "Thank you for your order BH-90211.\nUSB-C hub, 1 x 39.90 EUR"
        )
        m.place = .inside
        m.number = "BH-90211"
        m.read = true
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "BH-90211", quote: "BH-90211", mail: 1, at: ordered),
            FolderEntry(id: 2, kind: .stage, value: "ordered", quote: "Thank you for your order BH-90211.", mail: 1, at: ordered),
            FolderEntry(id: 3, kind: .item, label: "1", words: "USB-C hub", value: "39.90 EUR", quote: "USB-C hub", mail: 1, at: ordered),
        ]
        return app.shop.createOrderFolder(
            shoppingId: shoppingId,
            shopName: "Bytehaus",
            shopDomain: "bytehaus.example",
            orderNumber: "BH-90211",
            firstItem: "USB-C hub",
            mails: [m],
            entries: entries,
            foundAt: nil
        )
    }

    private static func seedTernWatch(_ app: AppModel, shoppingId: UUID, now: Date) -> ShopWatch {
        let watch = ShopWatch(
            folderId: shoppingId,
            url: "https://pixelmarkt.example/tern-nv2",
            host: "pixelmarkt.example",
            title: "Tern NV2 2 TB",
            currency: "EUR",
            markCents: 9000,
            state: "on",
            createdAt: now.addingTimeInterval(-86_400 * 14),
            checkedAt: now
        )
        let values = [10490, 10490, 10290, 9990, 9990, 9790, 9790, 9590, 9990, 9990, 9490, 9490, 9290, 9190, 8490]
        watch.prices = values.enumerated().map { idx, cents in
            let at = now.addingTimeInterval(Double(idx - 14) * 86_400)
            return ShopPrice(id: idx + 1, at: at, cents: cents, deliveryCents: 0, listCents: -1, currency: "EUR", source: idx == 1 ? "same" : "page")
        }
        app.store.context.insert(watch)
        return watch
    }

    private static func seedJacketWatch(_ app: AppModel, shoppingId: UUID, now: Date) -> ShopWatch {
        let watch = ShopWatch(
            folderId: shoppingId,
            url: "https://gipfelwerk.example/arete-m",
            host: "gipfelwerk.example",
            title: "Northpeak Arete jacket",
            currency: "EUR",
            markCents: -1,
            state: "on",
            createdAt: now.addingTimeInterval(-86_400 * 10),
            checkedAt: now
        )
        watch.prices = [
            ShopPrice(id: 1, at: now.addingTimeInterval(-86_400 * 10), cents: 27900, deliveryCents: 0, listCents: 41500, currency: "EUR", source: "page"),
            ShopPrice(id: 2, at: now, cents: 24900, deliveryCents: 0, listCents: 41500, currency: "EUR", source: "page"),
        ]
        app.store.context.insert(watch)
        return watch
    }
}
#else
@MainActor
enum ShopDebug {
    static var giftCalendarsSeed: [GiftCalendarInfo]? { nil }
    static var giftEventsSeed: [GiftDays.Event]? { nil }
    static var seed: String? { nil }
    static func apply(_ app: AppModel, router: Router) {}
}
#endif
