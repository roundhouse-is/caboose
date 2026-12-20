---
type: Log Entry
title: "Google ML Kit Document Scanner on Android"
description: "Added ML Kit Document Scanner behind DocumentScanner across chat, bill, folder paper and shopping receipt capture with TakePicture fallback, Settings toggle, privacy disclosures and licence notice."
tags: [log, android, scanner, privacy]
kind: Update
status: stable
---

Android (`play` and `full` flavors) now uses `com.google.android.gms:play-services-mlkit-document-scanner:16.0.0` behind `app.caboose.scan.DocumentScanner` for every paper capture flow, keeping `ActivityResultContracts.TakePicture` as the fallback.

## Changes

| Area | What changed |
|---|---|
| Pure rules | `scan/ScanPlan.kt` and `ScanPlanTest.kt` cover setting, Play services, module availability, launch failures, cancel vs error, flow page limits, PDF preference and disclosure copy |
| Scanner wrapper | `scan/DocumentScanner.kt` wraps `GmsDocumentScanning` (`SCANNER_MODE_FULL`, gallery import off, JPEG pages plus PDF where a flow stores one paper), pre-installs via `ModuleInstallClient` without blocking, and exposes `ScannerHub` for UI test fakes |
| Entry points | Wired `Chat.kt` (attachments and bill/letter scan), `FolderAddSheet.kt` (photo and expense receipt), `FolderPapersUi.kt` (Add a paper and Take it again) and `ShopReceipt.kt` (plus warm-up in `ShopUi.kt`) |
| Setting and notices | Added phone-local `googleScanner` (default on) in `Prefs.kt`, **Scanning** row in Settings, **More** (off makes no ML Kit call), and Google ML Kit terms in `AboutUi.kt` |
| Privacy and policy | Updated `docs/reference/store-privacy-answers.md`, `docs/reference/play-policy.md`, `site/privacy/index.html`, `Makefile`, `docs/usage/` and `docs/architecture/folders.md` |
| Debug flags | Added `ScannerBuild` (debug + release twin) with `seed_scanner` and `scanner_theme` in `docs/reference/debug-flags.md` |

## Limits

The emulator has no Google Play services, so the ML Kit UI itself cannot run there; fallback, setting and fake-scanner UI paths are tested instead.
