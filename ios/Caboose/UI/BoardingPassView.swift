import CryptoKit
import PassKit
import SwiftUI
import UIKit

/// Helper to load the display image for a boarding pass: original crop by default,
/// or a verified redraw from raw bytes when blurry, or `Pass.code()` for `.pkpass`.
enum BoardingPassImage {
    struct Loaded: Sendable {
        let image: UIImage?
        let redrawn: Bool
    }

    static func reloadKey(for item: BoardingPassItem) -> String {
        let digest = SHA256.hash(data: item.raw).map { String(format: "%02x", $0) }.joined()
        return "\(item.id)|\(item.cropPath)|\(item.blurry)|\(digest)"
    }

    @concurrent static func load(_ item: BoardingPassItem, folderURL: URL) async -> Loaded {
        if item.blurry && !item.raw.isEmpty, let img = TravelCodeScanner.redraw(raw: item.raw, format: item.format) {
            return Loaded(image: img, redrawn: true)
        }
        if item.isPass && !item.fileName.isEmpty {
            let url = folderURL.appending(path: item.fileName)
            if let data = try? Data(contentsOf: url), let pass = Pass.of(data) {
                return Loaded(image: pass.code(), redrawn: false)
            }
        }
        if !item.cropPath.isEmpty, let img = UIImage(contentsOfFile: item.cropPath) {
            return Loaded(image: img, redrawn: false)
        }
        return Loaded(image: nil, redrawn: false)
    }

    /// The file of `item` for Apple Wallet, or nil when it is no pass. The file is read off the main thread.
    @MainActor static func walletPass(for item: BoardingPassItem, store: Store) async -> PKPass? {
        guard item.isPass, !item.fileName.isEmpty, PKAddPassesViewController.canAddPasses() else { return nil }
        guard let data = await read(FolderFiles.folder(store).appending(path: item.fileName)) else { return nil }
        return try? PKPass(data: data)
    }
    @concurrent private static func read(_ url: URL) async -> Data? { try? Data(contentsOf: url) }
}

/// Add to Wallet under a ticket that is a pass, once its file is read.
private struct WalletButton: View {
    let item: BoardingPassItem, add: (PKPass) -> Void
    @Environment(AppModel.self) private var app
    @State private var pass: PKPass?

    var body: some View {
        VStack(spacing: 0) { if let pass { Button("Add to Wallet") { add(pass) }.buttonStyle(OutlineButton()) } }
            .task(id: item.id) { pass = nil; pass = await BoardingPassImage.walletPass(for: item, store: app.store) }
    }
}

/// Renders a barcode cleanly on a solid pure white box in both light and dark mode.
private struct BoardingCodeBox: View {
    let item: BoardingPassItem
    var maxSide: CGFloat? = nil
    var accessibilityHint: String = ""
    var onLoaded: ((Bool) -> Void)? = nil
    @Environment(AppModel.self) private var app
    @State private var image: UIImage?
    @State private var redrawn = false
    @State private var loaded = false

