---
type: Design
title: Paired desktop worker
description: Discovery, architecture options and UX mockups for a Tendril-paired desktop worker that gives the phone remote tools (browser, terminal, files) and a measured S/M/L local model while keeping the phone as the core.
status: draft
tags: [design, desktop, pairing, tendril, mcp, models, ux, android, ios]
---

# Paired desktop worker

**Verdict.** Viable and strategically distinct, conditional on three Phase 0 measuring spikes before writing app or desktop code. Keeping the **phone as the core** (chats, folders, memory, timetable, approvals) and treating the **desktop as an optional paired worker and local model server** over Tendril closes the biggest gaps in today's LAN-only "own computer" path without duplicating Nocturne or Roundhouse.

**Discovery only.** This page records product discovery, architecture options, and UX mockups. No app or desktop code exists. All people, computers, phones, folders, domains, and verification codes on this page and in the mockups under `design/desktop-worker/` are invented. Reference date: 20 December 2026.

## Required doc changes if approved

| File | Current text | Proposed change |
|---|---|---|
| `AGENTS.md` (Non-goals) | "No desktop or pairing work for now." | "Desktop worker is an optional paired companion; the phone stays the core and sole store of chats, memory and consent." |
| `AGENTS.md` (Non-goals) | "No server component. The gateway does the model work and does not host MCP servers; the app is the MCP client." | "No hosted cloud server component; an optional Tendril relay is an untrusted byte pipe (public or self-hosted). The desktop worker exposes tools as a local MCP server over Tendril." |
| `AGENTS.md` (Invariant 4) | Phone approvals via ADR 0003 | Add: desktop actions carry dual enforcement (default-deny Tendril grants on the desktop plus Caboose approval cards on the phone). |
| `docs/overview.md` (Out of scope) | "Desktop and phone-to-desktop pairing." and "Platforms other than Android and iPhone." | Narrow to exclude a standalone desktop Caboose client while allowing the paired desktop worker companion. |

## 1. Discovery

### Who it is for

| Profile | Core need | Why a phone alone falls short |
|---|---|---|
| Home PC owner | Zero-config private AI without binding `0.0.0.0`, finding IP addresses, or editing firewalls | Today's own-computer path needs CLI flags, LAN IPs, and stays unreachable outside the house |
| Developer away from desk | Check failing builds, inspect logs, or run a bounded command from the phone | Phone has no access to desktop repos, local toolchains, or test runners |
| Life-admin user | Read local documents or fetch PDFs from desktop-only web portals | Mobile WebViews break on legacy portals; personal archives sit in local folders |
| Privacy-first user | Run local inference on home hardware while travelling, without cloud accounts | Needs end-to-end encryption over untrusted networks with explicit consent |

### Four concrete scenarios

| Scenario | User prompt on phone | Desktop worker role | Approval and privacy |
|---|---|---|---|
| 1. Commute test failure check (Terminal + Files) | Maya asks on the train why `invoice-pdf` tests failed on `branch/tax-2026` | Reads git branch and proposes `pytest tests/test_vat.py` in `Projects/invoice-pdf` | Phone shows amber gate with exact command and folder; Maya taps **Allow once**; only command output returns |
| 2. Broken web portal (Browser agent) | Jonas asks to fetch his quarterly PDF from `stadtwerke-example.test` | Isolated desktop browser opens portal, pauses on sign-in or download, retrieves PDF for `Your bills` | Phone approves download and any form submit; isolated profile keeps credentials off phone |
| 3. Local folder lookup (Files) | Priya at a repair shop asks for her boiler warranty period in `Documents/House` | Reads only files matching `files.read:/Users/priya/Documents/House/*` | Verbatim quote returns to phone; folder never syncs to a cloud drive |
| 4. Away-from-home private inference (S/M/L model) | Lukas on mobile data photographs a handwritten note | `Studio PC` receives the encrypted request via Tendril relay and runs the measured **Medium (M)** model | End-to-end encrypted (`Noise_XXhfs`); relay sees metadata only, never photo or text |

### What it gives over today's "own computer" and Roundhouse

