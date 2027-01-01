import SwiftUI

private extension Parcel {
    /// Without a street there is no way there, only the place on the map.
    var address: String { street.isEmpty ? "" : [street, [postcode, town].filter { !$0.isEmpty }.joined(separator: " ")].filter { !$0.isEmpty }.joined(separator: ", ") }
    var way: URL? { address.isEmpty ? nil : MapLink.directions([place, address].filter { !$0.isEmpty }.joined(separator: ", "), "") }
}

/// The parcel of today as the top card on Chats and the Timetable, on its last day only.
struct ParcelCard: View {
    let parcel: Parcel, moment: Moment, region: String
    let onOpen: () -> Void, onCode: () -> Void, onPicked: () -> Void
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let hours = ParcelPlan.openNow(parcel, moment, region)
        VStack(alignment: .leading, spacing: 8) {
            // At the largest text one line says both, so that the button is on the first screen.
            Stencil(type.isAccessibilitySize ? "Parcel: go today" : "Go today", Ink.text).dynamicTypeSize(...DynamicTypeSize.accessibility1)
            until(hours)
            if type.isAccessibilitySize { buttons } else { Text("Pick up your parcel").font(.title2.weight(.bold)).foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true) }
            VStack(alignment: .leading, spacing: 4) {
                if !parcel.place.isEmpty { Text(parcel.place).voice(.strong) }
                if !parcel.address.isEmpty { Text(parcel.address).voice(.body) }
                Text(ParcelPlan.kept(parcel, moment.day)).voice(.body)
                if !parcel.news.isEmpty { Text(ParcelPlan.news(parcel) + ".").voice(.body) }
                let more = [parcel.shop.isEmpty ? "" : "From \(parcel.shop)", ParcelPlan.bring(parcel)].filter { !$0.isEmpty }.joined(separator: ". ")
                if !more.isEmpty { Text(more).voice(.body) }
            }.fixedSize(horizontal: false, vertical: true)
            if !type.isAccessibilitySize { buttons }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill).contentShape(.rect).onTapGesture(perform: onOpen)
        .accessibilityElement(children: .contain).accessibilityAction(named: "Open the parcel", onOpen)
    }
    @ViewBuilder private func until(_ hours: String) -> some View {
        if !hours.isEmpty { Text(hours.hasPrefix("open today until") ? "Open" + hours.dropFirst(10) : hours.prefix(1).uppercased() + hours.dropFirst()).font(type.isAccessibilitySize ? .title3 : .largeTitle).fontWeight(.heavy).foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true) }
    }
    private var buttons: some View {
        VStack(spacing: 8) {
            Button(ParcelPlan.show(parcel), action: onCode).buttonStyle(MainButton())
            let row = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
            row {
                if let way = parcel.way { Button("Directions") { open(MapLink.app(way)) }.buttonStyle(OutlineButton()).accessibilityLabel("Directions to \(parcel.place.isEmpty ? parcel.street : parcel.place)") }
                Button("Picked up", action: onPicked).buttonStyle(OutlineButton())
            }
        }.padding(.vertical, 4)
    }
}

/// The page of a parcel, over whatever is open, and over it its code or its mail.
struct ParcelPage: View {
    let at: ParcelDesk.Open
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var open
    @Environment(\.dismiss) private var dismiss
    @State private var code = false
    @State private var mail: Shown?
    private struct Shown: Identifiable { let mail: ParcelMail; var id: String { "\(mail.account):\(mail.uid)" } }