    var body: some View {
        VStack(spacing: 8) {
            if let image {
                let isWide = item.format == TravelCodeFormat.pdf417 || image.size.width > image.size.height * 1.5
                let isOneD = item.format == TravelCodeFormat.code128 || image.size.height < 2
                let ratio = image.size.height > 0 ? image.size.width / image.size.height : 1
                let tallest: CGFloat? = isWide ? 180 : maxSide
                // Its height follows from its width alone. A row of a list keeps the height of before the code was read, and the code would shrink into it.
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .aspectRatio(isOneD ? nil : ratio, contentMode: .fit)
                    .frame(maxWidth: isOneD ? .infinity : tallest.map { $0 * (isWide ? ratio : min(ratio, 1)) } ?? .infinity)
                    .frame(height: isOneD ? 120 : nil)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityLabel("The code to scan")
                    .accessibilityHint(accessibilityHint)
            } else if loaded {
                Text("Code could not be loaded.")
                    .font(.subheadline)
                    .foregroundStyle(Color(red: 0.08, green: 0.08, blue: 0.075))
                    .padding(.vertical, 24)
            } else {
                Color.white.frame(height: 160)
            }
            if !item.alt.isEmpty {
                Text(item.alt)
                    .font(.footnote.monospaced())
                    .foregroundStyle(Color(red: 0.08, green: 0.08, blue: 0.075))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    // What is in a code is not read out.
                    .accessibilityHidden(true)
            }
            if redrawn {
                Text(BoardingPassDeck.redrawnNote)
                    .font(.footnote)
                    .foregroundStyle(Color(red: 0.33, green: 0.33, blue: 0.31))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity)
        .background(Color.white, in: .rect(cornerRadius: 12))
        .overlay {
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(Color(red: 0.82, green: 0.82, blue: 0.80), lineWidth: 1)
        }
        .task(id: BoardingPassImage.reloadKey(for: item)) {
            let folderURL = FolderFiles.folder(app.store)
            let result = await BoardingPassImage.load(item, folderURL: folderURL)
            image = result.image
            redrawn = result.redrawn
            loaded = true
            onLoaded?(result.redrawn)
        }
    }
}

/// What stands beside the code: its name, every ride that it covers, who is on it, and what it does not cover.
private struct TicketWords: View {
    let item: BoardingPassItem
    var ink = Ink.text, soft = Ink.soft, amber = Ink.amberText
    var head = Font.title3.weight(.bold)
    var across = HorizontalAlignment.leading

    var body: some View {
        if !(item.name.isEmpty && item.rides.isEmpty && item.party.isEmpty && item.uncovered.isEmpty) || item.unsure {
            VStack(alignment: across, spacing: 3) {
                if !item.name.isEmpty { line(TripFrameLine.nbsp(item.name), head, ink) }
                if item.unsure { line(TicketDesk.says(item), .subheadline.weight(.bold), amber) }
                ForEach(item.rides, id: \.entry) { r in
                    line(r.title, .body.weight(.bold), ink)
                    if !item.time(r).isEmpty { line(TripFrameLine.nbsp(item.time(r)), .body, ink) }
                    if !r.placeLine.isEmpty { line(r.placeLine, .body, soft) }
                    if !r.seats.isEmpty { line(r.seats, .body, ink) }
                    if let n = r.note { line(n.line, .subheadline.weight(.bold), amber) }
                }
                if !item.party.isEmpty { line(item.party, .body.weight(.bold), ink) }
                ForEach(item.uncovered, id: \.self) { line($0, .body, ink) }
            }
            .accessibilityElement(children: .combine)
        }
    }
    private func line(_ words: String, _ font: Font, _ color: Color) -> some View {
        Text(words).font(font).foregroundStyle(color).multilineTextAlignment(across == .leading ? .leading : .center).fixedSize(horizontal: false, vertical: true)
    }
}

/// The arrows between tickets. The name says which ticket it is, so only a screen reader, which sees no second page, hears the place.
private struct PagerControls: View {
    let current: Int, total: Int
    var ink = Ink.text, off = Ink.faint
    let turn: (Int) -> Void