Baseline docs: [effortless home models](effortless-home-models.md), [My own computer on iPhone](iphone-home-computer.md), and [Use your own computer](../usage/own-computer.md).

| Dimension | Today's "own computer" | Roundhouse | Paired desktop worker (Tendril) |
|---|---|---|---|
| Setup | Enable `0.0.0.0` binding, type LAN IP, handle firewall | Operator cluster setup, endpoint URL and API key | Scan one QR code, verify SAS on both screens |
| iPhone discovery | Blocked on Apple's `com.apple.developer.networking.multicast` entitlement | Manual URL and key | Camera QR scan, zero multicast entitlement needed |
| Away from home | Unreachable outside Wi-Fi (no built-in tunnel) | Reachable via tailnet or HTTPS gateway | Automatic signed route ladder: LAN, overlay, Tendril relay |
| Transport security | Often plain HTTP on LAN; bearer key in memory | HTTPS + API key | Hybrid PQ `Noise_XXhfs` E2E encryption, per-device keys |
| Desktop tools | None (models only) | None (model orchestration only) | Browser, coding terminal, scoped files via MCP |
| Model lifecycle | User installs and tunes Ollama, LM Studio, or Lemonade | Fleet scheduling across managed GPUs | Embedded loopback engine with measured S/M/L sizing |
| Multi-node fleet | No | Yes (core strength) | No (one desktop worker per pairing; Roundhouse stays the fleet choice) |

### Comparable peers and companions

| Product | Who is core | Transport | Remote tools | Local model hosting | Gap Caboose fills |
|---|---|---|---|---|---|
| **Nocturne** | Desktop | Cloudflare quick tunnel or `tsnet` helper; web PWA phone client | Capture/ask/read only (no shell, files, or browser) | Yes (embedded Lemonade, 4 tiers) | Caboose inverts it: phone stays core, native iOS/Android apps, Tendril E2E, full MCP tools |
| **Claude Code Remote Control / Codex / Copilot `--remote`** | Cloud or desktop terminal | Vendor cloud relay | Single coding session only | No (vendor cloud models) | Vendor-neutral, local model option, non-coding life admin and browser tasks |
| **Happy Coder / Happy Desktop** | Desktop daemon | E2E encrypted relay | Coding agents (Claude, Codex, Gemini) | No | Coding-only; desktop owns sessions rather than phone-first life assistant |
| **OpenClaw** | Persistent desktop daemon | Bridges into WhatsApp, Telegram, Slack, iMessage | Shell, files, browser | External API or local runner | Routes through third-party messaging clouds; weaker structured mobile consent UI |
| **AnythingLLM Desktop + Mobile / Ollama + Local AI Helper** | Desktop | QR pair over LAN or Tailscale | Limited or none on phone bridge | Yes (Ollama, llama.cpp) | Lacks default-deny cryptographic grants, seamless relay fallback, and unified phone approvals |
| **KDE Connect** | Peer utilities | LAN only | Clipboard, media, file push, shell presets | No | No away-from-home relay, no agent MCP protocol, no model hosting |

### Risks and mitigations

