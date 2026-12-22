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

    @MainActor static func walletPass(for item: BoardingPassItem, store: Store) -> PKPass? {
        guard item.isPass, !item.fileName.isEmpty, PKAddPassesViewController.canAddPasses() else { return nil }
        let url = FolderFiles.folder(store).appending(path: item.fileName)
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? PKPass(data: data)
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
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .aspectRatio(isOneD ? nil : ratio, contentMode: .fit)
                    .frame(
                        maxWidth: isWide || isOneD ? .infinity : (maxSide ?? .infinity),
                        maxHeight: isOneD ? 120 : (isWide ? 180 : maxSide)
                    )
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

private func boardingWhoLine(_ item: BoardingPassItem) -> String {
    if !item.who.isEmpty && !item.seat.isEmpty { return "\(item.who), seat \(item.seat)" }
    if !item.who.isEmpty { return item.who }
    if !item.seat.isEmpty { return "Seat \(item.seat)" }
    return ""
}

/// Top card on the trip page showing one or more swipeable boarding passes / tickets.
struct BoardingPassCard: View {
    let deck: BoardingPassDeck
    let onOpenFull: (Int) -> Void
    let onAddToWallet: (PKPass) -> Void
    let onOpenPaper: (Int) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var index: Int?
    @State private var cardWidth: CGFloat = 0
    @State private var cutOut: Set<String> = []

    var body: some View {
        let passes = deck.passes
        let current = min(max(index ?? deck.initialIndex, 0), max(passes.count - 1, 0))
        let active = passes[current]
        let wallet = BoardingPassImage.walletPass(for: active, store: app.store)

        VStack(alignment: .leading, spacing: 12) {
            header(active: active, current: current, total: passes.count)

            if passes.count == 1 {
                passContent(active, at: 0)
            } else {
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 0) {
                        ForEach(Array(passes.enumerated()), id: \.element.id) { i, item in
                            passContent(item, at: i)
                                .frame(width: cardWidth > 0 ? cardWidth : nil)
                                .id(i)
                        }
                    }
                    .scrollTargetLayout()
                }
                .scrollTargetBehavior(.viewAligned)
                .scrollPosition(id: $index)
                .scrollIndicators(.hidden)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { cardWidth = $0 }
            }

            Button("Show full screen") { onOpenFull(current) }
                .buttonStyle(OutlineButton())

            if let wallet {
                Button("Add to Wallet") { onAddToWallet(wallet) }
                    .buttonStyle(OutlineButton())
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
        .onAppear {
            if index == nil { index = deck.initialIndex }
        }
    }

    @ViewBuilder
    private func header(active: BoardingPassItem, current: Int, total: Int) -> some View {
        let countText = "\(current + 1) of \(total)"
        if total > 1 && type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 6) {
                Stencil(active.kindLabel, Ink.text)
                pagerControls(current: current, total: total, countText: countText)
            }
        } else {
            HStack(alignment: .center, spacing: 8) {
                Stencil(active.kindLabel, Ink.text)
                Spacer(minLength: 8)
                if total > 1 {
                    pagerControls(current: current, total: total, countText: countText)
                }
            }
        }
    }

    private func pagerControls(current: Int, total: Int, countText: String) -> some View {
        HStack(spacing: 4) {
            Button {
                withAnimation { index = max(0, current - 1) }
            } label: {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(current > 0 ? Ink.text : Ink.faint)
                    .frame(width: 44, height: 44)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(current == 0)
            .accessibilityLabel("Previous pass")

            Text(countText)
                .voice(.small, Ink.soft)
                .accessibilityLabel("Pass \(countText)")

            Button {
                withAnimation { index = min(total - 1, current + 1) }
            } label: {
                Image(systemName: "chevron.right")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(current < total - 1 ? Ink.text : Ink.faint)
                    .frame(width: 44, height: 44)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .disabled(current >= total - 1)
            .accessibilityLabel("Next pass")
        }
    }

    private func passContent(_ item: BoardingPassItem, at i: Int) -> some View {
        let whoLine = boardingWhoLine(item)

        return VStack(alignment: .leading, spacing: 10) {
            Button { onOpenFull(i) } label: {
                BoardingCodeBox(
                    item: item,
                    accessibilityHint: "Opens full screen"
                ) { redrawn in
                    if !redrawn && item.blurry { cutOut.insert(item.id) } else { cutOut.remove(item.id) }
                }
            }
            .buttonStyle(.plain)

            if cutOut.contains(item.id) {
                Button("Open paper") { onOpenPaper(item.paperId) }
                    .buttonStyle(OutlineButton())
            }

            if !item.title.isEmpty || !item.whenLine.isEmpty || !item.placeLine.isEmpty || !whoLine.isEmpty {
                VStack(alignment: .leading, spacing: 3) {
                    if !item.title.isEmpty {
                        Text(item.title)
                            .voice(.lead)
                            .fontWeight(.bold)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if !item.whenLine.isEmpty {
                        Text(TripFrameLine.nbsp(item.whenLine))
                            .voice(.body)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if !item.placeLine.isEmpty {
                        Text(item.placeLine)
                            .voice(.body, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if !whoLine.isEmpty {
                        Text(whoLine)
                            .voice(.strong)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .accessibilityElement(children: .combine)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Full-screen pass view: always pure white in both light and dark mode, max brightness while active,
/// screen stays awake, works offline, adapts to rotation and largest text.
struct BoardingPassFullView: View {
    let passes: [BoardingPassItem]
    let start: Int
    let onOpenPaper: (Int) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var type
    @State private var index: Int?
    @State private var savedBrightness: CGFloat?
    @State private var walletSheet: WalletItem?
    @State private var areaWidth: CGFloat = 0

    private struct WalletItem: Identifiable { let id = UUID(); let pass: PKPass }
    private let darkInk = Color(red: 0.08, green: 0.08, blue: 0.075)
    private let softInk = Color(red: 0.33, green: 0.33, blue: 0.31)

    var body: some View {
        let current = min(max(index ?? start, 0), max(passes.count - 1, 0))
        let active = passes[current]
        let wallet = BoardingPassImage.walletPass(for: active, store: app.store)

        GeometryReader { geo in
            let landscape = geo.size.width > geo.size.height
            VStack(spacing: 0) {
                topBar(current: current, total: passes.count)

                if passes.count == 1 {
                    ScrollView {
                        fullPage(active, landscape: landscape, available: geo.size)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                    }
                } else {
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: 0) {
                            ForEach(Array(passes.enumerated()), id: \.element.id) { i, item in
                                ScrollView {
                                    fullPage(item, landscape: landscape, available: geo.size)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                }
                                .frame(width: areaWidth > 0 ? areaWidth : geo.size.width)
                                .id(i)
                            }
                        }
                        .scrollTargetLayout()
                    }
                    .scrollTargetBehavior(.viewAligned)
                    .scrollPosition(id: $index)
                    .scrollIndicators(.hidden)
                    .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { areaWidth = $0 }
                }

                bottomBar(active: active, wallet: wallet)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.white.ignoresSafeArea())
        }
        .environment(\.colorScheme, .light)
        .preferredColorScheme(.light)
        .sheet(item: $walletSheet) { AddToWalletSheet(pass: $0.pass) }
        .onAppear {
            if index == nil { index = start }
            boostScreen()
        }
        .onDisappear { restoreScreen() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { boostScreen() } else { restoreScreen() }
        }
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
                HStack(spacing: 4) {
                    Button { withAnimation { index = max(0, current - 1) } } label: {
                        Image(systemName: "chevron.left")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(current > 0 ? darkInk : softInk.opacity(0.4))
                            .frame(width: 44, height: 44)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .disabled(current == 0)
                    .accessibilityLabel("Previous pass")

                    Text("\(current + 1) of \(total)")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(darkInk)
                        .accessibilityLabel("Pass \(current + 1) of \(total)")

                    Button { withAnimation { index = min(total - 1, current + 1) } } label: {
                        Image(systemName: "chevron.right")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(current < total - 1 ? darkInk : softInk.opacity(0.4))
                            .frame(width: 44, height: 44)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .disabled(current >= total - 1)
                    .accessibilityLabel("Next pass")
                }
            }
        }
        .padding(.horizontal, 8)
        .padding(.top, 4)
    }

    private func fullPage(_ item: BoardingPassItem, landscape: Bool, available: CGSize) -> some View {
        let whoLine = boardingWhoLine(item)
        let codeMax: CGFloat? = landscape ? max(140, available.height - 170) : nil

        let info = VStack(alignment: landscape && !type.isAccessibilitySize ? .leading : .center, spacing: 6) {
            Text(item.kindLabel.uppercased())
                .font(.caption.weight(.bold))
                .tracking(1)
                .foregroundStyle(softInk)
            if !item.title.isEmpty {
                Text(item.title)
                    .font(.title2.weight(.bold))
                    .foregroundStyle(darkInk)
                    .multilineTextAlignment(landscape && !type.isAccessibilitySize ? .leading : .center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !item.whenLine.isEmpty {
                Text(TripFrameLine.nbsp(item.whenLine))
                    .font(.body)
                    .foregroundStyle(darkInk)
                    .multilineTextAlignment(landscape && !type.isAccessibilitySize ? .leading : .center)
            }
            if !item.placeLine.isEmpty {
                Text(item.placeLine)
                    .font(.subheadline)
                    .foregroundStyle(softInk)
                    .multilineTextAlignment(landscape && !type.isAccessibilitySize ? .leading : .center)
            }
            if !whoLine.isEmpty {
                Text(whoLine)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(darkInk)
                    .multilineTextAlignment(landscape && !type.isAccessibilitySize ? .leading : .center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: landscape && !type.isAccessibilitySize ? .leading : .center)

        let code = BoardingCodeBox(
            item: item,
            maxSide: codeMax
        )

        return Group {
            if landscape && !type.isAccessibilitySize {
                HStack(alignment: .center, spacing: 24) {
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