    var body: some View {
        HStack(spacing: 4) {
            arrow("chevron.left", "Previous pass", current > 0) { turn(current - 1) }
            Color.clear.frame(width: 8, height: 44).accessibilityElement().accessibilityLabel("Pass \(current + 1) of \(total)")
            arrow("chevron.right", "Next pass", current < total - 1) { turn(current + 1) }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
    private func arrow(_ icon: String, _ words: String, _ on: Bool, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Image(systemName: icon).font(.body.weight(.semibold)).foregroundStyle(on ? ink : off).frame(width: 44, height: 44).contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(!on).accessibilityLabel(words)
    }
}

/// `passes` one at a time. What the person turned to stays when the list changes, and until they turn it the first ticket that is not over
/// shows. `foot` is for the one that shows.
private struct TicketPages<Page: View, Foot: View>: View {
    let passes: [BoardingPassItem]
    var initial = 0
    /// The kind of the ticket above it, not on the next booking card.
    var labelled = true
    @ViewBuilder let page: (BoardingPassItem) -> Page
    @ViewBuilder let foot: (BoardingPassItem) -> Foot
    @Environment(\.dynamicTypeSize) private var type
    /// Which ticket it shows, by its id: a place in the list can be another ticket later.
    @State private var turned: String?
    @State private var width: CGFloat = 0

    private var first: Int { min(max(initial, 0), passes.count - 1) }
    private var current: Int { passes.firstIndex { $0.id == turned } ?? first }

    var body: some View {
        if !passes.isEmpty {
            let shown = passes[current]
            if labelled || passes.count > 1 { header(shown) }
            if passes.count == 1 {
                page(shown)
            } else {
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 0) {
                        ForEach(passes) { page($0).frame(width: width > 0 ? width : nil) }
                    }
                    .scrollTargetLayout()
                }
                .scrollTargetBehavior(.viewAligned)
                .scrollPosition(id: Binding { shown.id } set: { if let id = $0, id != shown.id { turned = id } })
                .scrollIndicators(.hidden)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            }
            foot(shown)
        }
    }
    @ViewBuilder private func header(_ shown: BoardingPassItem) -> some View {
        let layout = labelled && passes.count > 1 && type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 8))
        layout {
            if labelled { Stencil(shown.kindLabel, Ink.text) }
            if !type.isAccessibilitySize || !labelled { Spacer(minLength: 8) }
            if passes.count > 1 {
                PagerControls(current: current, total: passes.count) { i in withAnimation { turned = passes[min(max(i, 0), passes.count - 1)].id } }
            }
        }
    }
}

/// The code as a button that opens the full screen. A code that is only a cut-out of a blurry picture has the paper under it.
private struct CodeButton: View {
    let item: BoardingPassItem
    var maxSide: CGFloat? = nil
    let open: () -> Void, openPaper: () -> Void
    @State private var cutOut = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button(action: open) {
                BoardingCodeBox(item: item, maxSide: maxSide, accessibilityHint: "Opens full screen") { redrawn in cutOut = !redrawn && item.blurry }
            }
            .buttonStyle(.plain)
            if cutOut { Button("Open paper", action: openPaper).buttonStyle(OutlineButton()) }
        }
    }
}

/// The tickets that the next booking card shows itself, and the ways to open them.
struct CardTickets {
    let items: [BoardingPassItem]
    let open: (String) -> Void, openPaper: (Int) -> Void, wallet: (PKPass) -> Void
}

/// The code of `card` on the card itself, with who is on it and its main button.
struct CardTicket: View {
    let card: MomentCard.Card, tickets: CardTickets, state: FolderState
    var acts = CompareActs()
    /// The time and the buttons share the screen with the code, so it is smaller there.
    private static let side: CGFloat = 220

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            TicketPages(passes: tickets.items, labelled: false) { item in
                VStack(alignment: .leading, spacing: 6) {
                    CodeButton(item: item, maxSide: Self.side, open: { tickets.open(item.id) }, openPaper: { tickets.openPaper(item.paperId) })
                    if !item.party.isEmpty { Text(item.party).voice(.strong).fixedSize(horizontal: false, vertical: true) }
                    if TicketDesk.compare(card, item) {
                        let notes = TicketDesk.notes(item, on: card.sources)
                        if notes.isEmpty { Text(TicketDesk.says(item, on: card.sources)).voice(.smallStrong, Ink.amberText).fixedSize(horizontal: false, vertical: true) }
                        ForEach(notes, id: \.note.lines) { n in
                            if let e = state.given.first(where: { $0.id == n.entry }) { CompareNote(entry: e, note: n.note, acts: acts) }
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } foot: { item in
                Button(TicketDesk.button(card)) { tickets.open(item.id) }.buttonStyle(MainButton()).fixedSize(horizontal: false, vertical: true).accessibilityLabel(TicketDesk.spoken(card, item))
                if item.isPass { WalletButton(item: item, add: tickets.wallet) }
            }
        }
        .padding(.top, 4)
    }
}

/// Top card on the trip page showing one or more swipeable boarding passes / tickets.
struct BoardingPassCard: View {
    let deck: BoardingPassDeck
    let onOpenFull: (String) -> Void
    let onAddToWallet: (PKPass) -> Void
    let onOpenPaper: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            TicketPages(passes: deck.passes, initial: deck.initialIndex) { item in
                VStack(alignment: .leading, spacing: 10) {
                    CodeButton(item: item, open: { onOpenFull(item.id) }, openPaper: { onOpenPaper(item.paperId) })
                    TicketWords(item: item)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } foot: { item in
                Button("Show full screen") { onOpenFull(item.id) }
                    .buttonStyle(OutlineButton())
                if item.isPass { WalletButton(item: item, add: onAddToWallet) }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
    }
}

/// Full brightness and no sleep while a code is on the screen, for a scanner.
struct BrightScreen: ViewModifier {
    @Environment(\.scenePhase) private var scenePhase
    @State private var savedBrightness: CGFloat?

