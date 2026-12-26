import Foundation
import Testing
@testable import Caboose

/// The cases that both apps are held to.
struct BillTests {
    private let cases: JSON
    private let today: String
    init() throws {
        cases = try vectors("bills")
        today = try #require(cases["today"]?.text)
    }
    private func all(_ name: String) throws -> [JSON] { try #require(cases[name]?.items) }
    private func words(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    /// The same as `BillSpecksTest` of the Android app.
    @Test func aSpeckInAGapDoesNotHideAnAccount() {
        #expect(BillRead.accounts("Konto: DE’71 1102 2033 0123 4567 89").good == ["DE71110220330123456789"])
        #expect(BillRead.accounts("Konto: DE’71 1102 2033 0123 4567 88").good.isEmpty)
    }
    /// Both apps have to read these alike with no server at all.
    @Test func aPaperIsReadOnThePhoneAlone() throws {
        for c in try all("offline") {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"]?.fields)
            let b = BillRead.read((c["pages"]?.items ?? []).map(words), codes: (c["codes"]?.items ?? []).compactMap { $0["text"]?.text }, today: today)
            let got = ["kind": b.kind.rawValue, "payee": b.payee.value, "account": b.account.value, "amount": b.amount.value, "currency": b.currency.isEmpty ? nil : b.currency, "reference": b.reference.value, "due": b.due.value, "mark": b.amount.mark.rawValue]
            for f in e where !["coins", "sums"].contains(f.key) { #expect(got[f.key] == .some(f.value.text), "\(id): \(f.key)") }
            #expect(b.coins ?? [] == words(c["expect"]?["coins"]), "\(id): coins")
            if let want = c["expect"]?["sums"] { #expect(b.sums ?? [] == words(want), "\(id): sums") }
        }
    }
    @Test func aGapInASumIsReadBothWays() throws {
        for c in try all("sums") {
            let line = c["line"]?.text ?? "", whole = (c["cents"]?.items ?? []).compactMap(\.count), behind = c["behind"]?.items?.compactMap(\.count) ?? whole
            #expect(BillSums.sums(line) == whole, "\(line)")
            #expect(BillSums.sums(line, behind: true) == behind, "\(line) behind")
        }
    }
    /// Pounds and dollars go another way than by a code, and the card is closed all the same.
    @Test func aBillWithoutAnAccountIsKept() throws {
        var b = BillRead.read([["Harbour Water", "Total to pay £53.95", "Please pay by 8 January 2027."]], codes: [], today: today)
        #expect(!b.keepsOnly && !b.whole)
        b.payee = .init("Harbour Water", .typed)
        #expect(b.keepsOnly && !b.ready && PaymentPicture.code(b) == nil)
        b.wrong = ["DE00"]
        #expect(!b.keepsOnly, "an account that was misread is typed first")
    }
    @Test func aModelThatTakesOneSideOfAGapIsNotEnough() {
        #expect(BillRead.either(["To pay 1 250,00"], "250.00") == ["1250.00", "250.00"])
        #expect(BillRead.either(["To pay 1 250,00", "250,00"], "250.00") == nil && BillRead.either(["To pay 250,00"], "250.00") == nil)
    }
    @Test func everyBillIsReadAsBothAppsHaveToReadIt() throws {
        for c in try all("bills") {
            let id = c["id"]?.text ?? "", e = try #require(c["expect"])
            let b = BillRead.read((c["pages"]?.items ?? []).map(words), codes: (c["codes"]?.items ?? []).compactMap { $0["text"]?.text }, today: today)
            #expect(b.kind.rawValue == e["kind"]?.text, "\(id)")
            if b.kind == .several { #expect(b.payments.count == e["codes"]?.double.map { Int($0) }, "\(id)") }
            guard b.kind == .pay else { continue }
            for (name, f) in [("payee", b.payee), ("account", b.account), ("amount", b.amount), ("reference", b.reference), ("due", b.due)] {
                #expect(f.value == e[name]?.text, "\(id): \(name)")
                #expect(f.mark.rawValue == e["marks"]?[name]?.text, "\(id): \(name)")
            }
            #expect(b.currency == e["currency"]?.text, "\(id)")
            #expect(b.scheme == e["scheme"]?.text && b.biller.value == e["biller"]?.text && b.particulars.value == e["particulars"]?.text && b.codeField.value == e["code"]?.text, "\(id): new fields")
            for (name, f) in [("biller", b.biller), ("particulars", b.particulars), ("code", b.codeField)] {
                #expect(f.mark.rawValue == (e["marks"]?[name]?.text ?? "missing"), "\(id): \(name) mark")
            }
            #expect(b.accounts == words(e["accounts"]) && b.wrong == words(e["wrong"]), "\(id)")
            #expect(b.differs == (e["differs"]?.items ?? []).map { .init(field: $0["field"]?.text ?? "", code: $0["code"]?.text ?? "", print: $0["print"]?.text ?? "") }, "\(id)")
            #expect(b.abroad == e["abroad"].map { .init(account: $0["account"]?.text ?? "", sender: $0["sender"]?.text ?? "") }, "\(id)")
            let late = (b.due.value ?? "9") < today
            #expect(late == (e["late"]?.flag ?? false), "\(id)")
        }
    }
    @Test func everyCodeIsReadByItsStandard() throws {
        for c in try all("codes") {
            let id = c["id"]?.text ?? "", p = BillCode.read(c["text"]?.text ?? "")
            guard let e = c["expect"], e.fields != nil else { #expect(p == nil, "\(id)"); continue }
            #expect(p?.kind.rawValue == e["kind"]?.text && p?.payee == e["payee"]?.text && p?.account == e["account"]?.text && p?.amount == e["amount"]?.text, "\(id)")
            #expect(p?.currency == e["currency"]?.text && p?.reference == e["reference"]?.text && p?.due == e["due"]?.text && p?.wrong == e["wrong"]?.text, "\(id)")
        }
    }
    @Test func aCodeIsMadeOnlyWhenTheStandardHasAPlaceForEverything() throws {
        for c in try all("made") {
            let f = try #require(c["fields"])
            let made = BillCode.make(payee: f["payee"]?.text, account: f["account"]?.text, amount: f["amount"]?.text, currency: f["currency"]?.text ?? "", reference: f["reference"]?.text)
            #expect(made == c["text"]?.text, "\(c["id"]?.text ?? "")")
            if let made { #expect(BillCode.read(made).flatMap(BillCode.again) == made) }
        }
    }
    @Test func everyMisreadDigitIsFound() throws {
        let m = try #require(cases["misread"])
        func wrong(_ s: String) -> [String] {
            s.indices.filter { s[$0].isNumber }.flatMap { i in (0...9).map(String.init).filter { $0 != String(s[i]) }.map { s.replacingCharacters(in: i...i, with: $0) } }
        }
        for a in words(m["accounts"]) { #expect(BillCheck.account(a) == a); for w in wrong(a) { #expect(BillCheck.account(w) == nil, "\(w)") } }
        for r in words(m["references"]) { #expect((BillCheck.creditor(r) ?? BillCheck.slip(r)) == r); for w in wrong(r) { #expect((BillCheck.creditor(w) ?? BillCheck.slip(w)) == nil, "\(w)") } }
    }
    @Test func newZealandAccountsPassTheInlandRevenueSum() throws {
        let nz = try #require(cases["misread"]?["newzealand"])
        for s in words(nz["right"]) { #expect(BillCheck.nzAccount(s) != nil, "\(s)") }
        for s in words(nz["wrong"]) { #expect(BillCheck.nzAccount(s) == nil, "\(s)") }
        #expect(BillCheck.nzAccount("01-902-0068389-00") == "01-0902-0068389-00")
        #expect(BillCheck.nzAccount("08-6523-1954512-001") == "08-6523-1954512-001")
        #expect(BillCheck.nzAccount("26-2600-0320871-032") == "26-2600-0320871-032")
    }
    @Test func copiedDetailsFollowTheOrderOfTheBankApp() throws {
        let bills = try all("bills")
        let nzCase = try #require(bills.first { $0["id"]?.text == "new-zealand-words" })
        let nz = BillRead.read((nzCase["pages"]?.items ?? []).map(words), codes: [], today: today)
        #expect(BillCopy.rows(nz).map(\.title) == ["Payee", "Account", "Amount", "Particulars", "Code", "Reference"])
        #expect(BillCopy.all(nz) == "Example Power Limited\n01-0902-0068389-00\n184.50\nPOWER 417\n0402\n2026-0417")
        let particulars = BillCopy.rows(nz)[3]
        #expect(particulars.copy == "POWER 417" && "Copy \(BillCopy.noun(particulars.title))" == "Copy particulars")
        let auCase = try #require(bills.first { $0["id"]?.text == "australia-bpay" })
        let au = BillRead.read((auCase["pages"]?.items ?? []).map(words), codes: [], today: today)
        #expect(BillCopy.rows(au).map(\.title) == ["Biller code", "Reference (CRN)", "Amount"])
        #expect(BillCopy.all(au) == "75556\n123456789012\n245.00")
    }
    /// A model cannot bring in a name or a number that the bill does not have.
    @Test func anAnswerCountsOnlyWithWordsOfThePage() throws {
        for c in try all("answers") {
            let said = Dictionary(uniqueKeysWithValues: (c["said"]?.fields ?? []).map { ($0.key, $0.value.text ?? "") }), kept = Dictionary(uniqueKeysWithValues: (c["kept"]?.fields ?? []).map { ($0.key, $0.value.text ?? "") })
            #expect(BillRead.kept(said, words(c["page"]), today: today) == kept, "\(c["id"]?.text ?? "")")
        }
    }
    @Test func aModelIsAskedOnlyForWhatTheRulesDidNotFind() {
        let page = ["Seminarhaus am See", "Offener Posten 240 Euro", "Überweisen an Beispiel Seminare, DE89 3704 0044 0532 0130 00"]
        var b = BillRead.read([page], codes: [], today: today)
        #expect(BillAsk.needs(b) && BillAsk.missing(b).contains("amount") && !BillAsk.system(["amount"]).contains("\"payee\""))
        let said = BillAsk.answer("Here it is:\n```json\n{\"payee\": \"Beispiel Seminare\", \"amount\": \"240 Euro\", \"due\": \"\", \"account\": \"DE71110220330123456789\"}\n```")
        b.add(BillRead.kept(said, page, today: today))
        #expect(b.payee == .init("Beispiel Seminare", .compare) && b.amount == .init("240.00", .compare) && b.account == .init("DE89370400440532013000", .sum) && b.due.value == nil)
        #expect(BillAsk.answer("I cannot read it").isEmpty)
    }

    /// The same as the test of `BillAnswer` of the Android app: beside a code only the day to pay by is asked.
    @Test func aBillWithACodeAsksOnlyForTheDayItLacks() throws {
        func read(_ id: String) throws -> Bill {
            let c = try #require(try all("bills").first { $0["id"]?.text == id })
            return BillRead.read((c["pages"]?.items ?? []).map(words), codes: (c["codes"]?.items ?? []).compactMap { $0["text"]?.text }, today: today)
        }
        let open = try read("reminder-cut-off-only"), cut = try #require(try all("bills").first { $0["id"]?.text == "reminder-cut-off-only" })["pages"]?.items?.map(words)
        let lines = (cut ?? []).flatMap(\.self)
        let full = try read("reminder-with-code")
        #expect(BillAsk.open(open, lines, today: today) == ["due"] && BillAsk.open(full, lines, today: today).isEmpty)
        #expect(BillAsk.open(open, ["Muster Praxis GmbH", "Betrag 85,50 EUR", "vom 01.01.2019"], today: today).isEmpty, "no date near on the page")
        var b = open
        let page = words(try #require(try all("answers").first { $0["id"]?.text == "due-beside-a-code" })["page"])
        b.add(BillRead.kept(["due": "27.12.2026"], page, today: today))
        #expect(b.due == .init("2026-12-27", .printed))
    }
    @Test func theDayToPayBySaysWhereItComesFrom() throws {
        var b = Bill(); b.due = .init("2026-12-27", .printed)
        let d = try #require(BillWords.day("2026-12-27"))
        #expect(BillWords.due(b, today: today) == "Due \(d). From the bill.")
        b.due = .init("2026-12-27", .typed)
        #expect(BillWords.due(b, today: today) == "Due \(d)")
    }

    @Test func datesAndAmountsAreRealOnes() {
        #expect(BillCheck.days("am 31.2.2026, 1. März 2027, December 28, 2026 und 2026-12-01") == ["2027-03-01", "2026-12-28", "2026-12-01"])
        #expect(BillCheck.days("À payer avant le 10 janvier 2027, puis le 1er août 2027, 3 de enero de 2027, 4 dicembre 2026") == ["2027-01-10", "2027-08-01", "2027-01-03", "2026-12-04"])
        #expect(BillCheck.days("Rechnung 12 Positionen 2026, 3 Marken 2026-12-10").first == "2026-12-10")
        #expect(BillSums.sums("1.234,56 € 1,234.56 10.12.2026 19,00 % 5,99") == [123_456, 123_456, 599])
        #expect(BillCheck.one("240 Euro") == 24_000 && BillCheck.one("EUR 1.200,-") == 120_000 && BillCheck.one("12 oder 13") == nil)
    }
    @Test func theLinkOfSlovakBanksIsMadeFromTheFields() {
        let u = BillCode.payme(payee: "Alice & Co", account: "SK6807200002891987426353", amount: "8.59", reference: "Lunch + tea", due: "2028-04-30")
        let p = BillCode.read(u?.absoluteString ?? "")
        #expect(p?.payee == "Alice & Co" && p?.reference == "Lunch + tea" && p?.due == "2028-04-30" && p?.amount == "8.59" && p?.account == "SK6807200002891987426353")
        #expect(BillCode.payme(payee: "Alice", account: "DE71110220330123456789", amount: "1.00", reference: nil, due: nil) == nil)
    }

    @Test func aUpiCodeIsHandedOverUnchangedAndNeverMade() throws {
        let upi = "upi://pay?pa=merchant%40pspbank&pn=MyNameHere&tr=15330175804633937&tn=Test%20deposit%2015330175804633937%20DH0490&am=5000&cu=INR&mc=621"
        let p = try #require(BillCode.read(upi))
        #expect(p.kind == .upi && p.text == upi && p.payee == "MyNameHere" && p.account == "merchant@pspbank" && p.amount == "5000.00" && p.currency == "INR")
        #expect(BillCode.make(payee: "Example Shop", account: "merchant@pspbank", amount: "5000.00", currency: "INR", reference: nil) == nil)
        let printed = BillRead.read([["Example Shop", "UPI ID: shop%40bank", "Amount: INR 50.00"]], codes: [], today: today)
        #expect(printed.code == nil && printed.scheme == nil)
        #expect(BillAsk.system(["particulars", "code", "biller"]).contains("particulars") && BillWords.mark(.compare, scheme: "au", field: "reference") == "Compare with the bill")
    }
}
