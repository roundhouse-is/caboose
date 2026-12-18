---
type: Log Entry
title: "Health folder phase 1 and lock on iPhone"
description: "Implemented slices 1 to 4 plus biometric lock for the Your health folder on iPhone, verified against health.json shared vectors, unit tests and UI tests."
tags: [log, ios, health, folder]
kind: Update
status: stable
---

Built [phase 1 of the health folder](../../design/health-folder.md#phase-1-build) and the biometric lock on iPhone across five slices, each tested first against the shared cases in `health.json`:

1. **Your health** (`950004a4`): step 1 button and start card in `UI/FolderMany.swift`, `Folder.kindName` and `FolderCopy.Row.kind`, health page parts in `UI/FolderPage.swift` with no top summary sentences, and tail matching by name only in `Folders/FolderTail.swift`.
2. **Medicines and repeat order** (`71353803`): `FolderEntry.Kind.medicine`, `Doubt.awaits`, pure `Folders/HealthOrders.swift`, `HealthMedicinesPart`, medicine/practice/order sheets, Your turn rows in `Actions/ActionsDesk.swift`, and two 09:00 reminders in `Folders/FolderRemind.swift` and `Folders/FolderBell.swift`.
3. **Reading papers** (`22c80efc`): `FolderEntry.Kind.diagnosis`, exact reading instructions and pure `HealthCheck` in `Folders/HealthRead.swift`, `FolderTold.health`, **Check these**, **Diagnoses**, chronic toggling, and **Link it**.
4. **Explain this report** (`247b6a1c`): **Explain this report** on paper rows and `UI/PaperViewer.swift`, **Explain the letter** on diagnoses, `App/ExplainTail.swift` (guide before the language line in the first user message tail, stored in `Entry.tail`), `ExplainChats` in `folder-links.json`, and the fixed **Whom to call** card.
5. **The lock** (`8251ee7b`): `Folder.locked` and `FolderCopy.Row.locked`, `Folders/HealthLock.swift` (`LocalAuthentication` with passcode fallback and 5-minute away timer), `.completeFileProtection` on health files, tail exclusion, `FolderTool` refusal (`"the folder is locked"`), start card choice, `"Your health, locked"` shelf row, and lock gates on `FolderPage` and `ChatScreen`.

All health UI strings live in `Folders/HealthWords.swift` and are checked against `never.words`. On the simulator phone dialing is unavailable, so **Call the practice** is hidden there by `canOpenURL(tel:)`.
