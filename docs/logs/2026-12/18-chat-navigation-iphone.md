---
type: Log Entry
title: "Chat navigation and Live back on iPhone"
description: "The iPhone app now keeps a temporary chat as a dashed row in Chats, marks and focuses the chat just left, shows unseen dots and folder labels, and applies the single Live back rule."
tags: [log, navigation, chat, ios, live, accessibility]
kind: Feature
status: stable
---

Built the iPhone chat navigation and Live back rules from [Moving between chats](../../design/chat-navigation.md):

- **Temporary chat row**: A temporary chat with messages stays in memory as one dashed row on top of Chats (`"Not saved. Gone when you open another chat"`) until another chat or a new chat opens, or the app closes. Empty temporary chats still drop immediately.
- **Marked row and focus**: Leaving a chat or ending standalone Live marks that row in Chats with a solid raised surface and leading bar (`isSelected`), scrolls it into view, and moves VoiceOver focus to it. Section headers in plain lists sit on a solid ground and titles wrap up to three lines without mid-word truncation at the largest text size.
- **Unseen dot and folder label**: Answers that finish while their chat is not open set an unseen dot (`"An answer is ready"`) until that chat opens. Chats linked to a kept or closed folder carry the folder's name label, and search in Chats matches linked folder names.
- **Live back rule**: Both Talk anytime and One at a time follow one rule on back and edge swipe: open sheets close first, a waiting approval sheet hides without answering yes or no, and otherwise back ends the talk like End, keeps spoken words including active realtime turns, and lands in the origin chat or on Chats with the saved talk's row marked.
- **Tests and shots**: `ChatNavigationTests` (6 tests) and `ChatNavigationUITests` (6 tests) cover temporary rows, marked rows, unseen dots, folder labels, and Live back; breaking `LiveBack.decide` on purpose made `ChatNavigationTests` fail, and restoring it passed. Touched iOS unit suites (`ChatNavigationTests`, `FolderTests`, `InkTests`, `LiveTests`, `LiveWayTests`) passed (112 tests in 5 suites), full `CabooseTests` with CI push flags passed (1445 tests in 160 suites), and `make lint test` and `make docs/check` passed. Saved 16 screenshots (light and dark, normal and largest text, for `chats`, `chats-rows`, `live`, and `live-back`) in the shared `nav-iphone-shots` folder.
- **Docs**: Added `CABOOSE_SEED_NAV` to [Debug launch flags](../../reference/debug-flags.md).
