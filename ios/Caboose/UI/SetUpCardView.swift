import SwiftData
import SwiftUI

/// The card of `set_up_from_link` under the answer: the offer with Not now and Set up, the receipt with Undo and Read it, or one quiet line.
/// Which one comes from what is stored, so Undo brings the offer back and a chat opened later shows what is true now.
struct SetUpCardView: View {
    let step: Step
    let offer: SetUpOffer
    let chat: ChatModel
    let entry: Entry
    @Query private var skills: [Skill]
    @Environment(\.dynamicTypeSize) private var type
    @State private var reading: Skill?
    @State private var fault = ""

    var body: some View {
        let saved = offer.skill.flatMap { k in skills.first { $0.name == k.name } }
        let service = SetUpLink.service(chat.app.connections.all, offer)
        Group {
            switch SetUpLink.state(service: offer.service != nil, skill: offer.skill != nil, serviceAdded: service != nil, skillSaved: saved != nil, dismissed: offer.dismissed) {
            case .offer: offered(SetUpLink.words(offer))
            case .receipt: receipt(SetUpLink.words(offer), saved, SetUpLink.takeOut(offer, service: service?.id, skill: saved?.key, head: saved?.head ?? 0))
            case .dismissed: Text("Not set up.").voice(.small, Ink.soft).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("setup-dismissed")
            }
        }
        .sheet(item: $reading) { s in
            NavigationStack {
                SkillView(skill: s).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { reading = nil }.tint(Ink.text) } }
            }
            .environment(chat.app)
        }
    }

    private var large: Bool { type.isAccessibilitySize }

    private func offered(_ w: SetUpLink.Words) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                Text(w.title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                // The reason why a service is left out stays at every size; the usual line steps aside at the largest text.
                if !large || offer.newer && offer.service == nil { Text(w.note).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            if let s = offer.service { part("Service", s.name, w.serviceLine ?? "", host: Address.host(s.url)) }
            if let k = offer.skill { part("Skill", k.name, (large ? w.skillLineLarge : w.skillLine) ?? "") }
            if !fault.isEmpty { Text(fault).voice(.small, Ink.redText).fixedSize(horizontal: false, vertical: true) }
            ActionPair {
                Button("Not now") { chat.notNow(step, entry) }.buttonStyle(OutlineButton())
            } main: {
                Button(w.button) {
                    do { try chat.setUp(step, entry); fault = "" } catch { fault = error.told("It could not be set up. Try again.") }
                }
                .buttonStyle(MainButton())
            }
            .padding(.top, 2)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .accessibilityIdentifier("setup-card")
    }

    private func part(_ heading: String, _ name: String, _ line: String, host: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Stencil(heading, Ink.soft)
            Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true)
            Text(line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            if let host { Text(host).voice(.mono, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 2) }
        }
        .padding(.top, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .top) { Rule() }
        .accessibilityElement(children: .combine)
    }

    private func receipt(_ w: SetUpLink.Words, _ saved: Skill?, _ take: SetUpLink.TakeOut) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if offer.service != nil, let done = w.serviceDone {
                line(done, offer.auto ? w.serviceDoneLineAuto : w.serviceDoneLine, lit: true)
            }
            if let k = offer.skill {
                let on = saved?.ready == true
                line(on ? "\(k.name) is on" : w.skillDone ?? "", saved?.reviewed == true ? nil : w.skillDoneLine, lit: on)
            }
            if !take.stays.isEmpty { Text(take.stays).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if take.service || take.skill || saved?.reviewed == false {
                ActionPair {
                    if take.service || take.skill { Button("Undo") { chat.app.undoSetUp(offer) }.buttonStyle(OutlineButton()) }
                } main: {
                    if let saved, !saved.reviewed { Button("Read it") { reading = saved }.buttonStyle(MainButton()) }
                }
                .padding(.top, 2)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.green, fill: Ink.greenFill)
        .accessibilityIdentifier("setup-receipt")
    }

    /// A green lamp for what is there and in use, a hollow one for what waits for the person.
    private func line(_ title: String, _ sub: String?, lit: Bool) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Group {
                if lit { Circle().fill(Ink.green) } else { Circle().strokeBorder(Ink.soft, lineWidth: 2) }
            }
            .frame(width: 10, height: 10).firstLine(of: .strong).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                if let sub { Text(sub).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }
}