    var body: some View {
        // A notice can be about a parcel that is long gone.
        if let p = app.parcels.one(at.id) { page(p) } else { Ink.ground.ignoresSafeArea().onAppear { dismiss() } }
    }
    private func page(_ p: Parcel) -> some View {
        let desk = app.parcels, now = desk.now, phase = ParcelPlan.phase(p, now, desk.region, desk.zone), waits = p.state == Parcel.waiting, unsure = p.unsure && waits
        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if !waits { over(p) } else if unsure { doubt(p) } else {
                        let title = ParcelPlan.title(p, phase)
                        head(p.kind == Parcel.neighbour ? "At your neighbour" : title.isEmpty ? "Pick up your parcel" : title)
                        if p.kind != Parcel.neighbour { Button(ParcelPlan.show(p)) { code = true }.buttonStyle(MainButton()) }
                    }
                    if waits, p.real, p.trust == Parcel.unsure {
                        HStack(alignment: .center, spacing: 12) {
                            Text("Marked as real")
                                .voice(.small, Ink.ground)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button("Undo") { app.parcels.back(p.id) }
                                .buttonStyle(WordButton(color: Ink.ground))
                                .frame(minHeight: 44)
                                .accessibilityLabel("Undo, mark this parcel as not sure again")
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 2)
                        .background(Ink.text, in: .rect(cornerRadius: 14))
                    }
                    if !p.place.isEmpty || !p.address.isEmpty { place(p, now) }
                    if waits, !p.news.isEmpty { Text(ParcelPlan.news(p) + ". Open it to be sure.").voice(.strong) }
                    if waits, p.kind != Parcel.neighbour, !(unsure && (p.until.day.isEmpty || !p.asks.isEmpty)) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(ParcelPlan.kept(p, now.day)).voice(.strong)
                            let rule = ParcelPlan.rule(p), why = !rule.isEmpty ? rule : p.until.day.isEmpty ? "" : ParcelPlan.quote(p)
                            if !why.isEmpty { Text(why).voice(.small, Ink.soft) }
                        }
                    }
                    if !p.forName.isEmpty { Text("For \(p.forName)").voice(.body) }
                    if !p.bring.isEmpty { Text(ParcelPlan.bring(p).isEmpty ? p.bring : ParcelPlan.bring(p)).voice(.body) }
                    if waits, p.real, !p.asks.isEmpty { Text(ParcelPlan.asked(p)).voice(.body) }
                    if !p.number.isEmpty { number(p) }
                    if unsure, !p.code.isEmpty { line("Code in the mail", p.code) }
                    let sender = ParcelPlan.sender(p)
                    if !sender.isEmpty, !unsure { Text(sender).voice(.small, Ink.soft) }
                    if let f = UUID(uuidString: p.order), app.store.folder(f) != nil { Button("Open the order") { dismiss(); _ = router.open(folder: f, at: nil) }.buttonStyle(WordButton(color: Ink.text)) }
                    if let m = p.mails.first { Button("Open mail") { mail = Shown(mail: m) }.buttonStyle(WordButton(color: Ink.text)) }
                }
                .fixedSize(horizontal: false, vertical: true).padding(16).frame(maxWidth: 640, alignment: .leading).frame(maxWidth: .infinity)
            }
            .safeAreaInset(edge: .bottom, spacing: 0) { if waits { foot(p, unsure) } }
            .background(Ink.ground).navigationTitle(unsure ? "A mail about a parcel" : ["Parcel", p.carrier].filter { !$0.isEmpty }.joined(separator: ", ")).toolbarTitleDisplayMode(.inline)
            .toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .tint(Ink.text)
        .onAppear { if at.code, waits { code = true }; if at.mail, let m = p.mails.first { mail = Shown(mail: m) } }
        .viewerUnderLock(isPresented: $code) { ParcelCodePage(id: p.id) }
        .sheetUnderLock(item: $mail) { ParcelMailPage(mail: $0.mail) }
    }
    private func head(_ s: String) -> some View { Text(s).font(.title2.weight(.bold)).foregroundStyle(Ink.text).accessibilityAddTraits(.isHeader) }

    /// What became of it, with the way back for what the person said.
    @ViewBuilder private func over(_ p: Parcel) -> some View {
        head(p.state == Parcel.picked ? "Picked up" : p.state == Parcel.back ? "It went back to the sender" : "Not your parcel")
        if p.mine { Button("Undo") { app.parcels.back(p.id) }.buttonStyle(OutlineButton()) }
    }
    private func doubt(_ p: Parcel) -> some View {
        let asked = ParcelPlan.asked(p)
        return VStack(alignment: .leading, spacing: 6) {
            Text(p.asks.isEmpty ? "Not sure this one is real" : "New. Check it").voice(.strong, p.asks.isEmpty ? Ink.text : Ink.redText).accessibilityAddTraits(.isHeader)
            Text(asked.isEmpty ? ParcelPlan.sender(p) : asked).voice(.body)
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }
    private func place(_ p: Parcel, _ now: Moment) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if !p.place.isEmpty { Text(p.place).voice(.strong) }
            if !p.address.isEmpty { Text(p.address).voice(.body) }
            if p.state == Parcel.waiting, !p.unsure, let way = p.way { Button("Directions") { open(MapLink.app(way)) }.buttonStyle(OutlineButton()).accessibilityLabel("Directions to \(p.place.isEmpty ? p.street : p.place)") }
            if p.hours.count == 7 {
                let said = ParcelPlan.openNow(p, now, app.parcels.region)
                if p.state == Parcel.waiting, !said.isEmpty { Text(said.prefix(1).uppercased() + said.dropFirst()).voice(.strong) }
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(Self.week(p.hours), id: \.self) { Text($0).voice(.body) }
                    Text("From the mail. Holidays can differ.").voice(.small, Ink.soft)
                }
            } else if p.state == Parcel.waiting, p.kind != Parcel.locker, p.kind != Parcel.neighbour { Text("The mail gives no opening hours, and many shops are closed on Sunday.").voice(.body) }
        }.padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
    /// The week, with equal days together.
    static func week(_ hours: [String]) -> [String] {
        let days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
        var out: [String] = [], i = 0
        while i < 7 {
            var j = i
            while j < 6, hours[j + 1] == hours[i] { j += 1 }
            out.append((i == j ? days[i] : "\(days[i]) to \(days[j])") + "  " + (ParcelPlan.hours(hours[i])))
            i = j + 1
        }
        return out
    }
    private func line(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).voice(.smallStrong, Ink.soft)
            Text(value).font(.title3.monospaced()).foregroundStyle(Ink.text).textSelection(.enabled)
        }
    }
    private func number(_ p: Parcel) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            line(p.kind == Parcel.seller ? "Order number" : "Parcel number", p.shown)
            Wrap {
                Button("Copy") { UIPasteboard.general.string = p.shown; AccessibilityNotification.Announcement("Copied").post() }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Copy the number")
                // The page of the carrier from our own list. A link of the mail is never offered.
                if let c = Tracking.carriers.first(where: { $0.name == p.carrier && $0.number.hit(p.number) }), let u = URL(string: c.url(p.number)) {
                    Button(p.unsure ? "Open \(c.name)" : "Track") { open(u) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Track with \(c.name)")
                }
            }
        }
    }
    private func foot(_ p: Parcel, _ unsure: Bool) -> some View {
        VStack(spacing: 0) {
            Rule(heavy: true)
            Group {
                if unsure {
                    ActionPair { Button("Not mine") { app.parcels.say(p.id, Parcel.notMine) }.buttonStyle(OutlineButton()) } main: { Button("It is real") { app.parcels.real(p.id) }.buttonStyle(OutlineButton()) }
                } else {
                    ActionPair { Button("Not my parcel") { app.parcels.say(p.id, Parcel.notMine) }.buttonStyle(OutlineButton()) } main: { Button("Picked up") { app.parcels.say(p.id, Parcel.picked) }.buttonStyle(OutlineButton()) }
                }
            }.padding(16)
        }.background { Ink.ground.ignoresSafeArea(edges: .bottom) }
    }
}

