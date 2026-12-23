---
type: Design
title: Paired desktop worker
description: Discovery, architecture options and UX mockups for a Tendril-paired desktop worker that gives the phone remote tools (browser, terminal, files), a measured S/M/L local model and a hand-over of scheduled runs the phone cannot start on time, while keeping the phone as the core.
status: deprecated
tags: [design, desktop, pairing, tendril, mcp, models, timetable, ux, android, ios]
---

# Paired desktop worker

> **Superseded.** This was the first discovery. On 23 December 2026 another design was approved, and the computer's side became a project of its own. What holds now is in [Your computer](your-computer.md). The marks below name what changed. Where the two pages differ, that page counts.

**Verdict.** Viable and strategically distinct, conditional on three Phase 0 measuring spikes before writing app or desktop code. Keeping the **phone as the core** (chats, folders, memory, timetable, approvals) and treating the **desktop as an optional paired worker and local model server** over Tendril closes the biggest gaps in today's LAN-only "own computer" path without duplicating Nocturne or Roundhouse.

**Discovery only.** This page records product discovery, architecture options, and UX mockups. No app or desktop code exists. All people, computers, phones, folders, domains, and verification codes on this page and in the mockups under `design/desktop-worker/` are invented. Reference date: 20 December 2026; the hand-over of scheduled runs was added on 21 December 2026.

## Required doc changes if approved

> **Overtaken:** None of these rows was made. The non-goals now point to [Your computer](your-computer.md).

| File | Current text | Proposed change |
|---|---|---|
| `AGENTS.md` (Non-goals) | "No desktop or pairing work for now." | "Desktop worker is an optional paired companion; the phone stays the core and sole store of chats, memory and consent." |
| `AGENTS.md` (Non-goals) | "No server component. The gateway does the model work and does not host MCP servers; the app is the MCP client." | "No hosted cloud server component; an optional Tendril relay is an untrusted byte pipe (public or self-hosted). The desktop worker exposes tools as a local MCP server over Tendril." |
| `AGENTS.md` (Invariant 4) | Phone approvals via ADR 0003 | Add: desktop actions carry dual enforcement (default-deny Tendril grants on the desktop plus Caboose approval cards on the phone). |
| `docs/overview.md` (Out of scope) | "Desktop and phone-to-desktop pairing." and "Platforms other than Android and iPhone." | Narrow to exclude a standalone desktop Caboose client while allowing the paired desktop worker companion. |

## 1. Discovery

### Who it is for

> **No longer holds:** The developer away from the desk is out. Remote control of coding agents stays a thought for later.

| Profile | Core need | Why a phone alone falls short |
|---|---|---|
| Home PC owner | Zero-config private AI without binding `0.0.0.0`, finding IP addresses, or editing firewalls | Today's own-computer path needs CLI flags, LAN IPs, and stays unreachable outside the house |
| Developer away from desk | Check failing builds, inspect logs, or run a bounded command from the phone | Phone has no access to desktop repos, local toolchains, or test runners |
| Life-admin user | Read local documents or fetch PDFs from desktop-only web portals | Mobile WebViews break on legacy portals; personal archives sit in local folders |
| Privacy-first user | Run local inference on home hardware while travelling, without cloud accounts | Needs end-to-end encryption over untrusted networks with explicit consent |

### Five concrete scenarios

> **No longer holds:** Nothing with a terminal, in any version. Files, small jobs, websites and tasks stay.

