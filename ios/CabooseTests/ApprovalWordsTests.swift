import Foundation
import Testing
@testable import Caboose

/// Plain-words browser approval cards checked against shared `browser-approvals.json` vectors and parsed fields without WebKit.
/// Live fixture tests in WebKit are in `ApprovalWordsWebKitTests`.
@MainActor struct ApprovalWordsTests {
    private func actOf(_ name: String) throws -> Act {
        switch name {
        case "send": return .send
        case "buy": return .buy
        case "post": return .post
        case "delete": return .delete
        case "submit": return .submit
        case "unsure": return .unsure
        default: Issue.record("Unknown act: \(name)"); throw ToolFault("Unknown act: \(name)")
        }
    }

    @Test func sharedVectorsMatchOnIphone() throws {
        let root = try vectors("browser-approvals")
        let cases = try #require(root["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let fields = (c["fields"]?.items ?? []).map { f in
                FormField(
                    label: f["label"]?.text ?? "",
                    value: f["value"]?.text ?? "",
                    type: f["type"]?.text ?? "",
                    name: f["name"]?.text ?? "",
                    ac: f["ac"]?.text ?? "",
                    secret: f["secret"]?.flag == true
                )
            }
            let card = ApprovalWords.card(
                act: try actOf(c["act"]?.text ?? ""),
                host: c["host"]?.text ?? "",
                buttonLabel: c["button"]?.text ?? "",
                form: c["form"]?.flag == true,
                fields: fields,
                formText: c["formText"]?.text ?? ""
            )
            let exp = c["expect"]
            #expect(card.title == exp?["title"]?.text, "\(name) title")
            #expect(card.host == exp?["host"]?.text, "\(name) host")
            #expect(card.lines == (exp?["lines"]?.items ?? []).compactMap(\.text), "\(name) lines")
            #expect(card.consequence == exp?["consequence"]?.text, "\(name) consequence")
            #expect(card.head == exp?["head"]?.text, "\(name) head")
            let full = ([card.title, card.host] + card.lines + [card.consequence, card.summary()]).joined(separator: "\n")
            for bad in (c["forbid"]?.items ?? []).compactMap(\.text) {
                #expect(!full.contains(bad), "\(name) leaked forbidden text '\(bad)' in \(full)")
            }
        }
    }

    @Test func parsedElementBlanksPasswordCodeAndCardValuesBeforeCardFormatting() throws {
        let raw = #"""
        {
          "i": 3,
          "tag": "button",
          "type": "submit",
          "text": "Send message",
          "name": "",
          "href": "",
          "form": "/send",
          "formText": "Note\nPassword\nCode\nCard\nSend message",
          "fields": [
            {"label": "Note", "value": "Table for two at 19:00", "type": "text", "name": "note", "ac": "", "secret": false},
            {"label": "Password", "value": "invented-pass-99", "type": "password", "name": "password", "ac": "", "secret": false},
            {"label": "Code", "value": "482910", "type": "text", "name": "otp", "ac": "one-time-code", "secret": false},
            {"label": "Card", "value": "4111 1111 1111 4242", "type": "text", "name": "card_number", "ac": "cc-number", "secret": false}
          ]
        }
        """#
        let el = try #require(Snapshots.parseEl(raw))
        #expect(!el.fields[0].secret)
        #expect(el.fields[1].secret && el.fields[1].value.isEmpty)
        #expect(el.fields[2].secret && el.fields[2].value.isEmpty)
        #expect(el.fields[3].secret && el.fields[3].value.isEmpty)

        let card = ApprovalWords.card(act: .send, host: "rooms.example", buttonLabel: "Send message", form: el.form, fields: el.fields, formText: el.formText)
        #expect(card.lines == ["Send this on rooms.example?", "The note: \"Table for two at 19:00\""])
        let joined = (card.lines + [card.summary()]).joined(separator: "\n")
        #expect(!joined.contains("invented-pass-99"))
        #expect(!joined.contains("482910"))
        #expect(!joined.contains("4111"))
    }
}
