import SwiftUI

/// The line under the newest answer when `FolderOffers` found a matter in it. **Yes** begins the folder with the mail that the line is about.
struct FolderOfferLine: View {
    let chat: ChatModel, answer: Entry
    var body: some View {
        let offers = chat.app.folders.offers
        if let id = chat.chat?.id, let orderOffer = chat.app.shop.chatOffers.offer(for: id, answerId: answer.id) {
            ShopOrderOfferLine(chatId: id, offer: orderOffer)
        } else if let id = chat.chat?.id, chat.app.shop.giftOffers.offer(for: id, answerId: answer.id) != nil {
            GiftOfferCard(chat: chat, answer: answer)
        } else if let id = chat.chat?.id, let l = offers.lines[id], l.answer == answer.id, chat.tracks {
            SuggestionCardView(line: "Keep track of this? Caboose can make a folder for these mails.", button: "Make a folder", onAccept: {
                chat.acceptSuggestion(.folder, entryId: answer.id)
                chat.keepTrack(l)
            }, onDecline: {
                chat.declineSuggestion(.folder, entryId: answer.id)
                offers.done(id)
            })
        }
    }
}

/// Above the text box of a chat that was begun from the page of a folder. So the next question needs no name, for the person and for the model.
struct FolderStrip: View {
    let chat: ChatModel
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if chat.exchange == nil, let id = chat.about, let f = chat.app.folders.folder(id), f.state == .kept || f.state == .closed {
            HStack(spacing: 0) {
                Button { router.path.append(.folder(f.id)) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        if !type.isAccessibilitySize { Stencil("About this folder") }
                        Text(f.shown).voice(.small, Ink.text).lineLimit(type.isAccessibilitySize ? 2 : 1).multilineTextAlignment(.leading)
                    }
                    .padding(.leading, 12).overlay(alignment: .leading) { Rectangle().fill(Ink.red).frame(width: 3) }
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityLabel("About this folder: \(f.shown)").accessibilityHint("Opens the folder")
                Button("Remove the folder from this chat", systemImage: "xmark") { chat.about = nil }.labelStyle(.iconOnly).foregroundStyle(Ink.text).frame(minWidth: 48, minHeight: 48).contentShape(.rect)
            }
            .padding(.leading, 12).padding(.top, 6)
        }
    }
}

/// What a talk in Live did with a folder: what was noted, with a way back, or the place to go on by hand, since nobody picks mails by voice.
/// `leave` ends the talk, and opens the folder when it has one.
struct LiveFolder: View {
    let chat: ChatModel, leave: (UUID?) -> Void
    var body: some View {
        if let e = card, let s = FolderSlip(e.text), let f = chat.app.folders.folder(s.folder) {
            VStack(spacing: 10) {
                if let p = s.people { PeopleChatCard(entry: e, card: p, chat: chat, leave: { leave(nil) }).multilineTextAlignment(.leading) }
                else if !s.noted.isEmpty {
                    let said = f.entries.filter { $0.said && s.noted.contains($0.id) }.sorted { $0.id < $1.id }
                    Text(said.isEmpty ? "Taken out again" : "Noted in \(f.shown)").voice(.small, Ink.soft)
                    ForEach(said) { Text(FolderWords.line($0)).voice(.body) }
                    if !said.isEmpty, f.state == .kept {
                        Button("Undo") { chat.undoNote(e); AccessibilityNotification.Announcement("Taken out again").post() }.buttonStyle(WordButton(color: Ink.text)).frame(minWidth: 48, minHeight: 48)
                            .accessibilityLabel("Undo, take this out of \(f.shown)")
                    }
                } else if let p = s.plan {
                    Text(p.title).voice(.strong)
                    Text(p.missing == nil ? "It is on the card in the chat, with Use this plan." : p.why).voice(.small, Ink.soft)
                    Button("End and open the chat") { leave(nil) }.buttonStyle(OutlineButton())
                } else if f.state == .offer {
                    Text(f.shown + (f.inside == 0 ? "" : ", " + FolderWords.mails(f.inside))).voice(.strong)
                    Text("Pick the mails on the card in the chat. Nothing is kept before that.").voice(.small, Ink.soft)
                    Button("End and open the chat") { leave(nil) }.buttonStyle(OutlineButton())
                } else {
                    Text(f.shown).voice(.strong)
                    Button("End and open the folder") { leave(f.id) }.buttonStyle(OutlineButton())
                }
            }
            .multilineTextAlignment(.center).frame(maxWidth: .infinity)
        }
    }
    /// The newest card of a folder since the last question.
    private var card: Entry? { chat.entries.reversed().prefix { $0.role != .user }.first { $0.kind == .folder } }
}