    func body(content: Content) -> some View {
        content
            .onAppear { boostScreen() }
            .onDisappear { restoreScreen() }
            .onChange(of: scenePhase) { _, phase in if phase == .active { boostScreen() } else { restoreScreen() } }
    }

    private var activeScreen: UIScreen? {
        (UIApplication.shared.connectedScenes.first { $0.activationState == .foregroundActive } as? UIWindowScene)?.screen
    }

    private func boostScreen() {
        if let screen = activeScreen {
            if savedBrightness == nil { savedBrightness = screen.brightness }
            screen.brightness = 1.0
        }
        UIApplication.shared.isIdleTimerDisabled = true
    }

    private func restoreScreen() {
        if let was = savedBrightness {
            activeScreen?.brightness = was
            savedBrightness = nil
        }
        UIApplication.shared.isIdleTimerDisabled = false
    }
}

/// Full-screen pass view: always pure white in both light and dark mode, max brightness while active,
/// screen stays awake, works offline, adapts to rotation and largest text. It holds on to the ticket and not to its place in `passes`, and closes
/// when that ticket is gone.
struct BoardingPassFullView: View {
    let passes: [BoardingPassItem]
    /// The id of the ticket that it opens at.
    let start: String
    let onOpenPaper: (Int) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var at: String?
    @State private var walletSheet: WalletItem?
    /// The pass of the ticket that shows, once its file is read.
    @State private var wallet: PKPass?
    /// The room between the two bars.
    @State private var area = CGSize.zero

    private struct WalletItem: Identifiable { let id = UUID(); let pass: PKPass }
    private let darkInk = Color(red: 0.08, green: 0.08, blue: 0.075)
    private let softInk = Color(red: 0.33, green: 0.33, blue: 0.31)

    private var place: Int? { passes.firstIndex { $0.id == at ?? start } }

    var body: some View {
        Group {
            if let place { pages(place) } else { Color.white.ignoresSafeArea() }
        }
        .environment(\.colorScheme, .light)
        .preferredColorScheme(.light)
        .sheet(item: $walletSheet) { AddToWalletSheet(pass: $0.pass) }
        .modifier(BrightScreen())
        .onChange(of: place == nil, initial: true) { _, gone in if gone { dismiss() } }
    }

    private func pages(_ current: Int) -> some View {
        let active = passes[current]

        return GeometryReader { geo in
            let landscape = geo.size.width > geo.size.height
            VStack(spacing: 0) {
                topBar(current: current, total: passes.count)

                if passes.count == 1 {
                    ScrollView {
                        fullPage(active, landscape: landscape, available: geo.size)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                    }
                    .onGeometryChange(for: CGSize.self) { $0.size } action: { area = $0 }
                } else {
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: 0) {
                            ForEach(passes) { item in
                                ScrollView {
                                    fullPage(item, landscape: landscape, available: geo.size)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                }
                                .frame(width: area.width > 0 ? area.width : geo.size.width)
                            }
                        }
                        .scrollTargetLayout()
                    }
                    .scrollTargetBehavior(.viewAligned)
                    .scrollPosition(id: Binding { active.id } set: { if let id = $0 { at = id } })
                    .scrollIndicators(.hidden)
                    .onGeometryChange(for: CGSize.self) { $0.size } action: { area = $0 }
                }

                bottomBar(active: active, wallet: wallet)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.white.ignoresSafeArea())
        }
        .task(id: active.id) { wallet = nil; wallet = await BoardingPassImage.walletPass(for: active, store: app.store) }
    }