| Scenario | User prompt on phone | Desktop worker role | Approval and privacy |
|---|---|---|---|
| 1. Commute test failure check (Terminal + Files) | Maya asks on the train why `invoice-pdf` tests failed on `branch/tax-2026` | Reads git branch and proposes `pytest tests/test_vat.py` in `Projects/invoice-pdf` | Phone shows amber gate with exact command and folder; Maya taps **Allow once**; only command output returns |
| 2. Broken web portal (Browser agent) | Jonas asks to fetch his quarterly PDF from `stadtwerke-example.test` | Isolated desktop browser opens portal, pauses on sign-in or download, retrieves PDF for `Your bills` | Phone approves download and any form submit; isolated profile keeps credentials off phone |
| 3. Local folder lookup (Files) | Priya at a repair shop asks for her boiler warranty period in `Documents/House` | Reads only files matching `files.read:/Users/priya/Documents/House/*` | Verbatim quote returns to phone; folder never syncs to a cloud drive |
| 4. Away-from-home private inference (S/M/L model) | Lukas on mobile data photographs a handwritten note | `Studio PC` receives the encrypted request via Tendril relay and runs the measured **Medium (M)** model | End-to-end encrypted (`Noise_XXhfs`); relay sees metadata only, never photo or text |
| 5. Scheduled run while the iPhone sleeps (hand-over) | Noor saved a run "Weekdays 07:00: has the Trailhead 2 tent at `outdoor-example.test` dropped below 180 euros?" on `Noor's iPhone`, which iOS often starts hours late | `Desk Mac` runs it at 07:00 with the run's own tools (web search, read pages) and keeps the sealed result until the iPhone collects it; the run's chat then shows "Ran on Desk Mac at 07:00" | The computer gets the task, its tools and a short context, never the memory or chats. It only reads: renewing two library books in a second run stops before the submit and waits for **Allow once** on the iPhone |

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
| A scheduled run happens twice (computer and phone) or not at all | Medium | One claim per run time (see [Hand-over](#hand-over-of-scheduled-runs-watches-and-checks)); the computer only reads, so a double run costs one extra answer and nothing changes twice |
| App Store and Play Store review friction | Medium | Zero code executes on the phone; clear data-destination disclosures; camera QR only; 16 KB ELF alignment on Android |

## 2. Architecture

### System topology

> **No longer holds:** The computer offers no MCP server and no terminal. The phone uses the calls of [one contract](your-computer.md#the-contract-in-short).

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

> **No longer holds:** Option C is out. There is never a chat window at the computer.

| Option | Description | Pros | Cons | Verdict |
|---|---|---|---|---|
| A. Daemon only (CLI/service) | Headless background process, QR in terminal | Smallest build footprint | Unusable for non-technical users; hard to show SAS, download progress, or emergency Pause | Reject |
| **B. Tray daemon + compact control window** | Menu-bar/tray icon, pairing QR dialog, one window for phone, grants, model size, activity log | Matches Nocturne's simplicity; low surface area; keeps phone strictly as core | Cannot type into Caboose chats from desktop keyboard | **Recommend for Phase 1-2** |
| C. Full desktop app (two-way chat) | Adds a desktop chat window connected to the phone | Nice when already sitting at the desk | High effort; risks duplicating Android/iOS UX and creating split-brain chat stores | **Defer as optional Phase 3 viewport** |

### Connection direction and one-way vs two-way

> **No longer holds:** The streams `mcp`, `control` and `chat_mirror` are gone. Each stream carries one HTTP request of one contract. The phone still always calls.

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

> **Overtaken:** Replaced as a whole by the calls of the contract. There are no grants for each path or tool: the computer decides only between the AI and its own things, only the AI, and whether the phone may fetch any file. Websites and folders are lists on the phone. What is said here about paths that lead out of a folder still counts.

The desktop worker exposes one local MCP server behind the `mcp` Tendril stream. Caboose registers it inside its existing MCP client pipeline ([Connections](connections.md)). No listening TCP port is exposed to the LAN.

| Tool group | Default | Tendril capability grant (`spec/grants-v1.md`) | Phone approval rule |
|---|---|---|---|
| `files` | Off | `files.read:<canonical_path>/*`, `files.write:<canonical_path>/*` | Read can be allowed per folder; write asks first by default |
| `terminal` | Off | `shell.exec:<canonical_path>/*` | Asks first with exact command and folder |
| `browser` | Off | `browser.read`, `browser.act` | Read allowed when enabled; submit, buy, send, download ask first |

Every path-scoped call uses Tendril's `canonicalize_capability_path` and `SessionMachine::authorize_path` to reject `..`, backslashes, duplicate separators, control characters, and prefix confusion (`/public/*` never covers `/public_secrets/key.pem`). Symlinks resolving outside a granted directory are refused after canonicalization on the desktop.

A separate discovery evaluates adding an isolated Linux sandbox (`unkernel`) alongside these plain tools as the agent's computer: see [Agent's computer (unkernel)](agent-computer.md).

A coding agent on the computer (for example OpenCode) could be connected later through the Agent Client Protocol as one more tool. It is not part of this design (owner decision 7).

### Hosted model as a server in Caboose

> **No longer holds:** The computer has an engine manager of its own, with Lemonade only as a way out. The phone sees one server, which also passes services through.

The desktop embeds either `lemond` (Lemonade, matching Nocturne's runtime model) or `llama-server`, bound strictly to `127.0.0.1` on an ephemeral port with a random per-launch key. It never binds `0.0.0.0`.

- In Caboose's `ModelServers` registry ([Model servers](../architecture/model-servers.md)), the paired desktop appears as a server with transport `tendril://<peer_id>/inference`.
- `/v1/models` reports **measured** fields only: `modality`, `input_modalities`, `output_modalities`, `capabilities.vision`, `capabilities.function_calling`, `context_length`, and `loaded`. Caboose's existing `ModelRow` reads them as facts (Invariant 2).
- Exact omni model selection (for example LFM3-Omni-2B and siblings), audio-in and speech-out endpoints, and `ModelRow` multi-job extensions are covered by the parallel lane document `docs/design/omni-model.md`. This page does not repeat that research.

### T-shirt sizing (S / M / L) by measured hardware

> **No longer holds:** No letters and no "Tools only". The choices are Quick, Balanced and Thorough, and Caboose picks. The rule never to assume anything from a name still counts.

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

> **Overtaken:** Written for the tools and grants above, which are gone. The invariants themselves hold.

| Invariant | How the desktop worker holds it |
|---|---|
| **1. Byte-stable prompt prefix** | Desktop connection state, route (Wi-Fi vs relay), battery, and model size never enter `ContextEngine.freeze` or the tool block. Enabled desktop MCP tools join monotonically via `Sensor` / `more_tools`. Offline desktop returns a clean tool error without mutating the tool block. Tool results follow `KeepRules` (secrets blanked, wrapped in untrusted markers). |
| **2. Only offer what the server has** | `/v1/models` advertises only post-download measured kinds. Disabled desktop tool groups are omitted from MCP `tools/list`, so Caboose never renders a dead button. Unloaded model list obeys existing fallback rules. |
| **3. No secrets in tree, logs, or backups** | Tendril static/signing keys live in Android Keystore (`KeystoreStateCipher`), iOS Keychain (`TendrilKeychainStore`), and OS keychain on desktop. Worker logs pass through `tendril_runtime::redact` and hold hashes/statuses only, never prompt text, replies, or file contents. Backups exclude Tendril keys. |
| **4. Consent is the user's to set** | Dual enforcement: (a) Caboose draws the non-skinnable [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) approval card on the phone (**Not now** left, **Allow once** right); (b) the desktop independently checks signed Tendril grants on every call (`authorize` / `authorize_path`). Phone Auto mode never overrides a disabled desktop toggle or escapes a granted folder. Desktop tray offers instant **Pause / Stop**. |

### What chat data the desktop holds

> **No longer holds:** The record is kept for 7 days, not 30. Results wait at most 7 days, without a second lock. The two-way phase is out.

| Phase | Stored on desktop disk | Never stored on desktop disk |
|---|---|---|
| Phase 1-2 | Sealed Tendril identity and roster, granted folders/switches, model weights and probe cache, 30-day redacted activity log (time, tool kind, redacted target, allow/deny) | Chat messages, memories, folders (`Your bills`, `Your health`), tool output prose, file contents |
| Phase 2 (hand-over) | The tasks it holds for the phone (instruction, tool list, short context, due time), sealed until each has run; a result waiting for the phone, sealed to the phone's key so the computer cannot read it back; both deleted once the phone confirms, or after 7 days | The phone's memory as a whole, chats, folders, other runs, the text of a run in the activity log (only time, a hash of the run and the outcome) |
| Phase 3 (optional two-way) | Same as above; live chat viewport lives in **RAM only** while connected and clears on close/disconnect | Persistent chat DB, `Your health` (`AppLock`) content (never mirrored), offline message queue |

### Sleep, wake, and away-from-home

> **No longer holds:** Three words, no 4x4 letters. No wake through push in the first version. Whether a relay is on by default is [open](your-computer.md#still-open).

- **Seamless fallback:** Signed QR stores LAN, overlay, and relay routes. When the phone leaves Wi-Fi, Tendril switches to overlay or relay automatically and updates routes via `0x0C ROUTE_SET`.
- **Typed-code fallback:** If camera scanning fails, Tendril meeting pairing issues `TND-XXXX-XXXX-XXXX` with mandatory SAS verification on both screens (`spec/pairing-v1.md` Section 8).
- **Relay transparency:** Default is the Tendril public relay (E2E encrypted; v1 relays observe static mailbox ids, unpadded sizes, and timing; v2 adds epoch-blinded mailboxes per Tendril spec). Users can enter a self-hosted relay URL in advanced settings.
- **Sleeping desktop:** Phone shows `Studio PC is asleep or offline`, queues the message until return, and offers an optional spare server if configured ([effortless home models](effortless-home-models.md#d-asleep)). Desktop provides an off-by-default **Stay awake on power** toggle (prevents idle sleep while plugged in).
- **Sleeping phone (Phase 3 only):** Optional Tendril opaque `WakeProvider` (`WakeTag` over APNs/FCM/UnifiedPush) sends zero plaintext or peer identifiers.

### Hand-over of scheduled runs, watches and checks

A phone cannot always run work in the background. iOS decides when a background task starts, from how the iPhone is used, its battery and its network, and may not start it at all ([Scheduling on iPhone](../architecture/scheduling.md#what-ios-gives)). Android without exact alarms, or in deep Doze, can also start a run late. When a computer is paired, it can take over such a run: a scheduled run of the [Timetable](../usage/timetable.md), a watch such as a price or a page that changed, or a check such as the weather for a trip. The result comes back to the phone as if the phone had run it.

**The design change.** The phone is no longer the only place a run executes, but it stays the only store. Chats, memory, folders, run history and every consent stay on the phone. The computer runs one task at a time with what it was handed, keeps nothing it can read afterwards, and hands every step that would change or send something back to the phone. People without a paired computer see no change.

#### What the computer gets for a run

> **No longer holds:** The key of a service is never sent by itself. A copy goes only after the person says **Copy it**. The unchanged beginning of the request and the rule that no tool of the phone goes along still count.

| Sent with the task | Never sent |
|---|---|
| The run's id, its instruction, its due time and the latest time it may start | The phone's memory as a whole, other memory notes, chats, folders, `Your health`, other runs |
| The run's own tool list ([Tools of a run](../architecture/scheduling.md#tools-of-a-run)), cut to the tools the computer can serve and is allowed: web search and page reading through the server, and the computer's own tools the person turned on (files read, browser read) | Tools that live on the phone (calendar, contacts, position, phone actions, mail accounts, `Your health`), and any account password or token kept on the phone |
| A short context: the frozen system prompt and tool block exactly as the phone's `ContextEngine` builds them for this run, plus the few memory notes the phone picked for it | A tool the run was not given. The computer cannot add one, as `more_tools` cannot add one to a run today |
| Which server and model the run uses, and how to reach it (see open question 1) | The gateway key in a log, a backup or any file outside the OS keychain |

A run whose tools are not all on the computer's side is never handed over: it runs on the phone, as today. Nothing tells the person a run "could not be handed over", because there is nothing they could do about it.

#### Who decides, and when

The phone decides, when it plans the next time of a run (after each run, and when a run is saved or changed). It does not wait for the moment of the run, because that is exactly when it may not be awake.

| Situation at planning time | Who runs it | Start |
|---|---|---|
| No paired computer, or the run uses a tool that lives on the phone | The phone | As today |
| iPhone, and no Shortcuts automation starts this run at the exact time | The computer first | At the due time; the phone keeps its starts as a fallback after the latest start time |
| iPhone with a Shortcuts automation for this run, or Android with exact alarms allowed | The phone first | The computer holds a standby that starts only if the phone has not claimed the run by the due time plus a grace |
| Android without exact alarms | The computer first, as on iPhone | At the due time |

How long the grace is, and whether Android needs the computer at all, come from the Phase 0 measuring step 0D, not from a guess. The proposal starts with 15 minutes.

**One run for each time.** Each run time has one claim. The phone claims it when it starts the run itself and tells the computer if it can reach it; the computer then drops the task. The computer claims it when it starts and tells the phone on the next connection; the phone then does not start it. Both may start only when neither could tell the other, for example a phone without any network. Because the computer only reads, that costs one extra answer and nothing changes twice; the phone keeps the first result that reaches it and drops the other.

```mermaid
sequenceDiagram
    participant P as Phone (Caboose)
    participant D as Desktop Worker
    participant S as Person's server
    P->>D: Hand over task (id, instruction, tools, short context, due, latest start)
    Note over P: iOS may not wake the phone at 07:00
    D->>D: 07:00 claim the run
    D->>S: Prefix as the phone built it + volatile tail
    S-->>D: Answer, reading steps only
    D->>D: Seal result to the phone's key
    P->>D: Next connection (open app, background task, wake)
    D-->>P: Sealed result and steps
    P->>P: Write the run's chat and history, post the result notice
    P->>D: Confirm, computer deletes it
```

#### A step that needs the phone

> **No longer holds:** The computer may also do what the person allowed for that place. Everything else still comes back as **Needs you**. How a lasting yes works is [open](your-computer.md#still-open).

The computer only reads. The first step that would change or send something (a form submit, a download, a file write, a message) ends the computer's part. It hands the steps done so far and the waiting step back to the phone. The run becomes **NEEDS YOU** on the phone exactly like a run that stopped on iPhone today ([A run that cannot end alone](../architecture/scheduling.md#a-run-that-cannot-end-alone)): it shows under **Waiting for your OK**, opening it asks as any run does, and a tool set to always, or auto mode, goes on without a question on the phone. What the computer did is not done again. The desktop grants still apply to anything that then runs on the computer.

#### Coming back

The phone always dials the computer, so a result waits on the computer, sealed to the phone's key, until the phone next connects: when Caboose is opened, when iOS starts a background task, or on an opaque wake (see open question 2). The phone writes the run's chat, its row in the run history (with where it ran), any memory notes the run proposed, and posts the result notice as for its own runs. On iPhone the "It is time. Tap to run it now." notice of a handed-over run is planned for the latest start time instead of the due time, so it only comes when the computer did not run it. Whether a result that arrives later can withdraw that planned notice is part of spike 0D.

#### When it does not work

> **No longer holds:** When the computer slept, the phone says so: "Home computer was asleep at 07:00. Ran on this phone at 07:40."

| Case | What happens | What the person sees |
|---|---|---|
| Computer asleep or off at the due time | Nothing runs on it. The phone's own starts run it when they come, as today | The run as today: WAITING, then the result. No line about the computer |
| Computer wakes after the latest start time | It drops the task; the phone owns the run | Nothing |
| Computer ran it, phone offline for days | The result waits sealed on the computer, at most 7 days, then is deleted | The result when the phone reconnects; after 7 days the run counts as not run, as a missed iOS run does today |
| Both offline at the due time | Nobody runs it; the next start of either runs the newest missed time, as `catchUp` does now | One line in the list of runs says how often it did not run, as today |
| The server does not answer from the computer | The computer tries as the phone does ([Waiting for the gateway](../architecture/scheduling.md#waiting-for-the-gateway)), then gives the run back | The run on the phone as WAITING; the phone tries at its next start |
| Computer paused or unpaired | Tasks it holds are dropped at once; the phone stops handing over | Nothing new: runs work as without a computer |

#### Invariants check for the hand-over

| Invariant | How the hand-over holds it |
|---|---|
| **1. Byte-stable prompt prefix** | The computer builds no prompt of its own. The phone sends the frozen prefix bytes of the run as `ContextEngine` makes them; the computer appends only the volatile tail (the time, at the end of the newest user message), as the phone would. Where it ran never enters the prompt |
| **2. Only offer what the server has** | The hand-over is never offered as a button. A run is handed over only when every tool it has works on the computer; the line "Ran on Desk Mac" appears only after it did |
| **3. No secrets in tree, logs, or backups** | A waiting result is sealed to the phone's key. The computer's log holds the time, a hash of the run, tool kinds and the outcome, never the instruction or the answer. Server access lives in the OS keychain and goes at Unpair |
| **4. Consent is the user's to set** | The computer only reads. Every step that changes or sends something comes back to the phone and follows the phone's settings (ask, always, auto mode). Desktop grants still apply; **Pause** on the computer stops all hand-over |

### Store rules on both phones

Grounded in [Google Play policy](../reference/play-policy.md), [App Store rules](../reference/app-store-policy.md), and [My own computer on iPhone](iphone-home-computer.md).

| Requirement | Android (`play` / `full`) | iPhone (App Store) | Design impact |
|---|---|---|---|
| Local network discovery | `ACCESS_LOCAL_NETWORK` when targeting Android 17 | Local Network permission only; **no multicast entitlement** needed for QR | Eliminates Apple's biggest blocker from `iphone-home-computer.md` |
| Camera QR scan | Standard camera permission asked at scan tap | Standard camera permission asked at scan tap | Reuse existing permission pattern |
| Code execution policy | Play exempts indirect execution; code runs on user's desktop, not downloaded to phone | Apple 2.5.2 forbids downloading executable code to iOS; desktop execution is unaffected | Never run desktop scripts or download model binaries inside the iOS app |
| Privacy disclosure | Play User Data disclosure for relay/desktop traffic | Apple 5.1.2(i) explicit disclosure of where data travels | Plain line on pairing screen: end-to-end encrypted; relay sees connection metadata only |
| Native binary rules | `libtendril_ffi.so` with 16 KB ELF page alignment (already supported by Tendril) | `TendrilFFI.xcframework` arm64 slices + `ITSAppUsesNonExemptEncryption` check | Declare encryption accurately before App Store submission |
| Background execution | `dataSync` foreground service only while a user-started task runs | No persistent background socket needed in Phase 1-2 | Phone dials desktop on demand while open. A hand-over needs no new background mode: the phone hands tasks over and collects results whenever it already runs |
| Billing | Free companion, zero credit shop | Free companion, zero external purchase links | No store payment conflict |

## 3. UX flows and mockups

### Pairing sequence

> **No longer holds:** Three words only. After the square one yes at the computer, after a typed code one on each side. The words are **Connect**, **Disconnect** and **Remove**. Pair, relay and tools are not words for the screen.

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

### Hand-over in the phone's words

> **Overtaken:** Replaced by a page **While your phone sleeps**, one question about copying the sign-in and one about keeping the computer awake.

The answer stays the main thing (H1, H2). Where a run ran is one quiet line, said once (H4), and only when it was not the phone. No new switch on either phone (L1, L7): the app decides from what it knows at planning time, and **Pause** or **Unpair** on the computer already stop it.

| Place | What it shows | Words |
|---|---|---|
| The run's chat | The first line of the step list, above the answer; a tap opens the steps | "Ran on Desk Mac at 07:00" |
| The list of runs in the Timetable | The last-run line of the run | "Today 07:00 · Ran on Desk Mac" |
| The result notice | Unchanged: the run's name and its result | No mention of the computer |
| A run that stopped for an OK | **Waiting for your OK** in **Your turn**, with the run's status **NEEDS YOU** and **Go on** | "Waiting for your OK to renew 2 books." The run's row says "Today 08:30 · Ran on Desk Mac" |
| The paired computer page | One line under the status, opening the list of runs it holds | "Takes over 2 runs when this iPhone cannot start them" |
| The computer's window | A **For Noor's iPhone** card: the next run it holds and the last one, and the redacted activity log | "Next: Tent price, Tue 07:00" · "07:00 Scheduled run · read 2 pages · Sent to phone" |

What is not shown: no "handing over" progress, no warning when the computer is asleep (the run simply waits as it does today, W4), and no choice between phone and computer per run.

### Mockups under `design/desktop-worker/`

> **Overtaken:** All of them show the first idea.

Every mockup renders light and dark themes, normal and largest text, with invented data (`Studio PC`, `Maya's Pixel`, `Maya's iPhone`, `Projects/invoice-pdf`, `Documents/House`).

| Screen | HTML mockup | Rendered PNGs | Key elements |
|---|---|---|---|
| Phone pairing check | `design/desktop-worker/pairing-phone.html` | `shots/pairing-phone-normal.png`, `shots/pairing-phone-largest.png` | `Studio PC` route summary, 4x4 SAS (`k4m9 p2vx 7qnw 3tbr`) and 3 words (`cedar · harbor · lantern`), relay note, **Enter code by hand**, **Cancel** / **Codes match** |
| Phone view of paired computer | `design/desktop-worker/paired-computer-phone.html` | `shots/paired-computer-phone-normal.png`, `shots/paired-computer-phone-largest.png` | Settings -> Connections entry: status bar, **Model on this computer** (measured M, 42 tok/s, Chat, Photos), **Allowed tools** mirror (Files, Terminal, Browser), **Pause** / **Unpair** |
| Phone approval card in chat | `design/desktop-worker/approve-desktop-action.html` | `shots/approve-desktop-action-normal.png`, `shots/approve-desktop-action-largest.png` | Track stop + amber non-skinnable gate (`STUDIO PC · RUN COMMAND`), mono command, folder, **Not now** / **Allow once**, secondary **Always for this folder** |
| Desktop tray and pairing QR | `design/desktop-worker/desktop-pairing-tray.html` | `shots/desktop-pairing-tray-normal.png`, `shots/desktop-pairing-tray-largest.png` | Compact tray popover (**Pause** / **Open**) beside QR pairing window with SVG QR, SAS + 3 words, timer, manual code `TND-4F9K-22XQ-8N3P`, **Cancel** / **Confirm phone** |
| Hand-over: run chat and Timetable | `design/desktop-worker/hand-over-run.html` | `shots/hand-over-run-normal.png`, `shots/hand-over-run-largest.png` | Run chat "Tent price" with the quiet line **Ran on Desk Mac at 07:00** above the answer; the Timetable list with **Today 07:00 · Ran on Desk Mac** and a **NEEDS YOU** run that Desk Mac stopped before a submit, with **Go on** |
| Hand-over: the computer's view | `design/desktop-worker/hand-over-desktop.html` | `shots/hand-over-desktop-normal.png`, `shots/hand-over-desktop-largest.png` | **For Noor's iPhone** card (next and last run, reads only), **Pause**, and redacted activity log rows without run text |
| Desktop main control window | `design/desktop-worker/desktop-main-window.html` | `shots/desktop-main-window-normal.png`, `shots/desktop-main-window-largest.png` | Paired phone card, **What is allowed** switches (Files, Terminal, Browser, Local model, Stay awake on power), **Model size** S/M/L picker + live download bar, 3-entry redacted **Activity log** |

## 4. Phased plan with measuring spikes

> **Overtaken:** Replaced by [the order of the work](your-computer.md#the-order-of-the-work). Spike 0D still comes before tasks.

| Phase | Scope | Key measurements / pass criteria |
|---|---|---|
| **Phase 0: Spikes** | **0A. Tendril mobile link:** Kotlin + Swift FFI, LAN/overlay/relay streaming, 10 MB PDF transfer, Wi-Fi to cellular handoff | LAN overhead under 30 ms; relay first-token overhead under 250 ms; clean reconnect with zero dropped frames |
| | **0B. Engine & S/M/L probe:** Embedded `lemond` or `llama-server` on 8 GB, 16 GB, and 32 GB+ hardware; KV fit + 1024-token capability probes (tools, 16x16 PNG, audio per `docs/design/omni-model.md`) | Zero swap freeze on 8 GB; idle RSS under 0.5 GB; zero false advertised capabilities |
| | **0C. MCP-over-Tendril & grants:** Traversal/symlink tests on `canonicalize_capability_path`; live revoke latency; phone Auto mode vs disabled desktop toggle | 100% traversal blocked; revoke ends session within 1 s; phone Auto mode never bypasses desktop deny |
| | **0D. How often and how late runs start on iPhone:** the measurement another lane adds to the run history (due time, actual start, which start, or not run), on real iPhones and on Android without exact alarms | Decides whether the hand-over is worth building, the grace before the computer's standby starts, and whether Android needs it; checks whether a late result can withdraw a planned notice |
| **Phase 1: MVP** | Tray + control window, QR pairing + SAS, `files` and `terminal` MCP tools, loopback model with S/M/L sizing, phone Connections page + approval gate | End-to-end Scenarios 1, 3, and 4 pass on Android and iPhone over LAN and relay |
| **Phase 2: Browser + polish** | Isolated desktop browser MCP tools with live trace and dual Stop, typed-code meeting fallback, **Stay awake on power**, store compliance audit, hand-over of scheduled runs, watches and checks (if 0D shows it is needed) | Scenarios 2 and 5 pass; one run per time over 100 handed-over runs with the phone asleep, awake and offline; App Store and Play declarations prepared |
| **Phase 3: Two-way viewport** | Optional RAM-only desktop chat window streaming from phone; optional opaque `WakeProvider` | Zero desktop chat persistence verified; `Your health` (`AppLock`) stays excluded |

## 5. Owner decisions

> **No longer holds:** Row 1: the desktop is being built, in its own project. Row 3: an engine manager of its own. Row 4: never. Row 2 is [open again](your-computer.md#still-open). Rows 5, 6 and 7 stay. Of the open questions, 1 is decided, a copy only after a yes, and 2 is not in the first version.

Rows 1 to 4 recorded on 20 December 2026, rows 5 to 7 on 21 December 2026. **The work stops at discovery for now: the spikes are deferred until the owner decides to take this further.**

| # | Topic | Decision |
|---|---|---|
| 1 | The `AGENTS.md` non-goal and the Phase 0 spikes | Spikes may run when the work goes ahead, but nothing changes on `main` (no `AGENTS.md` edit, no app or desktop code) until the owner has committed to building it. Spikes, when they run, stay on branches. |
| 2 | Relay for away from home | A relay on by default, stated plainly, with the person's own relay one setting away. Caboose may also host a relay dedicated to Caboose instead of the public Tendril relay. |
| 3 | Embedded inference engine | As recommended: Lemonade where it serves the target model cleanly, with `llama-server` as the lighter cross-platform alternative. |
| 4 | Two-way desktop chat window | Phase 3, after the tools and the local model prove themselves. |
| 5 | Hand-over of scheduled runs, watches and checks | Added as scenario 5, from a tester's idea: when the phone cannot run work in the background, the paired computer takes it over and the result syncs back. The phone stays the only store of chats, memory and consent; a run that needs an approval waits for the phone; only what was allowed for the computer; nothing changes without a computer. |
| 6 | Measure first | Before building the hand-over, measure how often and how late iPhone runs start (spike 0D). |
| 7 | Remote control of coding agents | Lower priority and optional. At most a coding agent connected later through the Agent Client Protocol as one tool; not core. |

**Open questions on the hand-over** (each with a recommendation):

1. **Reaching the server from the computer.** A run that uses the person's server needs its key on the computer. Recommendation: the phone sends it once, when it first hands over a run, sealed in the computer's OS keychain and deleted at **Unpair**; a run that uses the computer's own model needs none.
2. **A result notice on time on iPhone.** Without a push, a result waits until iOS next wakes Caboose or the person opens it. Recommendation: bring the opaque `WakeProvider` forward from Phase 3 for the hand-over only, as an end-to-end encrypted alert that the phone opens itself; measure first in 0D how late the result would otherwise be.
3. **Runs that need an account on the phone** (mail watches, a connected server with a token). Recommendation: not in Phase 2; these runs stay on the phone. Revisit once 0D shows how many runs that leaves late.
