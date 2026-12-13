---
type: Architecture
title: Adaptive layouts
description: The window rules in ui/Adaptive.kt, two panes, the details panel, keyboard shortcuts, and what is tested.
status: stable
tags: [layout, accessibility, ui]
---

# Adaptive layouts

Behaviour for the user is in [Layouts on tablets, foldables and large text](../usage/adaptive-layouts.md). The design is in [the design page](../design/live-vision-widget-adaptive.md).

| Code | Holds |
|---|---|
| `ui/Adaptive.kt` | Window rules, `Constrained`, `ListDetail`, the rail |
| `ui/Sidebar.kt` | The sidebar and its conversation list |
| `ui/PanelLogic.kt`, `ui/SidePanel.kt` | What the details panel shows, and how it is drawn |
| `ui/TimetablePane.kt`, `ui/ToolsPane.kt`, `ui/SettingsPane.kt`, `ui/LibraryFiles.kt` | The second pane of each screen |
| `ui/Shortcuts.kt`, `ui/KeyHost.kt`, `ui/Palette.kt` | Key matching, what each key does, and the palette |

## Rules

`Adaptive` and `PanelRules` hold pure functions. `rememberWin()` reads `LocalConfiguration` (width, height, font scale) and builds a `Win`. No window library is used: the activity configuration already follows fold and multi-window resize.

| Rule | Value |
|---|---|
| Width class | Compact under 600 dp, Medium 600 to 839, Expanded 840 and over |
| Short window | Height under 480 dp caps Expanded to Medium (landscape phones) |
| Navigation | Compact bar, Medium rail (80 dp), Expanded sidebar (264 dp) |
| Split | Not Compact, and at least 560 dp beside the navigation, or 840 dp when the font scale is over 1.3 |
| List pane | What is left after 320 dp for the detail, from 240 dp up to 320 dp at Medium and 360 dp at Expanded |
| Details panel | 320 dp at Medium, 352 dp at Expanded. Docked when the thread keeps 320 dp, or 480 dp when the font scale is over 1.3, otherwise a sheet |
| Content width | Single-column screens centre at most 720 dp |
| Navigation text | The density font scale is capped at 1.3 inside the bar and rail. A label that still does not fit gets smaller |

## State across sizes

Saved state in Compose is keyed by position in the tree. A composable called from two branches of an `if` on the window size loses its state when the size changes. So `Constrained`, `ListDetail` and `ThreadWithPanel` each have one call site for their content, at every size. The draft, the mode and the attachments live in `ChatVm`, the first two in its `SavedStateHandle`. Picks in a list are saved as ids, not rows.

`MainActivity` has one `NavHost` in a `Row`, with the rail or sidebar before it and the bar under it. Beside a rail or sidebar the column around the `NavHost` adds the gesture inset that the bar adds on a phone.

## Panes

- **Library**: `LibraryScreen` beside `ChatScreen`, sharing one `ChatVm`. `history = false` leaves the History tab out when the sidebar lists the chats.
- **Timetable**: the board beside `RunPane`. The dialog on a phone and the pane draw the same `RunHistoryList`.
- **Tools**: the sub-screens that replace the list in one pane are drawn beside it in two.
- **Settings**: `Section` reports its title and state to `LocalSettingsIndex` and draws itself only when picked. A new section turns up in the list with no second registration. On a phone the list is the first page and a section is the next one; with two panes they sit side by side.

## Details panel

`PanelLogic` reads the stored messages and the running steps. It adds no table and no column. Memory counts as used when its text is in the frozen prompt of the chat or in the result of a memory search. Memories matched into the tail of a message are not stored, so the panel cannot list them. A temporary chat shows no memory.

Approvals stay inline in the thread at every size.

## Keyboard

`MainActivity.dispatchKeyEvent` matches the key and hands it to `KeyHost`. It sits on the activity because key events reach a composable only while something in it has focus. `Shortcut.worksIn` decides by route: Live takes only its own two keys. Esc goes back only from Settings. In Chat or Live that would leave the app or end the call. A sheet has its own window, so the details sheet handles its own keys with `closeOnKeys`. The palette lists only what the server offers.

## Accessibility

Panes carry `paneTitle` semantics (Navigation, Conversations, Library, Thread, Details and so on). Destinations are `Role.Tab` with `selected`. Touch rows are at least 48 dp tall and grow with text.

## Tests

| Test | Covers |
|---|---|
| `AdaptiveTest` | Breakpoints, the landscape-phone cap, navigation choice, the split and list rules at 100% and 200% font, the navigation font cap |
| `PanelLogicTest` | Turns, memory and files of a chat, and when the panel docks and opens |
| `ShortcutsTest` | Key matching, the keys Live keeps, Enter to send, and what the palette finds |
| `PanesTest` | The next runs, the permission list and the order of settings sections |

Rendering, TalkBack and fold behaviour need a device or an emulator.