/// What the counter or the locker wants to see, large and on white. It needs no network.
struct ParcelCodePage: View {
    let id: String
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var original = false
    @State private var busy = false
    @State private var failed = false
    @State private var shot: UIImage?
    @State private var redrawn: UIImage?
    @State private var read = false
    private let ink = Color(red: 0.08, green: 0.08, blue: 0.075), soft = Color(red: 0.33, green: 0.33, blue: 0.31)

    var body: some View {
        Group { if let p = app.parcels.one(id) { page(p) } else { Color.white.ignoresSafeArea().onAppear { dismiss() } } }
            .environment(\.colorScheme, .light).preferredColorScheme(.light).modifier(BrightScreen())
    }
    private func words(_ s: String, _ voice: Voice = .body, _ color: Color? = nil) -> some View { Text(s).voice(voice, color ?? ink).multilineTextAlignment(.center) }
    /// In groups that a person can read out.
    private func huge(_ s: String) -> some View {
        let l = Array(s), shown = s.contains { !$0.isLetter && !$0.isNumber } || s.count < 8 ? s : stride(from: 0, to: l.count, by: 4).map { String(l[$0..<min($0 + 4, l.count)]) }.joined(separator: " ")
        return Text(shown).font(.largeTitle.monospaced().weight(.bold)).foregroundStyle(ink).multilineTextAlignment(.center).padding(.vertical, 8).accessibilityLabel(l.map(String.init).joined(separator: " "))
    }
    private func page(_ p: Parcel) -> some View {
        VStack(spacing: 0) {
            HStack { Button { dismiss() } label: { Image(systemName: "xmark").font(.title3.weight(.semibold)).foregroundStyle(ink).frame(width: 44, height: 44).contentShape(.rect) }.buttonStyle(.plain).accessibilityLabel("Close"); Spacer() }
                .padding(.horizontal, 8).dynamicTypeSize(...DynamicTypeSize.accessibility1)
            ScrollView {
                VStack(spacing: 10) {
                    if !p.code.isEmpty { words(p.kind == Parcel.locker ? "Type this at the locker" : "Show this code", .strong); huge(p.code) }
                    else if p.picture.isEmpty, !p.link.isEmpty {
                        // At the largest text the number comes after the button, so that the button is on the first screen.
                        if !p.number.isEmpty, !type.isAccessibilitySize { huge(p.shown) }
                        words("The mail only links to its picture. Getting it tells the sender your internet address, and that you opened the mail.")
                        if failed { words("The picture did not load. Show the parcel number, or open the mail.", .strong) }
                        if busy { PickBusy(text: "Getting the code") } else { Button(failed ? "Try again" : "Get the code") { busy = true; Task { failed = !(await app.parcels.getCode(p.id)); busy = false } }.buttonStyle(MainButton()) }
                        if !p.number.isEmpty, type.isAccessibilitySize { huge(p.shown) }
                    } else if p.picture.isEmpty { words("The mail has no code. Show this number.", .strong); huge(p.number.isEmpty ? p.place : p.shown) }
                    if !p.picture.isEmpty { code(p) }
                    if !p.number.isEmpty, !p.code.isEmpty || !p.picture.isEmpty { Text(p.shown).font(.title3.monospaced()).foregroundStyle(ink).lineLimit(1).minimumScaleFactor(0.5) }
                    if !ParcelPlan.bring(p).isEmpty { words("Have your identity card ready", .strong) }
                    let who = [p.carrier, p.forName.isEmpty ? "" : "for \(p.forName)"].filter { !$0.isEmpty }.joined(separator: ", ")
                    if !who.isEmpty { words(who) }
                }.fixedSize(horizontal: false, vertical: true).padding(.horizontal, 20).padding(.bottom, 12).frame(maxWidth: .infinity)
            }
            Button("Picked up") { app.parcels.say(p.id, Parcel.picked); dismiss() }.buttonStyle(OutlineButton()).padding(.horizontal, 20).padding(.vertical, 12)
        }
        .background(Color.white.ignoresSafeArea())
        .task(id: p.picture) {
            shot = app.parcels.picture(p).flatMap(UIImage.init)
            redrawn = p.poor ? Data(base64Encoded: p.raw).flatMap { TravelCodeScanner.redraw(raw: $0, format: p.format) } : nil
            read = true
        }
    }
    @ViewBuilder private func code(_ p: Parcel) -> some View {
        if let image = original ? shot : redrawn ?? shot {
            Image(uiImage: image).interpolation(.none).resizable().scaledToFit().frame(maxWidth: image.size.width > image.size.height * 1.5 ? 560 : 380).accessibilityLabel("Code for \(p.place.isEmpty ? "the pick-up" : p.place)")
            if redrawn != nil {
                words(original ? "The picture as it is in the mail." : "Drawn again from the picture in the mail.", .small, soft)
                Button(original ? "Drawn again" : "Original") { original.toggle() }.buttonStyle(WordButton(color: ink))
            }
        } else if read { words("The picture could not be read. Show the parcel number, or open the mail.") }
    }
}

