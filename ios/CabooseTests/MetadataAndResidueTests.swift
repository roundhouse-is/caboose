import CoreGraphics
import Foundation
import ImageIO
import PDFKit
import Testing
import UIKit
import UniformTypeIdentifiers
@testable import Caboose

/// Unit tests for #481 (image/PDF metadata stripping + locked form masking) and #482
/// (pause-only app-switcher cover, residue cleanup, post-close guards, and warning state).
@MainActor struct MetadataAndResidueTests {
    // MARK: - Helpers (invented fixtures only)

    private static func makeRgbImage(width: Int, height: Int, alpha: Bool = false) throws -> CGImage {
        let info: CGImageAlphaInfo = alpha ? .premultipliedLast : .noneSkipLast
        let ctx = try #require(CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: info.rawValue
        ))
        ctx.setFillColor(red: 0.2, green: 0.4, blue: 0.6, alpha: alpha ? 0.5 : 1.0)
        ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        return try #require(ctx.makeImage())
    }

    private static func makeImageWithMetadata(
        type: UTType,
        width: Int,
        height: Int,
        alpha: Bool = false,
        orientation: Int? = nil
    ) throws -> Data {
        let cg = try makeRgbImage(width: width, height: height, alpha: alpha)
        let out = NSMutableData()
        let dest = try #require(CGImageDestinationCreateWithData(out, type.identifier as CFString, 1, nil))
        var props: [CFString: Any] = [
            kCGImagePropertyExifDictionary: [
                kCGImagePropertyExifDateTimeOriginal: "2026:12:30 14:22:10",
                kCGImagePropertyExifUserComment: "InventedNote",
            ],
            kCGImagePropertyGPSDictionary: [
                kCGImagePropertyGPSLatitude: 46.948,
                kCGImagePropertyGPSLatitudeRef: "N",
                kCGImagePropertyGPSLongitude: 7.447,
                kCGImagePropertyGPSLongitudeRef: "E",
            ],
            kCGImagePropertyTIFFDictionary: [
                kCGImagePropertyTIFFMake: "ExampleCam",
                kCGImagePropertyTIFFModel: "Model-X1",
            ],
            kCGImagePropertyIPTCDictionary: [
                kCGImagePropertyIPTCCaptionAbstract: "Nora Lind test fixture",
            ],
        ]
        if let orientation {
            props[kCGImagePropertyOrientation] = orientation
            props[kCGImagePropertyTIFFDictionary] = [
                kCGImagePropertyTIFFMake: "ExampleCam",
                kCGImagePropertyTIFFModel: "Model-X1",
                kCGImagePropertyTIFFOrientation: orientation,
            ]
        }
        CGImageDestinationAddImage(dest, cg, props as CFDictionary)
        #expect(CGImageDestinationFinalize(dest))
        return out as Data
    }

    private static func imageProperties(_ data: Data) throws -> [CFString: Any] {
        let source = try #require(CGImageSourceCreateWithData(data as CFData, nil))
        return (CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]) ?? [:]
    }

    private static func makePdfWithMetadata(body: String, title: String = "Invented Lease") -> Data {
        let format = UIGraphicsPDFRendererFormat()
        format.documentInfo = [
            kCGPDFContextTitle as String: title,
            kCGPDFContextAuthor as String: "Nora Lind",
            kCGPDFContextCreator as String: "ExampleWriter",
            kCGPDFContextSubject as String: "Private Form",
            kCGPDFContextKeywords as String: "secret,home",
        ]
        return UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842), format: format).pdfData { ctx in
            ctx.beginPage()
            (body as NSString).draw(at: CGPoint(x: 36, y: 36), withAttributes: [.font: UIFont.systemFont(ofSize: 12)])
        }
    }

    private static func latin1(_ data: Data) -> String { String(data: data, encoding: .isoLatin1) ?? "" }

    private static func makeTempDir() throws -> URL {
        let dir = URL.temporaryDirectory.appending(path: "residue-test-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    // MARK: - #481 Image metadata & orientation

    @Test func stripMetadataRemovesExifGpsTiffIptcAndBakesOrientation() throws {
        // 120x60 landscape pixels marked EXIF orientation 6 (90 CW) should bake to 60x120 upright.
        let raw = try Self.makeImageWithMetadata(type: .jpeg, width: 120, height: 60, orientation: 6)
        let rawProps = try Self.imageProperties(raw)
        #expect(rawProps[kCGImagePropertyGPSDictionary] != nil)
        #expect(rawProps[kCGImagePropertyExifDictionary] != nil)

        let clean = try #require(Pictures.stripMetadata(raw, maxEdge: nil, quality: 0.85))
        let props = try Self.imageProperties(clean)
        #expect(props[kCGImagePropertyGPSDictionary] == nil)
        #expect(props[kCGImagePropertyIPTCDictionary] == nil)
        #expect((props[kCGImagePropertyTIFFDictionary] as? [CFString: Any])?[kCGImagePropertyTIFFMake] == nil)
        #expect((props[kCGImagePropertyTIFFDictionary] as? [CFString: Any])?[kCGImagePropertyTIFFModel] == nil)
        #expect((props[kCGImagePropertyExifDictionary] as? [CFString: Any])?[kCGImagePropertyExifUserComment] == nil)
        #expect((props[kCGImagePropertyExifDictionary] as? [CFString: Any])?[kCGImagePropertyExifDateTimeOriginal] == nil)

        let orientation = props[kCGImagePropertyOrientation] as? Int ?? 1
        #expect(orientation == 1)
        #expect(props[kCGImagePropertyPixelWidth] as? Int == 60)
        #expect(props[kCGImagePropertyPixelHeight] as? Int == 120)

        let bytes = Self.latin1(clean)
        #expect(!bytes.contains("InventedNote"))
        #expect(!bytes.contains("ExampleCam"))
        #expect(!bytes.contains("Nora Lind"))
    }

    @Test func stripMetadataPreservesPngFormatAndAlphaWhileDroppingMetadata() throws {
        let raw = try Self.makeImageWithMetadata(type: .png, width: 48, height: 32, alpha: true)
        let clean = try #require(Pictures.stripMetadata(raw, maxEdge: nil, quality: 0.9))
        #expect(clean.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A]))
        let props = try Self.imageProperties(clean)
        #expect(props[kCGImagePropertyGPSDictionary] == nil)
        #expect(props[kCGImagePropertyIPTCDictionary] == nil)
        let source = try #require(CGImageSourceCreateWithData(clean as CFData, nil))
        let cg = try #require(CGImageSourceCreateImageAtIndex(source, 0, nil))
        #expect(![CGImageAlphaInfo.none, .noneSkipFirst, .noneSkipLast].contains(cg.alphaInfo))
        #expect(cg.width == 48 && cg.height == 32)
    }

    @Test func photoAndLiveFrameAndPhotoPagesDropGpsAndKeepContent() async throws {
        let raw = try Self.makeImageWithMetadata(type: .jpeg, width: 100, height: 80, orientation: 1)
        let photoOut = try #require(await Pictures.photo(raw))
        #expect(try Self.imageProperties(photoOut)[kCGImagePropertyGPSDictionary] == nil)
        #expect(try Self.imageProperties(photoOut)[kCGImagePropertyIPTCDictionary] == nil)

        let frameOut = try #require(await Frame.of(raw))
        #expect(try Self.imageProperties(frameOut)[kCGImagePropertyGPSDictionary] == nil)

        let pageOut = try #require(await PhotoPages.small(raw))
        #expect(try Self.imageProperties(pageOut)[kCGImagePropertyGPSDictionary] == nil)

        let pdfOut = try #require(await PhotoPages.pdf([pageOut]))
        let doc = try #require(PDFDocument(data: pdfOut))
        #expect(doc.pageCount == 1)
        #expect(doc.documentAttributes?[PDFDocumentAttribute.authorAttribute] == nil)
        #expect(doc.documentAttributes?[PDFDocumentAttribute.producerAttribute] == nil)
        #expect(!Self.latin1(pdfOut).contains("Quartz PDFContext"))
    }

    // MARK: - #481 PDF metadata & shareCopy

    @Test func pdfBuildersAndJoinersStripDocumentMetadata() async throws {
        let a = Self.makePdfWithMetadata(body: "Page A invoice", title: "Secret A")
        let b = Self.makePdfWithMetadata(body: "Page B fee", title: "Secret B")

        let joined = try #require(await BillEye.joined([a, b]))
        let joinedDoc = try #require(PDFDocument(data: joined))
        #expect(joinedDoc.pageCount == 2)
        for secret in ["Secret A", "Secret B", "Nora Lind", "ExampleWriter", "Quartz PDFContext"] {
            #expect(!Self.latin1(joined).contains(secret), "joined leaked \(secret)")
        }

        let bundled = try #require(RidePdf.bundlePdfs([a, b]))
        let bundledDoc = try #require(PDFDocument(data: bundled))
        #expect(bundledDoc.pageCount == 2)
        for secret in ["Secret A", "Secret B", "Nora Lind", "ExampleWriter", "Quartz PDFContext"] {
            #expect(!Self.latin1(bundled).contains(secret), "bundled leaked \(secret)")
        }

        let split = RidePdf.splitPdf(bundled, groups: [[0], [1]])
        #expect(split.count == 2)
        for part in split {
            let text = Self.latin1(part)
            #expect(!text.contains("Quartz PDFContext") && !text.contains("Nora Lind"))
        }
    }

    @Test func shareCopyStripsImageAndPdfAndLeavesPkpassUntouched() throws {
        let dir = try Self.makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        let outDir = dir.appending(path: "out")

        let rawJpg = try Self.makeImageWithMetadata(type: .jpeg, width: 64, height: 48)
        let jpgUrl = dir.appending(path: "photo.jpg")
        try rawJpg.write(to: jpgUrl)
        let copiedJpg = try #require(Pictures.shareCopy(of: jpgUrl, into: outDir))
        #expect(try Self.imageProperties(Data(contentsOf: copiedJpg))[kCGImagePropertyGPSDictionary] == nil)

        let rawPdf = Self.makePdfWithMetadata(body: "Share body")
        let pdfUrl = dir.appending(path: "paper.pdf")
        try rawPdf.write(to: pdfUrl)
        let copiedPdf = try #require(Pictures.shareCopy(of: pdfUrl, into: outDir, as: "Safe.pdf"))
        #expect(copiedPdf.lastPathComponent == "Safe.pdf")
        let pdfText = Self.latin1(try Data(contentsOf: copiedPdf))
        #expect(!pdfText.contains("Nora Lind") && !pdfText.contains("ExampleWriter"))

        let passBytes = Data([0x50, 0x4B, 0x03, 0x04, 0x01, 0x02, 0x03])
        let passUrl = dir.appending(path: "ticket.pkpass")
        try passBytes.write(to: passUrl)
        let copiedPass = try #require(Pictures.shareCopy(of: passUrl, into: outDir))
        #expect(try Data(contentsOf: copiedPass) == passBytes)
    }

    @Test func shareCopyFixesExtensionsFallsBackToSourceAndFailsClosed() throws {
        let dir = try Self.makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }
        let outDir = dir.appending(path: "out")

        // Extensionless requested name falls back to source extension (.tiff) and renames to .jpg.
        let rawTiff = try Self.makeImageWithMetadata(type: .tiff, width: 32, height: 24)
        let tiffUrl = dir.appending(path: "scan.tiff")
        try rawTiff.write(to: tiffUrl)
        let copiedFromTiff = try #require(Pictures.shareCopy(of: tiffUrl, into: outDir, as: "scan"))
        #expect(copiedFromTiff.lastPathComponent == "scan.jpg")
        let tiffBytes = try Data(contentsOf: copiedFromTiff)
        #expect(tiffBytes.starts(with: [0xFF, 0xD8, 0xFF]))
        #expect(try Self.imageProperties(tiffBytes)[kCGImagePropertyGPSDictionary] == nil)

        // Opaque JPEG named .heic is re-encoded and renamed to .jpg; alpha PNG named .webp becomes .png.
        let rawJpg = try Self.makeImageWithMetadata(type: .jpeg, width: 24, height: 24)
        let heicUrl = dir.appending(path: "camera.heic")
        try rawJpg.write(to: heicUrl)
        let copiedHeic = try #require(Pictures.shareCopy(of: heicUrl, into: outDir, contentType: .image, options: [.atomic, .completeFileProtectionUnlessOpen]))
        #expect(copiedHeic.lastPathComponent == "camera.jpg")
        #expect(try Self.imageProperties(Data(contentsOf: copiedHeic))[kCGImagePropertyGPSDictionary] == nil)

        let rawPng = try Self.makeImageWithMetadata(type: .png, width: 24, height: 24, alpha: true)
        let webpUrl = dir.appending(path: "sticker.webp")
        try rawPng.write(to: webpUrl)
        let copiedWebp = try #require(Pictures.shareCopy(of: webpUrl, into: outDir))
        #expect(copiedWebp.lastPathComponent == "sticker.png")
        #expect(try Data(contentsOf: copiedWebp).starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A]))

        // Corrupt bytes for a recognized image fail closed with no raw fallback.
        let corruptUrl = dir.appending(path: "broken.jpg")
        try Data([0xFF, 0xD8, 0xFF, 0x00, 0x01]).write(to: corruptUrl)
        #expect(Pictures.shareCopy(of: corruptUrl, into: outDir) == nil)
        #expect(!FileManager.default.fileExists(atPath: outDir.appending(path: "broken.jpg").path))

        // Plain text starting with "BM" is not mistaken for a BMP image.
        let textBytes = Data("BMW invoice".utf8)
        #expect(!Pictures.isImage(textBytes, fileExtension: "txt"))
    }

    @Test func computerFileAskStripsPdfsAndFailsClosedOnCorruptImage() async throws {
        let dir = try Self.makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let pdfUrl = dir.appending(path: "paper.pdf")
        try Self.makePdfWithMetadata(body: "Computer PDF").write(to: pdfUrl)
        let inbox = try #require(await ComputerFileAsk.parcel(pdfUrl, .pdf, as: "Safe.pdf"))
        let parcel = try #require(inbox.take())
        defer {
            for f in parcel.files { try? FileManager.default.removeItem(at: f.deletingLastPathComponent()) }
            inbox.clear()
        }
        let copied = parcel.files.first.flatMap { try? Data(contentsOf: $0) }
        let text = Self.latin1(try #require(copied))
        #expect(!text.contains("Nora Lind") && !text.contains("ExampleWriter"))

        let corruptUrl = dir.appending(path: "broken.jpg")
        try Data([0xFF, 0xD8, 0xFF, 0x00, 0x01]).write(to: corruptUrl)
        #expect(await ComputerFileAsk.parcel(corruptUrl, .picture, as: "broken.jpg") == nil)
    }

    // MARK: - #481 Locked form masking

    @Test func maskLockedLineTextHandlesColonsAndNonNumericValuesWithoutHidingLabels() {
        #expect(FormEye.maskLockedLineText("IBAN: DE12 0000 0000 0000 1234 56") == "IBAN: [locked]")
        #expect(FormEye.maskLockedLineText("Password hunter2") == "Password [locked]")
        #expect(FormEye.maskLockedLineText("Diagnosis Asthma") == "Diagnosis [locked]")
        #expect(FormEye.maskLockedLineText("Allergy Penicillin") == "Allergy [locked]")
        #expect(FormEye.maskLockedLineText("Health insurance Barmer") == "Health insurance [locked]")
        #expect(FormEye.maskLockedLineText("Tax ID 123-456") == "Tax ID [locked]")
        #expect(FormEye.maskLockedLineText("4. Password secretword") == "4. Password [locked]")
        #expect(FormEye.maskLockedLineText("7. Diagnosis Asthma") == "7. Diagnosis [locked]")
        #expect(FormEye.maskLockedLineText("3a) Health insurance Barmer") == "3a) Health insurance [locked]")
        #expect(FormEye.maskLockedLineText("4. Password health") == "4. Password [locked]")

        // Label-only lines and ordinary unlocked lines stay intact.
        #expect(FormEye.maskLockedLineText("Tax ID") == "Tax ID")
        #expect(FormEye.maskLockedLineText("Bank account number") == "Bank account number")
        #expect(FormEye.maskLockedLineText("Health insurance") == "Health insurance")
        #expect(FormEye.maskLockedLineText("4. Health insurance") == "4. Health insurance")
        #expect(FormEye.maskLockedLineText("4. Passport number (optional)") == "4. Passport number (optional)")
        #expect(FormEye.maskLockedLineText("Passport number (optional)") == "Passport number (optional)")
        #expect(FormEye.maskLockedLineText("Passport number: ______") == "Passport number: ______")
        #expect(FormEye.maskLockedLineText("Full name: Nora Lind") == "Full name: Nora Lind")
    }

    @Test func maskLockedTextAndRectsCoverDigitAndColonNonNumericContinuations() {
        let boxes = [
            FormLineBox(text: "Password:", box: FormRect(x: 0.05, y: 0.10, width: 0.25, height: 0.04), column: 1),
            FormLineBox(text: "secret-pass", box: FormRect(x: 0.05, y: 0.15, width: 0.25, height: 0.04), column: 1),
            FormLineBox(text: "IBAN", box: FormRect(x: 0.05, y: 0.25, width: 0.15, height: 0.04), column: 1),
            FormLineBox(text: "DE12 0000 0000 0000 1234 56", box: FormRect(x: 0.05, y: 0.30, width: 0.40, height: 0.04), column: 1),
            FormLineBox(text: "Health insurance:", box: FormRect(x: 0.05, y: 0.40, width: 0.30, height: 0.04), column: 1),
            FormLineBox(text: "Please attach proof.", box: FormRect(x: 0.05, y: 0.45, width: 0.35, height: 0.04), column: 1),
            FormLineBox(text: "Address", box: FormRect(x: 0.55, y: 0.15, width: 0.25, height: 0.04), column: 2),
        ]
        let page = FormPaperPage(number: 1, lines: boxes.map(\.text), lineBoxes: boxes)
        let masked = FormEye.maskLockedText(in: page)
        #expect(masked.lines[0] == "Password:")
        #expect(masked.lines[1] == "[locked]")
        #expect(masked.lines[2] == "IBAN")
        #expect(masked.lines[3] == "[locked]")
        #expect(masked.lines[4] == "Health insurance:")
        #expect(masked.lines[5] == "Please attach proof.")
        #expect(masked.lines[6] == "Address")

        let rects = FormEye.lockedMaskRects(in: boxes)
        #expect(rects.count == 5)
        for rect in rects {
            #expect(rect.x + rect.width < 0.55, "mask spilled into column 2")
        }
    }

    // MARK: - #482 Pause-only cover policy (no screenshot block)

    @Test func coverPolicyIsPauseOnlyAndAllowsScreenshots() {
        #expect(!TempChatCoverPolicy.blocksScreenshots)
        #expect(!TempChatCoverPolicy.shouldCover(isActive: true, temporaryVisible: true))
        #expect(TempChatCoverPolicy.shouldCover(isActive: false, temporaryVisible: true))
        #expect(!TempChatCoverPolicy.shouldCover(isActive: false, temporaryVisible: false))
        #expect(TempChatCoverPolicy.shouldIgnoreSnapshotOnNextLaunch(temporaryVisible: true))
        #expect(!TempChatCoverPolicy.shouldIgnoreSnapshotOnNextLaunch(temporaryVisible: false))
        #expect(TempChatCoverPolicy.shouldLiftImmediately(lockUnder: false, lockShut: false))
        #expect(TempChatCoverPolicy.shouldLiftImmediately(lockUnder: true, lockShut: false))
        #expect(!TempChatCoverPolicy.shouldLiftImmediately(lockUnder: true, lockShut: true))
    }

    // MARK: - #482 Copy/share warning state & limits

    @Test func residueWarningDefersOnlyTemporaryExternalActions() {
        let state = TemporaryResidueState()
        var ran = 0

        state.request(.copy, isTemporary: false) { ran += 1 }
        #expect(ran == 1)
        #expect(state.pendingWarning == nil)
        #expect(state.warningCount == 0)

        state.request(.copy, isTemporary: true) { ran += 1 }
        #expect(ran == 1)
        #expect(state.pendingWarning?.title == "Copy outside chat?")
        #expect(state.lastWarningAction == .copy)
        #expect(state.warningCount == 1)
        state.cancel()
        #expect(ran == 1)
        #expect(state.pendingWarning == nil)

        state.request(.share, isTemporary: true) { ran += 1 }
        #expect(ran == 1)
        #expect(state.pendingWarning?.title == "Share outside chat?")
        state.confirm()
        #expect(ran == 2)
        #expect(state.pendingWarning == nil)

        state.record(.copy, isTemporary: false)
        #expect(state.warningCount == 2 && state.lastWarningAction == .share)
        state.record(.saveFile, isTemporary: true)
        #expect(state.warningCount == 3 && state.lastWarningAction == .saveFile && state.pendingWarning == nil)
    }

    @Test func limitStringsContainNoDashesOrFalseAnonymityClaims() {
        let all = [
            TempChatLimits.metadataNote,
            TempChatLimits.appSwitcherNote,
            TempChatLimits.crashAnalyticsNote,
            TempChatLimits.snapshotLimitNote,
            TempChatLimits.metadataLimitNote,
        ] + TemporaryExternalAction.allCases.flatMap {
            let w = TemporaryResidueWarning.make(for: $0)
            return [w.title, w.body, w.confirmLabel, w.cancelLabel]
        }
        for line in all {
            #expect(!line.isEmpty)
            #expect(!line.contains("\u{2013}") && !line.contains("\u{2014}"))
            let low = line.lowercased()
            #expect(!low.contains("anonymous") && !low.contains("untraceable"))
        }
    }

    // MARK: - #482 Temp cleanup & closed-store write guards

    @Test func sweepRemovesOrphansAndTransientExportsWhileKeepingActiveTempChat() throws {
        let fm = FileManager.default
        let root = try Self.makeTempDir()
        defer { try? fm.removeItem(at: root) }
        let now = Date(timeIntervalSince1970: 10_000)

        let active = root.appending(path: "temporary-chats/active-id")
        let orphan = root.appending(path: "temporary-chats/orphan-id")
        let explain = root.appending(path: "explain-covered")
        let pages = root.appending(path: "folder-pages-1")
        let freshShare = root.appending(path: "share-fresh")
        let staleShare = root.appending(path: "share-stale")
        let sharedImport = root.appending(path: "shared-import")
        let formsExport = root.appending(path: "forms-export")
        let shareDir = root.appending(path: "share")
        let unrelated = root.appending(path: "keep-me")

        for d in [active, orphan, explain, pages, freshShare, staleShare, sharedImport, formsExport, shareDir, unrelated] {
            try fm.createDirectory(at: d, withIntermediateDirectories: true)
        }
        try fm.setAttributes([.modificationDate: now], ofItemAtPath: freshShare.path)
        try fm.setAttributes([.modificationDate: now.addingTimeInterval(-7_200)], ofItemAtPath: staleShare.path)

        TempChatResidue.onBackground(tempRoot: root, activeTempStoreIds: ["active-id"], hasTemporaryChat: true, clearUrlCache: false, now: now)
        #expect(fm.fileExists(atPath: active.path))
        #expect(!fm.fileExists(atPath: orphan.path))
        #expect(!fm.fileExists(atPath: explain.path))
        #expect(!fm.fileExists(atPath: pages.path))
        #expect(fm.fileExists(atPath: freshShare.path))
        #expect(!fm.fileExists(atPath: staleShare.path))
        #expect(fm.fileExists(atPath: sharedImport.path))
        #expect(fm.fileExists(atPath: unrelated.path))

        TempChatResidue.onTerminate(tempRoot: root, clearUrlCache: false)
        #expect(!fm.fileExists(atPath: active.path))
        #expect(!fm.fileExists(atPath: freshShare.path))
        #expect(!fm.fileExists(atPath: sharedImport.path))
        #expect(!fm.fileExists(atPath: formsExport.path))
        #expect(!fm.fileExists(atPath: shareDir.path))
        #expect(fm.fileExists(atPath: unrelated.path))
    }

    @Test func activeTemporaryStoreIdsIncludesLiveExchangeAndFormChats() throws {
        let savedDir = try Self.makeTempDir()
        defer { try? FileManager.default.removeItem(at: savedDir) }
        let defaults = UserDefaults(suiteName: "temp-router-test-\(UUID().uuidString)")!
        let app = AppModel(store: try Store.saved(at: savedDir), defaults: defaults, secrets: Secrets(saved: false))
        let router = Router(app)
        let liveChat = ChatModel(app, store: try Store.temporary())
        let exchangeChat = ChatModel(app, store: try Store.temporary())
        let formChat = ChatModel(app, store: try Store.temporary())
        let ordinaryChat = ChatModel(app)
        defer {
            liveChat.close()
            exchangeChat.close()
            formChat.close()
        }

        #expect(!ordinaryChat.temporary)
        router.live = LiveModel(liveChat)
        router.exchange = exchangeChat
        router.path = [.form(FormPlace(chat: formChat, entryId: UUID())), .chat(ordinaryChat)]

        let ids = router.activeTemporaryStoreIds
        #expect(ids.contains(liveChat.store.media.lastPathComponent))
        #expect(ids.contains(exchangeChat.store.media.lastPathComponent))
        #expect(ids.contains(formChat.store.media.lastPathComponent))
        #expect(!ids.contains(ordinaryChat.store.media.lastPathComponent))
    }

    @Test func discardedTempStoreAndClosedChatDropResidueAndBlockLateWrites() throws {
        let store = try Store.temporary()
        let media = store.media
        #expect(FileManager.default.fileExists(atPath: media.path))
        #expect(store.exportDir("forms-export")?.deletingLastPathComponent().standardizedFileURL.path == media.standardizedFileURL.path)
        #expect(store.exportDir("forms-export")?.lastPathComponent == "forms-export")

        let defaults = UserDefaults(suiteName: "temp-residue-test-\(UUID().uuidString)")!
        let app = AppModel(store: try Store.temporary(), defaults: defaults, secrets: Secrets(saved: false))
        let chat = ChatModel(app, store: store)
        chat.draft = "Nora Lind"
        chat.part = "quoted"
        chat.photos = [Data([1, 2, 3])]
        chat.shared = [Data([4, 5, 6])]
        chat.sharedLink = "https://example.test"
        chat.residue.request(.copy, isTemporary: true) {}

        let pictureAddress = "https://example.test/temp-page-image.jpg"
        defer { PageReading.forgetPictures() }
        PageReading.keepPicture(KeptPicture(address: pictureAddress, host: "example.test", kind: "image/jpeg", say: "Test", detail: "", jpeg: Data([0xFF, 0xD8, 0xFF]), at: .now))
        #expect(PageReading.picture(pictureAddress) != nil)

        chat.close()
        #expect(store.discarded)
        #expect(!FileManager.default.fileExists(atPath: media.path))
        #expect(store.exportDir("forms-export") == nil)
        #expect(chat.draft.isEmpty && chat.part.isEmpty && chat.photos.isEmpty)
        #expect(chat.shared == nil && chat.sharedLink == nil)
        #expect(chat.residue.pendingWarning == nil)
        #expect(PageReading.picture(pictureAddress) == nil)

        var wrote = false
        do {
            _ = try store.keep(Data([1]), as: "jpg")
            wrote = true
        } catch {
            wrote = false
        }
        #expect(!wrote)
        #expect(!FileManager.default.fileExists(atPath: media.path))
    }
}