    private func topBar(current: Int, total: Int) -> some View {
        HStack(spacing: 8) {
            Button { dismiss() } label: {
                Image(systemName: "xmark")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(darkInk)
                    .frame(width: 44, height: 44)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Close")

            Spacer()

            if total > 1 {
                PagerControls(current: current, total: total, ink: darkInk, off: softInk.opacity(0.4)) { i in
                    withAnimation { at = passes[min(max(i, 0), total - 1)].id }
                }
            }
        }
        .padding(.horizontal, 8)
        .padding(.top, 4)
        // The signs stay inside their buttons, off the edge and the words below.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }

    private func fullPage(_ item: BoardingPassItem, landscape: Bool, available: CGSize) -> some View {
        // On its side the code with its margin has the height between the bars, so that nobody has to scroll to it: 16 around the card, 24 in it.
        let codeMax: CGFloat? = landscape ? max(120, (area.height > 0 ? area.height : available.height - 130) - 40) : nil
        let across: HorizontalAlignment = landscape && !type.isAccessibilitySize ? .leading : .center

        let info = VStack(alignment: across, spacing: 6) {
            Text(item.kindLabel.uppercased())
                .font(.caption.weight(.bold))
                .tracking(1)
                .foregroundStyle(softInk)
            TicketWords(item: item, ink: darkInk, soft: softInk, head: .title2.weight(.bold), across: across)
            if !item.bring.isEmpty || !item.order.isEmpty {
                VStack(alignment: across, spacing: 3) {
                    Text("Also have ready").font(.subheadline.weight(.bold)).foregroundStyle(softInk)
                    ForEach(item.bring, id: \.self) { Text($0) }
                    if !item.order.isEmpty { Text((item.kindLabel == "Boarding pass" ? "Booking number " : "Order number ") + item.order) }
                }
                .font(.body).foregroundStyle(darkInk)
                .multilineTextAlignment(across == .leading ? .leading : .center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 10)
                .accessibilityElement(children: .combine)
            }
            // Open paper stands under it on this screen.
            if item.link {
                Text(BoardingPassDeck.linkNote).font(.body).foregroundStyle(softInk)
                    .multilineTextAlignment(across == .leading ? .leading : .center).fixedSize(horizontal: false, vertical: true).padding(.top, 10)
            }
        }
        .frame(maxWidth: .infinity, alignment: across == .leading ? .leading : .center)

        let code = BoardingCodeBox(
            item: item,
            maxSide: codeMax
        )

        return Group {
            if landscape && !type.isAccessibilitySize {
                HStack(alignment: .top, spacing: 24) {
                    code.frame(maxWidth: .infinity)
                    info.frame(maxWidth: available.width * 0.4)
                }
            } else {
                VStack(spacing: type.isAccessibilitySize ? 14 : 18) {
                    code
                    info
                }
            }
        }
    }

    private func bottomBar(active: BoardingPassItem, wallet: PKPass?) -> some View {
        let buttons = Group {
            Button("Open paper") {
                let paperId = active.paperId
                dismiss()
                onOpenPaper(paperId)
            }
            .buttonStyle(OutlineButton())

            if let wallet {
                Button("Add to Wallet") { walletSheet = WalletItem(pass: wallet) }
                    .buttonStyle(OutlineButton())
            }
        }
        return Group {
            if type.isAccessibilitySize || wallet == nil {
                VStack(spacing: 8) { buttons }
            } else {
                HStack(spacing: 8) { buttons }
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .background(Color.white)
    }
}

/// Wraps Apple Wallet's native add-pass sheet. Presented only for valid `.pkpass` files.
struct AddToWalletSheet: UIViewControllerRepresentable {
    let pass: PKPass
    func makeUIViewController(context: Context) -> PKAddPassesViewController {
        PKAddPassesViewController(pass: pass) ?? PKAddPassesViewController()
    }
    func updateUIViewController(_ controller: PKAddPassesViewController, context: Context) {}
}