/// The mail of a parcel, from the mailbox.
private struct ParcelMailPage: View {
    let mail: ParcelMail
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var row: PickRow?
    @State private var fault = ""
    @State private var turn = 0
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let row { MailTop(row: row); Rule(); MailShape(mail: row.mail) } else {
                        Text(mail.subject).voice(.title).accessibilityAddTraits(.isHeader)
                        if fault.isEmpty { PickBusy(text: "Getting the mail") } else { Text(fault).voice(.body); Button("Try again") { turn += 1 }.buttonStyle(OutlineButton()) }
                    }
                }.fixedSize(horizontal: false, vertical: true).padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(Ink.ground).navigationTitle("Mail").toolbarTitleDisplayMode(.inline).toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .task(id: turn) {
            guard row == nil else { return }
            fault = ""
            do { row = try await app.mail.desk.open("\(mail.account):\(mail.box):\(mail.uid)"); if row == nil { fault = "This mail is not in your mailbox any more." } } catch is CancellationError {} catch { fault = app.folders.told(error) }
        }
    }
}

/// The parcels on the page of Your shopping, or those of one `order` on its own page.
struct ParcelsPart: View {
    var order: UUID? = nil
    @Environment(AppModel.self) private var app
    var body: some View {
        let desk = app.parcels, now = desk.now, l = desk.all.filter { (order == nil || $0.order == order?.uuidString) && ParcelPlan.phase($0, now, desk.region, desk.zone) != ParcelPlan.gone }
        if !l.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                if order == nil { Stencil("To pick up", Ink.soft).accessibilityAddTraits(.isHeader) }
                ForEach(l) { p in
                    let bad = p.unsure && !p.asks.isEmpty
                    VStack(alignment: .leading, spacing: 8) {
                        Button { desk.open = .init(id: p.id) } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                if bad { Text("New. Check it").voice(.strong, Ink.redText) } else { Text(["Parcel", p.carrier].filter { !$0.isEmpty }.joined(separator: ", ")).voice(.strong) }
                                Text(bad ? ParcelPlan.asked(p) : ParcelPlan.detail(p, now, desk.region, desk.zone)).voice(.body)
                            }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect)
                        }.buttonStyle(.plain).accessibilityHint("Opens the parcel")
                        if !p.unsure, p.kind != Parcel.neighbour { Button(ParcelPlan.show(p)) { desk.open = .init(id: p.id, code: true) }.buttonStyle(OutlineButton()) }
                    }.padding(14).frame(maxWidth: .infinity, alignment: .leading).card(bad ? Ink.amber : Ink.line, fill: bad ? Ink.amberFill : Ink.surface)
                }
            }
        }
    }
}