| Risk | Severity | Mitigation |
|---|---|---|
| Scope creep into building a full second desktop app | High | Phase 1-2 is a tray daemon plus compact control window only; defer two-way chat viewport to Phase 3 |
| Laptop asleep, closed, or offline while away | High | Honest status on phone, queued messages and optional spare-server prompt per [effortless home models](effortless-home-models.md#d-asleep), opt-in **Stay awake on power** switch |
| Remote shell or file blast radius (stolen phone, prompt injection) | High | Default-deny Tendril grants, canonical path checks, mandatory phone approval card, desktop **Pause / Stop**, permanent key revocation |
| Relay latency or bandwidth limits for token streaming and PDFs | Medium | Happy Eyeballs races LAN (0 ms) and overlay (250 ms) before relay (500 ms); measure overhead in Spike 0A |
| Cross-platform desktop packaging, drivers, and code signing | Medium | Reuse Nocturne's Tauri 2 + embedded engine packaging patterns; probe Vulkan/ROCm/Metal before claiming GPU acceleration |
| App Store and Play Store review friction | Medium | Zero code executes on the phone; clear data-destination disclosures; camera QR only; 16 KB ELF alignment on Android |

## 2. Architecture

### System topology

```mermaid
flowchart LR
    subgraph Phone["Phone (Caboose Core)"]
        UI["Chats, Folders, Memory, Approvals"]
        MC["MCP Client and ModelServers"]
        PT["Tendril FFI (Kotlin / Swift)"]
        UI <--> MC
        MC <--> PT
    end

    subgraph Pipe["Untrusted Byte Pipes"]
        LAN["Direct LAN"]
        OVL["Overlay / VPN"]
        RLY["Tendril Relay (public or self-hosted)"]
    end

    subgraph Desk["Desktop Worker"]
        DT["Tendril Host (Rust)"]
        GE["Grant Enforcer (default deny)"]
        MCP["Local MCP Server (Files, Terminal, Browser)"]
        ENG["Loopback Engine (lemond / llama-server)"]
        TW["Tray + Control Window"]
        DT <--> GE
        GE <--> MCP
        GE <--> ENG
        TW <--> DT
        TW <--> GE
    end

    PT <== "Noise_XXhfs E2E Session" ==> LAN
    PT <== "Noise_XXhfs E2E Session" ==> OVL
    PT <== "Noise_XXhfs E2E Session" ==> RLY
    LAN <==> DT
    OVL <==> DT
    RLY <==> DT
```

### Shape options and recommendation

| Option | Description | Pros | Cons | Verdict |
|---|---|---|---|---|
| A. Daemon only (CLI/service) | Headless background process, QR in terminal | Smallest build footprint | Unusable for non-technical users; hard to show SAS, download progress, or emergency Pause | Reject |
| **B. Tray daemon + compact control window** | Menu-bar/tray icon, pairing QR dialog, one window for phone, grants, model size, activity log | Matches Nocturne's simplicity; low surface area; keeps phone strictly as core | Cannot type into Caboose chats from desktop keyboard | **Recommend for Phase 1-2** |
| C. Full desktop app (two-way chat) | Adds a desktop chat window connected to the phone | Nice when already sitting at the desk | High effort; risks duplicating Android/iOS UX and creating split-brain chat stores | **Defer as optional Phase 3 viewport** |

### Connection direction and one-way vs two-way

- **Transport direction:** The **phone always dials the desktop**. Mobile OSes suspend background listeners, whereas a desktop stays reachable on LAN, overlay, or a Tendril relay mailbox.
- **Route ladder:** One signed QR carries LAN, overlay, and relay hints (`allSigned` policy). Day-2 connects race routes automatically (LAN 0 ms, overlay 250 ms, relay 500 ms). Address changes arrive silently via `0x0C ROUTE_SET`.
- **Two-way logical streams** multiplexed over one full-duplex `ConcurrentSession`:

| Stream | Direction | Purpose | Phase |
|---|---|---|---|
| `inference` | Phone to Desktop | OpenAI-compatible HTTP frames forwarded to loopback engine | Phase 1 |
| `mcp` | Phone to Desktop | MCP JSON-RPC 2.0 tool discovery and tool calls | Phase 1 |
| `control` | Two-way | Status, hardware/tier info, grant updates, instant `cancel_call` stop | Phase 1 |
| `chat_mirror` | Two-way | Desktop requests active thread from phone and sends user turns to phone's agent loop | Phase 3 |

In Phase 3, the phone remains the **single source of truth** and executes the agent loop. The desktop never runs a competing chat database or memory store.

### Desktop tools as MCP over Tendril

The desktop worker exposes one local MCP server behind the `mcp` Tendril stream. Caboose registers it inside its existing MCP client pipeline ([Connections](connections.md)). No listening TCP port is exposed to the LAN.

| Tool group | Default | Tendril capability grant (`spec/grants-v1.md`) | Phone approval rule |
|---|---|---|---|
| `files` | Off | `files.read:<canonical_path>/*`, `files.write:<canonical_path>/*` | Read can be allowed per folder; write asks first by default |
| `terminal` | Off | `shell.exec:<canonical_path>/*` | Asks first with exact command and folder |
| `browser` | Off | `browser.read`, `browser.act` | Read allowed when enabled; submit, buy, send, download ask first |

Every path-scoped call uses Tendril's `canonicalize_capability_path` and `SessionMachine::authorize_path` to reject `..`, backslashes, duplicate separators, control characters, and prefix confusion (`/public/*` never covers `/public_secrets/key.pem`). Symlinks resolving outside a granted directory are refused after canonicalization on the desktop.

### Hosted model as a server in Caboose

The desktop embeds either `lemond` (Lemonade, matching Nocturne's runtime model) or `llama-server`, bound strictly to `127.0.0.1` on an ephemeral port with a random per-launch key. It never binds `0.0.0.0`.

- In Caboose's `ModelServers` registry ([Model servers](../architecture/model-servers.md)), the paired desktop appears as a server with transport `tendril://<peer_id>/inference`.
- `/v1/models` reports **measured** fields only: `modality`, `input_modalities`, `output_modalities`, `capabilities.vision`, `capabilities.function_calling`, `context_length`, and `loaded`. Caboose's existing `ModelRow` reads them as facts (Invariant 2).
- Exact omni model selection (for example LFM3-Omni-2B and siblings), audio-in and speech-out endpoints, and `ModelRow` multi-job extensions are covered by the parallel lane document `docs/design/omni-model.md`. This page does not repeat that research.

### T-shirt sizing (S / M / L) by measured hardware

**Rule: never assume model intelligence, fit, or modality support from a model name or nominal RAM alone.** Every desktop measures hardware first, then probes the downloaded model at runtime.

**Step 1: Hardware probe (pre-download)**

| Probe | What is measured | Why |
|---|---|---|
| System RAM | Reported OS memory (`total`, `available`), minus OS headroom (at least 3.5 GB on 8 GB machines, matching Nocturne) | Prevents swap freezes on 8 GB laptops |
| GPU / VRAM | Discrete VRAM and backend (`Metal` on Apple Silicon, `ROCm` on supported AMD dGPU, `Vulkan` on NVIDIA / AMD iGPU / Intel, else `CPU`) | Determines realistic backend and offloaded fit |
| Free disk | Available bytes on worker data volume | Requires model download + 4 GiB headroom before offering |

**Step 2: Candidate tier table**

| Size | Entry hardware floor (measured) | Active memory budget | Typical role | Note |
|---|---|---|---|---|
| **Tools only** | Below 6 GiB reported RAM, or insufficient free disk | Under 0.5 GB | Files, terminal, browser only | Inference stays on another server; never offers a broken model |
| **Small (S)** | 6 GiB reported RAM (covers 8 GB laptops) | Up to 4.5 GB | Fast small chat / omni model (see `docs/design/omni-model.md`) | Clear notice that answers are simpler and slower |
| **Medium (M)** | 16 GiB RAM or 12 GiB discrete VRAM | Up to 10-12 GB | Everyday chat, photos, and tool calling | Recommended default on 16-32 GB machines |
| **Large (L)** | 32-64 GiB unified RAM or 24 GiB discrete VRAM | 20 GB+ | Larger model, deeper context | Shown only when measured RAM/VRAM and disk allow |

**Step 3: Post-download runtime probe (mandatory before advertising)**

1. Load model at the target context window; read actual resident VRAM, host RSS, and swap delta.
2. Measure prefill and decode tokens/second on a fixed prompt.
3. Run bounded 1024-token capability probes (tool calling, valid 16x16 PNG for vision, audio if omni). An inconclusive probe ending on length reports `"could not tell"` and does **not** advertise the capability.
4. Expose only passing kinds in `/v1/models`.
5. Idle unload returns memory to under 0.5 GB RSS; typing on the phone triggers warm-up per [effortless home models](effortless-home-models.md#a-warm-up).
6. If memory pressure or swap spikes during use, offer a step-down (`L -> M -> S -> Tools only`) while keeping the current setup running until the replacement is ready.

### Invariants check

| Invariant | How the desktop worker holds it |
|---|---|
| **1. Byte-stable prompt prefix** | Desktop connection state, route (Wi-Fi vs relay), battery, and model size never enter `ContextEngine.freeze` or the tool block. Enabled desktop MCP tools join monotonically via `Sensor` / `more_tools`. Offline desktop returns a clean tool error without mutating the tool block. Tool results follow `KeepRules` (secrets blanked, wrapped in untrusted markers). |
| **2. Only offer what the server has** | `/v1/models` advertises only post-download measured kinds. Disabled desktop tool groups are omitted from MCP `tools/list`, so Caboose never renders a dead button. Unloaded model list obeys existing fallback rules. |
| **3. No secrets in tree, logs, or backups** | Tendril static/signing keys live in Android Keystore (`KeystoreStateCipher`), iOS Keychain (`TendrilKeychainStore`), and OS keychain on desktop. Worker logs pass through `tendril_runtime::redact` and hold hashes/statuses only, never prompt text, replies, or file contents. Backups exclude Tendril keys. |
| **4. Consent is the user's to set** | Dual enforcement: (a) Caboose draws the non-skinnable [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) approval card on the phone (**Not now** left, **Allow once** right); (b) the desktop independently checks signed Tendril grants on every call (`authorize` / `authorize_path`). Phone Auto mode never overrides a disabled desktop toggle or escapes a granted folder. Desktop tray offers instant **Pause / Stop**. |

### What chat data the desktop holds

| Phase | Stored on desktop disk | Never stored on desktop disk |
|---|---|---|
| Phase 1-2 | Sealed Tendril identity and roster, granted folders/switches, model weights and probe cache, 30-day redacted activity log (time, tool kind, redacted target, allow/deny) | Chat messages, memories, folders (`Your bills`, `Your health`), tool output prose, file contents |
| Phase 3 (optional two-way) | Same as above; live chat viewport lives in **RAM only** while connected and clears on close/disconnect | Persistent chat DB, `Your health` (`AppLock`) content (never mirrored), offline message queue |

### Sleep, wake, and away-from-home

- **Seamless fallback:** Signed QR stores LAN, overlay, and relay routes. When the phone leaves Wi-Fi, Tendril switches to overlay or relay automatically and updates routes via `0x0C ROUTE_SET`.
- **Typed-code fallback:** If camera scanning fails, Tendril meeting pairing issues `TND-XXXX-XXXX-XXXX` with mandatory SAS verification on both screens (`spec/pairing-v1.md` Section 8).
- **Relay transparency:** Default is the Tendril public relay (E2E encrypted; v1 relays observe static mailbox ids, unpadded sizes, and timing; v2 adds epoch-blinded mailboxes per Tendril spec). Users can enter a self-hosted relay URL in advanced settings.
- **Sleeping desktop:** Phone shows `Studio PC is asleep or offline`, queues the message until return, and offers an optional spare server if configured ([effortless home models](effortless-home-models.md#d-asleep)). Desktop provides an off-by-default **Stay awake on power** toggle (prevents idle sleep while plugged in).
- **Sleeping phone (Phase 3 only):** Optional Tendril opaque `WakeProvider` (`WakeTag` over APNs/FCM/UnifiedPush) sends zero plaintext or peer identifiers.

### Store rules on both phones

Grounded in [Google Play policy](../reference/play-policy.md), [App Store rules](../reference/app-store-policy.md), and [My own computer on iPhone](iphone-home-computer.md).

| Requirement | Android (`play` / `full`) | iPhone (App Store) | Design impact |
|---|---|---|---|
| Local network discovery | `ACCESS_LOCAL_NETWORK` when targeting Android 17 | Local Network permission only; **no multicast entitlement** needed for QR | Eliminates Apple's biggest blocker from `iphone-home-computer.md` |
| Camera QR scan | Standard camera permission asked at scan tap | Standard camera permission asked at scan tap | Reuse existing permission pattern |
| Code execution policy | Play exempts indirect execution; code runs on user's desktop, not downloaded to phone | Apple 2.5.2 forbids downloading executable code to iOS; desktop execution is unaffected | Never run desktop scripts or download model binaries inside the iOS app |
| Privacy disclosure | Play User Data disclosure for relay/desktop traffic | Apple 5.1.2(i) explicit disclosure of where data travels | Plain line on pairing screen: end-to-end encrypted; relay sees connection metadata only |
| Native binary rules | `libtendril_ffi.so` with 16 KB ELF page alignment (already supported by Tendril) | `TendrilFFI.xcframework` arm64 slices + `ITSAppUsesNonExemptEncryption` check | Declare encryption accurately before App Store submission |
| Background execution | `dataSync` foreground service only while a user-started task runs | No persistent background socket needed in Phase 1-2 | Phone dials desktop on demand while open |
| Billing | Free companion, zero credit shop | Free companion, zero external purchase links | No store payment conflict |

## 3. UX flows and mockups

### Pairing sequence

```mermaid
sequenceDiagram
    participant D as Desktop Worker
    participant P as Phone (Caboose)
    D->>D: Issue signed tendril://pair?... (LAN, overlay, relay)
    D-->>P: Show QR code (and manual fallback code)
    P->>D: Scan QR, run Noise_XXhfs handshake
    P->>P: Compute 4x4 SAS + 3 words
    D->>D: Compute 4x4 SAS + 3 words
    Note over P,D: User compares codes on both screens
    P->>P: User taps Codes match
    D->>D: User taps Confirm phone (active, zero non-session grants)
    Note over D: User enables Files / Terminal / Browser / Local model
```

**UX rules across all screens:**

| Rule | Implementation |
|---|---|
| Plain labels | Say **computer**, **pair**, **code**, **relay**, **allowed tools**. Never show "Noise", "daemon", "MCP", "JSON-RPC", or "capability grant" in primary UI |
| Button order | Dismissive left (**Cancel**, **Not now**, **Pause**), main action right (**Codes match**, **Allow once**, **Pair phone**, **Open**). Stacked full-width with main action on top at largest text |
| Lamps with words | Every coloured lamp pairs with text (`Connected · Same Wi-Fi`, `Ask on phone`, `Off`) |
| Touch targets | At least 48 dp on Android, 44 pt on iPhone, comfortable pointer targets on desktop |
| Largest text | 200% Android, AX5 iPhone, zoomed desktop view: wrap labels, stack rows and buttons, never clip or hide controls |
| Screen readers | Each card row and status item reads as one stop; lamps never carry meaning alone |

### Mockups under `design/desktop-worker/`

Every mockup renders light and dark themes, normal and largest text, with invented data (`Studio PC`, `Maya's Pixel`, `Maya's iPhone`, `Projects/invoice-pdf`, `Documents/House`).

| Screen | HTML mockup | Rendered PNGs | Key elements |
|---|---|---|---|
| Phone pairing check | `design/desktop-worker/pairing-phone.html` | `shots/pairing-phone-normal.png`, `shots/pairing-phone-largest.png` | `Studio PC` route summary, 4x4 SAS (`k4m9 p2vx 7qnw 3tbr`) and 3 words (`cedar · harbor · lantern`), relay note, **Enter code by hand**, **Cancel** / **Codes match** |
| Phone view of paired computer | `design/desktop-worker/paired-computer-phone.html` | `shots/paired-computer-phone-normal.png`, `shots/paired-computer-phone-largest.png` | Settings -> Connections entry: status bar, **Model on this computer** (measured M, 42 tok/s, Chat, Photos), **Allowed tools** mirror (Files, Terminal, Browser), **Pause** / **Unpair** |
| Phone approval card in chat | `design/desktop-worker/approve-desktop-action.html` | `shots/approve-desktop-action-normal.png`, `shots/approve-desktop-action-largest.png` | Track stop + amber non-skinnable gate (`STUDIO PC · RUN COMMAND`), mono command, folder, **Not now** / **Allow once**, secondary **Always for this folder** |
| Desktop tray and pairing QR | `design/desktop-worker/desktop-pairing-tray.html` | `shots/desktop-pairing-tray-normal.png`, `shots/desktop-pairing-tray-largest.png` | Compact tray popover (**Pause** / **Open**) beside QR pairing window with SVG QR, SAS + 3 words, timer, manual code `TND-4F9K-22XQ-8N3P`, **Cancel** / **Confirm phone** |
| Desktop main control window | `design/desktop-worker/desktop-main-window.html` | `shots/desktop-main-window-normal.png`, `shots/desktop-main-window-largest.png` | Paired phone card, **What is allowed** switches (Files, Terminal, Browser, Local model, Stay awake on power), **Model size** S/M/L picker + live download bar, 3-entry redacted **Activity log** |

## 4. Phased plan with measuring spikes

| Phase | Scope | Key measurements / pass criteria |
|---|---|---|
| **Phase 0: Spikes** | **0A. Tendril mobile link:** Kotlin + Swift FFI, LAN/overlay/relay streaming, 10 MB PDF transfer, Wi-Fi to cellular handoff | LAN overhead under 30 ms; relay first-token overhead under 250 ms; clean reconnect with zero dropped frames |
| | **0B. Engine & S/M/L probe:** Embedded `lemond` or `llama-server` on 8 GB, 16 GB, and 32 GB+ hardware; KV fit + 1024-token capability probes (tools, 16x16 PNG, audio per `docs/design/omni-model.md`) | Zero swap freeze on 8 GB; idle RSS under 0.5 GB; zero false advertised capabilities |
| | **0C. MCP-over-Tendril & grants:** Traversal/symlink tests on `canonicalize_capability_path`; live revoke latency; phone Auto mode vs disabled desktop toggle | 100% traversal blocked; revoke ends session within 1 s; phone Auto mode never bypasses desktop deny |
| **Phase 1: MVP** | Tray + control window, QR pairing + SAS, `files` and `terminal` MCP tools, loopback model with S/M/L sizing, phone Connections page + approval gate | End-to-end Scenarios 1, 3, and 4 pass on Android and iPhone over LAN and relay |
| **Phase 2: Browser + polish** | Isolated desktop browser MCP tools with live trace and dual Stop, typed-code meeting fallback, **Stay awake on power**, store compliance audit | Scenario 2 passes; App Store and Play declarations prepared |
| **Phase 3: Two-way viewport** | Optional RAM-only desktop chat window streaming from phone; optional opaque `WakeProvider` | Zero desktop chat persistence verified; `Your health` (`AppLock`) stays excluded |

## 5. Open questions for the owner

| # | Question | Options and trade-offs | Recommendation |
|---|---|---|---|
| 1 | Relax the `AGENTS.md` non-goal to allow Phase 0 spikes? | **Yes (spike first):** measures real Tendril mobile latency and S/M/L fit before committing to a build. **No:** keep LAN-only own-computer path until demanded. | **Yes, authorize Phase 0 spikes only** before editing app code. |
| 2 | Default relay setting for away-from-home connections? | **Public Tendril relay on by default** (with plain disclosure + self-hosted URL option): QR works everywhere out of the box. **LAN / self-hosted only:** zero third-party metadata, but fails away from home for non-technical users. | **Public Tendril relay on by default** with clear disclosure and easy self-hosted override. |
| 3 | Embedded inference engine choice? | **Lemonade (`lemond`):** matches Nocturne, multi-backend, auto-manages models. **Bare `llama-server`:** smaller footprint and simpler flags, fewer built-in audio/speech endpoints. | **Use `lemond`** if `docs/design/omni-model.md` confirms clean support for the target omni model; otherwise start Phase 1 with `llama-server`. |
| 4 | When to build the two-way desktop chat viewport? | **Defer to Phase 3:** keeps Phase 1-2 focused and guarantees zero split-brain chat state. **Pull into Phase 1:** lets desktop users type right away, roughly doubling UI scope. | **Defer to Phase 3.** Validate phone-core tools and local model first. |
