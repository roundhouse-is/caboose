---
type: Design
title: "Agent's computer (unkernel)"
description: "Discovery evaluation of embedding pithings/unkernel to give Caboose an isolated Linux computer across paired desktop worker, phone, and user server placements, with MCP design, safety analysis, alternatives, and UX mockups."
status: draft
tags: [design, desktop, sandbox, unkernel, tendril, mcp, ux, android, ios]
---

# Agent's computer (unkernel)

> **For later.** The first version of Caboose for the computer has no shell and no small computer of its own. It does fixed small jobs with files. This page counts again when a small computer of its own is taken up. What is planned now is in [Your computer](your-computer.md). It replaces what this page says about the paired desktop worker, the sizes S, M and L, grants for each tool at the computer and a 30-day activity log, and it uses names that begin with `computer_` for other tools.

**Verdict.** Conditional **yes** for **placement (a)** (inside the paired desktop worker as an optional, isolated Linux sandbox for code, files, and CLI tools, **not** to replace the desktop browser). **No** for **placement (b)** (on the phone itself). **Secondary / deferred** for **placement (c)** (user's own server or cloud machine over Tendril, where native rootless containers or microVMs outperform emulation on Linux hosts). Because `unkernel` is ~5.5 weeks old, mostly single-author, requires Node 24.20+ (JSPI), and ships a `GPL-2.0-only` kernel module, it belongs in a pinned, runtime-agnostic sidecar behind a `computer_*` MCP contract rather than inside Caboose's core binary.

**Discovery only.** Per the 20 December 2026 owner decision in [Paired desktop worker](desktop-worker.md#5-owner-decisions), spikes are deferred and no changes are made to `AGENTS.md`, `docs/overview.md`, or app/desktop code until the owner commits to building desktop work. All people, phones, computers, folders, domains, and numbers in mockups under `design/agent-computer/` are invented. Reference date: **20 December 2026**.

Claim markers: **[S#]** sourced (listed in [Sources](#6-sources), read 2026-12-20), **[I]** inferred, **[M]** must be measured.

| Placement | Verdict | Deciding reason |
|---|---|---|
| **(a) Inside the paired desktop worker** | **Conditional yes** | Zero Docker/WSL2/hypervisor setup for non-technical users, ~0.3 s Alpine boot, clean copy-on-write resets, offline by default [S1, S10, I]. Keep native isolated browser outside it [S6, I]. |
| **(b) On the phone itself (Android and iPhone)** | **No** | Blocked on iPhone by App Store 2.5.2, iOS 27+ JSPI requirement, open iPadOS JIT crashes (`#211`, `#342`), and jetsam memory kills [S1, S14, S20, S21, S22]; poor value vs existing `code_run` on Android [S19, I]. |
| **(c) User's own server or cloud VM over Tendril** | **Secondary / deferred** | Solves laptop sleep, but on Linux servers native rootless Podman/Docker or Firecracker/libkrun beat aarch64-on-Wasm emulation [I]. Only compelling when KVM and container namespaces are unavailable [I]. |

## 1. What unkernel is and does

### In plain words

`pithings/unkernel` is a real Linux 7.3.8 kernel (`arch/wasm` with Sv48 page tables, ext4, overlayfs, tmpfs, 9p, FUSE, Linux TCP/IP, cgroups, namespaces, and Landlock) compiled into a single WebAssembly module (`unkernel.wasm`), paired with `kwemu`, an aarch64 CPU emulator written in Zig with a runtime Wasm JIT [S1, S2]. It runs unmodified aarch64 Linux user-space binaries (Alpine and Debian 13 images) inside Node 24.20+ or a modern browser without Docker, WSL2, or a hardware hypervisor [S1, S2].

### Verified facts (read 2026-12-20)

| Aspect | Verified fact | Mark |
|---|---|---|
| Repository and age | Created 2026-11-12 (~5.5 weeks old), 7,603 stars, 618 forks, not archived, homepage `https://unkernel.dev` | [S4] |
| Latest release and commit | Release `v0.3.0-261211-8c60aa6` (2026-12-11); latest commit `580e63d` (2026-12-17, pushed 2026-12-18) | [S3, S4] |
| Sponsorship and bus factor | Sponsored by Vercel; heavily single-author (`pi0`: 274 commits, `pi0x`: 63 commits among top 10 contributors) | [S1, S4] |
| Host runtime requirement | WebAssembly JSPI (`WebAssembly.Suspending` and `WebAssembly.promising`): Node `>=24.20`, Chrome/Edge 137+, Firefox 153+, Safari 27+ (iOS/iPadOS 27+) | [S1, S2, S5] |
| Bundle sizes (`v0.3.0-261211`) | `unkernel.wasm`: 13.3 MB raw (5.0 MB gz); `unkernel-smp.wasm`: 12.4 MB (4.3 MB gz); `alpine.erofs`: 4.0 MB; `debian.erofs`: 77.8 MB; `virgl.wasm`: 490 KB; `kwvk-naga.wasm`: 1.48 MB; `unkernel.tgz`: 6.6 MB | [S3] |
| Author benchmarks (boot and syscalls) | Kernel reaches `/init` in ~70 ms; Alpine shell prompt in ~0.3 s in Node (48 MiB guest RAM); `getppid` 172 ns (110 ns native); `fork+exit+wait` 57 us (73 us native) | [S1] |
| Author benchmarks (CPU and heavy apps) | `apk add python3`: ~3.4 s; `node --version` shim first download on Debian: ~14 s; `seq 100000 \| sort -r`: 3.1 s with JIT; Chromium: ~700 MiB installed (180 MiB download, 2 GiB RAM, 10 to 14 s window map); Firefox: 2 GiB RAM, 45 to 65 s first window map | [S1, S6] |
| Host integration API | `exec()` / `spawn()` (pty or pipes over vsock `kwtty`), `mounts` (9p over vsock: `nodeFs()`, `MemoryFs`, read-only or read-write, fixed `metatimeout=1000`), `commands` (host JS callbacks), `display` (`/dev/fb0` RGBA `vm.frame()` / `readFrame()` + evdev), `wland` (Wayland windows in browser DOM), `snapshot({ forkDisks: true })` (CoW forkable snapshots) | [S1, S8, S9, S10, S12] |
| Networking API | Off unless `net` is passed. `directBackend()` (Node), `wispBackend()` (browser/Node, no DNS, no half-close), `policyBackend()` (allow/deny/reroute, SNI/Host sniff on 80/443, `connectByName: true`), `fetchRoutes()`, built-in JS Tailscale/headscale over DERP | [S1, S7] |
| Memory behavior | No balloon: host pages allocated on first touch stay allocated until the VM stops. Writing 700 MiB to `/tmp` and deleting it kept Node at ~900 MiB until exit (2026-12-01) | [S11] |
| ASLR default | Bundled initramfs disables guest ASLR (`randomize_va_space=0`) for JIT reuse; `aslr: true` re-enables it | [S11] |
| Licences | npm package `MIT AND GPL-2.0-only`. JS SDK and web UI (`js/`, `web/`): MIT. `unkernel.wasm` (Linux 7.3.8 + Alpine busybox base): `GPL-2.0-only`. `virgl.wasm` and `kwvk-naga.wasm`: `GPL-2.0-or-later`. Distro images keep their package licences | [S1, S2, S13] |
| Notable open issues (2026-12-20) | `#132` no official MCP server; `#15` custom `NetBackend` / `policyBackend()` refused in `worker: true`; `#391` guest OOM breaks vsock permanently; `#332` blank Wayland/X11 windows after closing another; `#211`/`#342` iPadOS 27 Safari JIT crash loops; `#369` browser storage export OOM crash | [S14] |

### What unkernel is not

| Not this | Why it matters for Caboose | Mark |
|---|---|---|
| Not a native hypervisor or native-speed CPU | User programs are emulated aarch64 with a Wasm JIT. Heavy builds and full desktop browsers (Chromium, Firefox) are slow and memory-hungry compared with native apps | [S1, S6, I] |
| Not a Rust, Kotlin, or Swift library | Only exposes a JS/TS SDK needing JSPI. Embedding from a Rust desktop worker requires a Node 24.20+ sidecar process (or a WebView) | [S1, S2, S5, I] |
| Not an MCP server or browser-automation runtime | No first-party MCP server (issue `#132`) and no DOM/accessibility click controller. Only `kwtty` pty/pipes and raw `/dev/fb0` frames | [S1, S11, S14] |
| Not pure MIT | Caboose is Apache-2.0 [S18]. It cannot statically link `GPL-2.0-only` `unkernel.wasm`; process isolation plus GPLv2 notice/source-offer compliance are required if distributed | [S1, S13, S18, I] |
| Not a mature 1.0 runtime | ~5.5 weeks old, single primary maintainer, worker mode marked explicitly experimental in docs, fast-changing kernel patch series | [S4, S12] |

## 2. Fit: three placements compared

| Dimension | (a) Inside paired desktop worker | (b) On the phone itself (Android / iPhone) | (c) User's own server or cloud VM via Tendril |
|---|---|---|---|
| **Verdict** | **Conditional yes (strongest)** | **No** | **Secondary / deferred** |
| **User value** | Uniform, isolated Linux toolbox on Windows, macOS, and Linux with zero setup | Offline Linux shell on a phone (narrow overlap with existing `code_run`) | Works even when the user's laptop is closed or asleep |
| **Over desktop worker plain tools** | Safely replaces raw host `terminal` as default for scripts/untrusted code; adds CoW reset and offline-by-default isolation | Duplicates `code_run` (Pyodide on Android, JS on iPhone) and in-app browser lane | Same MCP sandbox benefits, plus always-on availability |
| **Isolation and escapes** | Strong baseline (Wasm + no mounts + no net by default); watch 9p symlink swap race, `#15`, `#391`, mount+net exfil | Same guest model, plus WebView process limits; Wisp proxy sees destinations and plain HTTP | Same as (a), or stronger if replaced by Firecracker/libkrun/rootless Podman on Linux |
| **Resource cost** | Node 24.20+ sidecar (~90 to 120 MB disk [I, M]), `unkernel.wasm` + image (17 to 91 MB), 512 to 1024 MiB active cap [I, M], recycle when idle | 256 to 512 MiB WebView cap [S21], no balloon [S11], battery drain, iOS jetsam kills [S23] | Negligible on a 4+ GB VPS/mini-PC; adds monthly hosting cost if cloud |
| **Setup effort (non-technical)** | Near zero (bundled or one-tap opt-in download inside worker; no Docker/WSL2/admin) | One-tap download on Android (if allowed); impossible on App Store iPhone | High (rent/run server, updates, backups); Caboose has no hosted cloud component [S15] |
| **Store and licence impact** | No mobile store review impact (code runs on desktop) [S15]; GPLv2 isolated sidecar notice | **iPhone blocker** (App Store 2.5.2, iOS 27+ JSPI); Android `play` adds GPLv2 + large binary friction | No mobile store impact; GPLv2 isolated sidecar notice |
| **Maintenance risk** | High (pin release + SHA-256, keep MCP runtime-agnostic) | Very high (WebKit JIT regressions, OS kills, store rejections) | Low if native containers/microVMs used instead |

### 2.1 Placement (a): inside the paired desktop worker (strongest)

**Invented scenarios:**

| Scenario | User prompt on phone | Desktop worker + unkernel role | Approval and privacy |
|---|---|---|---|
| 1. Receipt and VAT summary (Maya, `Studio PC`) | "Check my 2026 receipts and save a CSV summary." | Mounts `Documents/Receipts-2026` **read-only** into an offline Alpine sandbox, runs `python3` + `pdftotext`, builds `2026-summary.csv` inside `/work` | Phone asks before mounting (if new) and **always** asks before exporting `2026-summary.csv` back to `Documents/Receipts-2026` |
| 2. Untrusted repo test check (Jonas, `Studio PC`) | "Run tests on the `csv-lint` repo I cloned." | Forks a clean Debian snapshot (`forkDisks: true`) with `Projects/csv-lint` read-only and network off, runs `pytest`, discards overlay | `~/.ssh`, browser cookies, and host files stay completely invisible to the guest |
| 3. Document cleanup without local installs (Priya, Windows laptop) | "Merge these three scanned PDFs and convert the draft `.docx`." | Uniform Linux tools (`pandoc`, `poppler-utils`) run inside `unkernel` without Priya installing Python or Poppler on Windows | Zero host admin rights, zero global package installs; output returns only after approval |

**What it replaces or adds over [Paired desktop worker](desktop-worker.md) plain tools:**

| Plain desktop worker tool | Relationship with `unkernel` | Reason |
|---|---|---|
| `terminal` (`shell.exec` on host) | **Replaces as default** for scripts, data work, and untrusted code; keep raw host `terminal` strictly opt-in | Raw host shell can reach user dotfiles, keys, and system state; developers still need native Xcode/Gradle/GPU builds [I] |
| `files` (`files.read` / `files.write`) | **Complements** | Simple lookups stay fast via native `files`; multi-file parsing, conversion, and archiving move into the sandbox |
| `browser` (isolated native desktop browser) | **Does not replace** | Chromium inside `unkernel` is ~700 MiB installed, 2 GiB RAM, and 10 to 14 s to start; Firefox takes 45 to 65 s [S6]. Use Caboose's phone browser lane [S25] or native isolated desktop browser [S15] |

**Isolation, safety, and what can escape:**

Dual enforcement holds: the desktop checks signed Tendril default-deny grants on every call, and Caboose draws the non-skinnable [ADR 0003](../adr/0003-approvals-are-the-users-to-set.md) approval card on the phone [S15, S16]. Phone Auto mode never overrides a disabled desktop switch or escapes a mounted folder [S15].

| Risk or escape vector | Evidence | Mitigation |
|---|---|---|
| 9p host symlink-swap race | `js/node/nodefs.ts` uses `lstat`/`O_NOFOLLOW` and invalidates removed dirs, but notes Node lacks `openat2(RESOLVE_BENEATH)`; a concurrent swap on the host or via a second mount of the same dir is not covered [S17] | Canonicalize roots with Tendril `canonicalize_capability_path` [S15]; forbid overlapping mounts; prefer read-only mounts plus explicit copy-out on approval [I] |
| Data exfiltration (mount + network combined) | A prompt-injected script could read a mounted folder and send it out if unrestricted `net` is attached [I] | **Internet off by default.** Require explicit phone approval and `policyBackend` host allowlist (`connectByName: true`) whenever a folder is mounted [S7, I] |
| `policyBackend` limits and worker bug | Encrypted Client Hello hides inner SNI; DoH hides `dnsName`; non-80/443 ports have no sniffed name; `worker: true` refuses `policyBackend` (`#15`) [S7, S14] | Run one sandbox sidecar per task so main-thread execution is isolated per process until `#15` is resolved; block UDP and non-allowlisted ports [I] |
| Host RAM exhaustion and `#391` OOM vsock loss | No memory balloon; freed guest memory stays allocated until VM stops [S11]. Guest OOM breaks vsock permanently (`#391`) [S14] | Cap `memoryMiB` (512 MiB Alpine, 1024 MiB Debian), enforce per-command timeout, and stop/recycle the VM process between tasks or when idle [I] |
| V8 / Wasm JIT sandbox escape | Theoretical engine bug could escape Node process [I] | Run the Node sidecar as an unprivileged child process with minimal environment variables and zero gateway/Tendril keys [I] |
| Guest ASLR disabled by default | Bundled initramfs sets `randomize_va_space=0` for JIT reuse [S11] | Test `aslr: true` speed cost [M]; enable by default if overhead is modest [I] |

**Resource cost and non-technical setup:**

- Disk: Node 24.20+ sidecar (~90 to 120 MB [I, M]) + `unkernel.wasm` (13.3 MB) + Alpine (4.0 MB) or Debian (77.8 MB) [S3].
- Memory: 48 MiB idle Alpine boot [S1], active cap 512 to 1024 MiB [I, M]; recycle VM when idle so host RSS returns under the desktop worker's 0.5 GB idle budget [S11, S15].
- Setup: zero Docker Desktop, zero WSL2, zero Hyper-V, zero admin privileges, zero terminal commands [I]. One toggle or one-tap opt-in download inside the desktop worker window.

**Licence and maintenance risk:**

- Caboose is Apache-2.0 [S18]; `unkernel.wasm` and Alpine busybox are `GPL-2.0-only` [S1, S13]. Run `unkernel` in a separate Node sidecar process (talking over stdio/IPC) and prefer an opt-in first-enable download showing the GPLv2 notice, `THIRD-PARTY.md`, and source pointer [I].
- Maintenance risk is **high** today (5.5 weeks old, single primary maintainer, experimental worker mode) [S4, S12]. Pin the exact release tag and SHA-256 checksum, and keep Caboose's `computer_*` MCP contract completely runtime-agnostic so a native microVM or container can replace `unkernel` later [I].

### 2.2 Placement (b): on the phone itself (no)

**Invented scenarios (why it fails in practice):**

| Scenario | What breaks | Mark |
|---|---|---|
| 1. Offline Linux scripts on a flight (Lukas, Android/iPhone) | iOS 26 and earlier lack JSPI; iPadOS 27 hits Safari JIT crash loops (`#211`, `#342`); `apk`/`apt` cannot run offline; duplicates Caboose's existing 6.4 MB Pyodide + JS `code_run` | [S1, S14, S19, S20] |
| 2. CLI or web task on mobile data (Maya, iPhone) | Networking inside a WebView requires a Wisp WebSocket proxy (no DNS, no half-close, proxy sees target hosts and plain HTTP) while holding 256 to 512 MiB of non-reclaimable WebView RAM that triggers iOS jetsam kills | [S1, S7, S11, S21, S23] |

**Platform and store rules:**

| Platform | Rule and technical constraint | Effect | Mark |
|---|---|---|---|
| **iPhone (App Store)** | Guideline 2.5.2 forbids downloading/executing code that adds or changes functionality. `unkernel` downloads a Linux kernel, ARM64 distros, compiles JIT Wasm modules at runtime, and installs packages | **Blocker.** Even Caboose's tiny JS `code_run` seeks Apple clarity under 2.5.2 | [S20, S22] |
| **iPhone (OS limits)** | JSPI needs iOS 27+; open Safari JIT crashes (`#211`, `#342`); 4 GB iPhones jetsam-kill at ~2.1 GB; `autoMemoryMiB()` caps phones at 512 MiB | **Blocker** for reliability and older devices | [S1, S14, S21, S23] |
| **Android (`play`)** | Needs Chrome/WebView 137+ for JSPI. Play Device and Network Abuse policy exempts code inside a VM/interpreter with indirect API access (covers Pyodide) | Technically closer, **not worth it**: large binary/RAM/battery cost, Wisp proxy needed for network, GPLv2 notice burden, marginal gain over Pyodide `code_run` | [S1, S19, S24, I] |
| **Android (`full`)** | Sideloaded, no Play review | Still constrained by battery, RAM without balloon, Wisp dependency, and duplication with Pyodide | [S7, S11, S19, I] |

### 2.3 Placement (c): user's own server or cloud machine over Tendril (secondary / deferred)

**Invented scenarios:**

| Scenario | Role | Why deferred |
|---|---|---|
| 1. Always-on home mini-PC (Lukas, `homebox.test`) | Keeps the agent's computer online when Lukas's laptop is closed or travelling | On a Linux server, native **rootless Podman/Docker** or **Firecracker/libkrun** deliver near-native CPU speed, real cgroup memory reclamation, and mature networking [I] |
| 2. Cheap unprivileged VPS without KVM (Jonas) | Runs `unkernel` inside Node 24.20+ behind a Tendril host when nested KVM and root Docker are absent | Niche case; still requires user-managed VPS, OS updates, and monthly bill [I] |

A Caboose-hosted cloud sandbox would violate the repository's `No server component` non-goal [S15, S18]. Placement (c) stays deferred behind the same runtime-agnostic `computer_*` MCP contract so self-hosters can plug in native containers or microVMs first [I].

## 3. How it appears in Caboose (placement a)

### System topology

```mermaid
flowchart LR
    subgraph Phone["Phone (Caboose Core)"]
        UI["Chat, Approvals, Agent's Computer View"]
        MC["MCP Client"]
        PT["Tendril FFI (Kotlin / Swift)"]
        UI <--> MC
        MC <--> PT
    end

    subgraph Pipe["Untrusted Byte Pipes"]
        R["LAN / Overlay / Tendril Relay"]
    end

    subgraph Desk["Desktop Worker"]
        DT["Tendril Host (Rust)"]
        GE["Grant Enforcer (default deny)"]
        MCP["Local MCP Server (computer_*)"]
        SC["Node 24.20+ Sidecar (unprivileged)"]
        UK["unkernel.wasm (Alpine / Debian, GPLv2)"]
        FS["9p Mounts (RO default) + Export Gate"]
        NET["policyBackend (Off by default)"]
        FB["/dev/fb0 Frame Tap (on demand)"]
        DT <--> GE
        GE <--> MCP
        MCP <--> SC
        SC <--> UK
        SC <--> FS
        SC <--> NET
        SC <--> FB
    end

    PT <== "Noise_XXhfs E2E Session" ==> R
    R <==> DT
```

### MCP tools over Tendril

The desktop worker exposes the `computer` tool group (default **Off**; omitted from `tools/list` when off so Invariant 2 holds). Tool names, descriptions, and schemas are fixed at compile time (Invariant 1) and stay **runtime-agnostic** so `unkernel` can be replaced later without changing the phone apps [I].

| Tool | Parameters (fixed schema) | Default Tendril grant | Phone approval (ADR 0003) | Output |
|---|---|---|---|---|
| `computer_run` | `command`, `timeout_s`, optional `mount_id` | `computer.exec` (Off) | First run asks; offline unmounted sandbox can be allowed for session | Fenced `<untrusted_output>` (`stdout`, `stderr`, `exit_code`, capped at 4000 chars like `code_run`) |
| `computer_files` | `op` (`list`, `read`, `write`, `export`), `path`, optional `target_folder` | `computer.mount.ro:<canonical>/*`, `computer.mount.rw:<canonical>/*`, `computer.export:<canonical>/*` | Reading a newly shared folder or **exporting** any file to a host folder always asks on phone | Fenced text preview or export receipt |
| `computer_view` | `mode` (`terminal`, `screen`) | Same as `computer.exec` | Allowed when session is active | Last terminal lines or on-demand PNG from `vm.frame()` (`/dev/fb0`) |
| `computer_reset` | `mode` (`soft`, `clean`) | `computer.exec` | Asks if unsaved files exist in `/work` | Fresh overlay confirmation |

### Dual approvals and Stop

| Control | How it works | Guarantee |
|---|---|---|
| Tendril grants on desktop | `computer.exec`, `computer.mount.ro:<path>/*`, `computer.mount.rw:<path>/*`, `computer.export:<path>/*`, `computer.net:<allowlist>` checked on every call with canonical paths | Default deny; phone Auto mode never turns on a disabled desktop switch or escapes a mounted folder [S15, S16] |
| Phone approval card | Non-skinnable amber gate (`Not now` left, `Allow once` right, optional `Always for this folder`) drawn from the real tool call | Agent cannot style, read, or dismiss the card [S16] |
| Stop (phone) | Red **Stop** button on chat task card, **Agent's computer** live view, and running notification sends `control` `cancel_call` over Tendril | Kills guest process (`SIGINT`/`SIGKILL`) or calls `vm.stop()`; discards unsaved exports; reports plainly (`Stopped. Nothing was saved to your computer.`) |
| Stop / Pause (desktop) | Tray popover and control window **Stop** / **Pause** button | Ends the Node sidecar immediately even if the phone is offline |

### What the phone and desktop show while it runs

- **Chat task card:** Amber lamp + `STUDIO PC · AGENT'S COMPUTER`, plain step line, elapsed time, `Read only` / `No internet` badge, **Open** and **Stop**.
- **Agent's computer view (phone):** Header (`Agent's computer`), amber status bar (`Working on Studio PC · Isolated computer · No internet`), **Live view** (live terminal tail, or `/dev/fb0` frame on demand when a graphical program draws [S10]), **What it can see** card (shared folders + internet state), 3-stop track, and bottom bar (**Hide** left, **Stop** right).
- **Desktop worker section:** **Agent's computer** card inside the control window with plain switches (`Agent's computer`, `Internet access`, `Keep changes`), shared folders list with **Remove**, memory/disk readout, **Reset** (left) and **Stop** (right), plus redacted 30-day activity log.

### Invariants check

| Invariant | How this design holds it |
|---|---|
| **1. Byte-stable prompt prefix** | Sandbox state, live RAM, mount count, and elapsed time never enter the frozen prompt or tool block. Enabled `computer_*` tools have fixed compile-time schemas. Outputs are fenced as untrusted data. |
| **2. Only offer what the server has** | Disabled on desktop means omitted from MCP `tools/list`. No dead **Agent's computer** buttons when no paired worker offers it. |
| **3. No secrets in tree, logs, or backups** | Node sidecar receives no Tendril/gateway keys. Desktop activity log holds time, tool kind, redacted target, and allow/deny only, never file contents or command output. |
| **4. Consent is the user's to set** | Dual enforcement: Tendril default-deny grants on desktop plus non-skinnable ADR 0003 phone approval cards. Host mounts are read-only by default; host exports always ask first by default. |

### Mockups under `design/agent-computer/`

All mockups use plain words (zero "unkernel", "WASM", "JSPI", "9p", "vsock", "MCP", "Noise", or "SNI"), invented data (`Studio PC`, `Maya's Pixel`, `Documents/Receipts-2026`, `2026-summary.csv`), dismissive button left and main action right (stacked main-on-top at largest text), rendered light and dark at normal and largest text.

| Screen | HTML mockup | Rendered PNGs | Key elements |
|---|---|---|---|
| Phone live view of agent's computer | `design/agent-computer/agent-computer-phone.html` | `shots/agent-computer-phone-normal.png`, `shots/agent-computer-phone-largest.png` | Status bar, **Live view** terminal preview, **What it can see** (`Documents/Receipts-2026 · Read only`, `Internet: Off`), 3-stop track, **Hide** / **Stop** |
| Phone approval card for file export | `design/agent-computer/approve-computer-action.html` | `shots/approve-computer-action-normal.png`, `shots/approve-computer-action-largest.png` | Running track with **Live view** and **Stop**, amber gate (`STUDIO PC · SAVE FILE`), `2026-summary.csv`, honesty line, **Not now** / **Allow once**, secondary **Always for this folder** |
| Desktop worker section | `design/agent-computer/desktop-computer-section.html` | `shots/desktop-computer-section-normal.png`, `shots/desktop-computer-section-largest.png` | **Agent's computer** card with switches (`Agent's computer`, `Internet access`, `Keep changes`), shared folder row with **Remove**, memory/disk readout, **Reset** / **Stop**, paired phone summary, redacted activity log |

## 4. Alternatives compared and kill criteria

| Option | Isolation boundary | CPU speed | Boot time | Non-technical desktop setup | Host OS deps | Licence | Fit: desktop worker vs server |
|---|---|---|---|---|---|---|---|
| **`unkernel`** (Wasm Linux + aarch64 JIT) | Wasm memory + Linux kernel + 9p/net gates | Slow to medium (emulated aarch64) | ~0.3 s Alpine [S1] | **Best** (zero Docker/WSL2/admin) | Node 24.20+ (JSPI) [S1] | `MIT AND GPL-2.0-only` [S1] | **Best for consumer desktop sandbox**; weak on servers |
| **Rootless containers** (`Podman`, `Docker`, `Lima`, `OrbStack`) | Linux namespaces + cgroups (VM on macOS/Windows) | Near-native | ~0.5 to 2 s (after VM up) | Poor (install/update Docker, WSL2, or Lima) | Linux kernel or VM runtime | Apache-2.0 / commercial | Poor for non-technical desktop; **best for Linux servers** |
| **Native microVMs** (`Apple Virtualization.framework`, `Hyper-V`, `KVM` + `Firecracker`/`libkrun`) | Hardware VM (strongest) | Near-native | ~0.1 to 1 s | Medium (bundled helper needs OS hypervisor entitlements/signing) | Platform-specific hypervisor | Apache-2.0 / OS API | Strong long-term desktop option if Caboose commits; **best for cloud/server** |
| **OS process sandboxes** (`bubblewrap`+`Landlock`, `Seatbelt`, `AppContainer`) | Host kernel syscall/path rules | Native | < 50 ms | Good (no VM) | 3 separate implementations; fragile across macOS/Windows | MIT / BSD / OS API | Low consistency; hard to give uniform Python/PDF toolchain on Windows |
| **Hosted cloud sandboxes** (`E2B`, `Modal`, `Daytona`, `Cloudflare Sandboxes`) | Remote microVM/container | Fast (cloud) | ~0.2 to 2 s | Account, billing, API key | Cloud provider + network | Proprietary / Apache-2.0 | **Violates non-goal** (no hosted cloud server / sends personal files off-device) |
| **In-app / browser sandboxes** (`Pyodide`, `WebContainers`, `CheerpX`/`WebVM`) | WebView / WASM | Slow to medium | ~1 to 3 s | Good (already in Caboose for Python/JS [S19, S20]) | WebView / browser | MPL-2.0 / proprietary | Fine for snippets (`code_run`); `WebContainers` and `CheerpX` are proprietary or browser-focused |

**Relative takeaway:** `unkernel` wins only in the narrow gap of a **zero-prerequisite, cross-platform desktop sandbox** for everyday scripts, document processing, and light repo checks. On Linux servers, for heavy builds, or for web browsing, native microVMs/containers and native isolated browsers win decisively [I].

### What would make unkernel a NO (kill criteria)

| Condition | Result |
|---|---|
| Real-world task speed fails (10 PDF receipts in `python3` or a 50-test `pytest` suite takes > 60 s) [M] | Reject `unkernel`; evaluate bundled `libkrun` / Apple Virtualization / rootless container |
| `#15` (no `policyBackend` in `worker: true`) or `#391` (OOM kills vsock) stays open at build time [S14] | Do not enable guest networking or long-lived shared VMs |
| Node sidecar + un-reclaimed guest RAM (> 1.2 GB peak) destabilizes 8 GB laptops [S11, M] | Restrict to 16 GB+ desktops or reject |
| Owner rejects carrying `GPL-2.0-only` notice/source-offer obligations even as an opt-in download | Reject `unkernel` completely |
| Upstream project stalls, drops maintenance, or repeatedly breaks APIs (high bus factor) [S4] | Swap behind the runtime-agnostic `computer_*` MCP contract |

### Deferred measuring checks (not run now)

If the owner later approves desktop work, add **Spike 0D** on a branch (keeping `main` unchanged per 20 December decision [S15]):

| Check | What to measure | Mark |
|---|---|---|
| Real workload speed | Wall time for 14-PDF `pdftotext` + `python3` VAT script and 50-test `pytest` on Alpine vs Debian (`aslr: false` and `true`) | [M] |
| Memory and recycle | Node 24.20+ idle RSS, peak RSS during 512/1024 MiB cap, and full memory release after stopping sidecar | [M] |
| Escape checks | `nodeFs()` symlink-swap attempts, overlapping mount refusal, `policyBackend` SNI/Host/UDP blocking, Auto mode vs desktop deny | [M] |
| Live view bandwidth | `/dev/fb0` PNG frame size and latency over Tendril relay vs terminal text tail | [M] |

## 5. Open questions for the owner

| # | Question (with context) | Options | Recommended answer |
|---|---|---|---|
| 1 | **Default role in desktop worker:** Today `desktop-worker.md` plans raw host `terminal` (`shell.exec`). An isolated sandbox avoids exposing `~/.ssh` and browser cookies to agent scripts. | (a) Isolated sandbox default, raw host `terminal` opt-in for developers; (b) Raw host `terminal` default; (c) Drop sandbox entirely | **(a) Isolated sandbox first; raw host terminal strictly opt-in.** |
| 2 | **Licence and delivery boundary:** Caboose is Apache-2.0, while `unkernel.wasm` is `GPL-2.0-only`. Shipping inside the main installer increases legal/notice work. | (a) Opt-in download on first enable in a separate Node sidecar with GPLv2 notice and source pointer; (b) Bundle in installer; (c) Reject GPLv2 dependencies | **(a) Opt-in download in a separate sidecar process.** |
| 3 | **Browser boundary:** Chromium/Firefox inside `unkernel` need 2 GiB RAM and 10 to 65 s to start [S6], far worse than Caboose's phone browser lane or a native isolated desktop browser. | (a) Keep web browsing out of `unkernel`; (b) Run Firefox/Chromium inside `unkernel` | **(a) Keep web browsing out of `unkernel`.** |
| 4 | **Default isolation policy:** Combining host folder mounts with unrestricted internet enables silent data exfiltration via prompt injection. | (a) Zero mounts and zero internet by default; ask on phone before mounting (read-only first), exporting, or allowlisting hosts; (b) Mount home folder or allow internet by default | **(a) Strict default-deny on both desktop and phone.** |
| 5 | **Server placement (c):** Always-on Linux servers solve laptop sleep, but native containers/microVMs beat emulation there. | (a) Keep (c) deferred and runtime-agnostic behind `computer_*` MCP; (b) Design `unkernel` server mode now | **(a) Keep (c) deferred; prefer native containers/microVMs on Linux servers.** |

## 6. Sources

All external and local sources were read on **2026-12-20**.

| Mark | Source |
|---|---|
| S1 | `https://github.com/pithings/unkernel` (`README.md`, read at commit `580e63d`, 2026-12-17) |
| S2 | `pithings/unkernel` `package.json` (v0.3.0, `engines.node >=24.20`, `license: MIT AND GPL-2.0-only`) |
| S3 | `pithings/unkernel` release `v0.3.0-261211-8c60aa6` (2026-12-11) asset listing |
| S4 | `pithings/unkernel` GitHub metadata (`createdAt: 2026-11-12`, `pushedAt: 2026-12-18`, stars/forks), contributors, and recent commits |
| S5 | `pithings/unkernel` `js/core/support.ts` and `js/core/kernel.ts` (JSPI requirement) |
| S6 | `pithings/unkernel` `web/src/apps/browsers/chromium.ts` and `firefox.ts` (install sizes, RAM, startup times) |
| S7 | `pithings/unkernel` `docs/1.sdk/4.network.md` (`directBackend`, `wispBackend`, `policyBackend`, `fetchRoutes`, Tailscale) |
| S8 | `pithings/unkernel` `docs/1.sdk/6.disks.md` and `docs/1.sdk/7.mounts.md` (9p mounts, `metatimeout=1000`, disks) |
| S9 | `pithings/unkernel` `docs/1.sdk/3.commands.md` (host commands) |
| S10 | `pithings/unkernel` `docs/1.sdk/10.display.md` and `docs/1.sdk/13.wayland.md` (`/dev/fb0`, `vm.frame()`, `wland`) |
| S11 | `pithings/unkernel` `docs/1.sdk/14.snapshots.md` and `docs/1.sdk/16.options.md` (`forkDisks`, no memory balloon, `aslr: true`) |
| S12 | `pithings/unkernel` `docs/1.sdk/15.worker.md` (worker mode marked experimental) |
| S13 | `pithings/unkernel` `LICENSE` (GPL-2.0), `LICENSE-MIT`, and `THIRD-PARTY.md` |
| S14 | `pithings/unkernel` open issues `#15`, `#132`, `#211`, `#332`, `#342`, `#369`, `#391` |
| S15 | [Paired desktop worker](desktop-worker.md) (owner decisions in section 5, Tendril grants, store rules, idle budget) |
| S16 | [Approvals are the user's to set](../adr/0003-approvals-are-the-users-to-set.md) |
| S17 | `pithings/unkernel` `js/node/nodefs.ts` (`O_NOFOLLOW`, `SwapLock`, missing `openat2(RESOLVE_BENEATH)` note) |
| S18 | Caboose `LICENSE` (Apache-2.0) and `AGENTS.md` (non-goals and invariants) |
| S19 | [Python in code_run](../architecture/python-code-run.md) (Pyodide 6.4 MB sandbox) |
| S20 | [Code on iPhone](../architecture/code-on-iphone.md) (WKWebView worker sandbox and Apple 2.5.2 note) |
| S21 | `pithings/unkernel` `js/web/memory.ts` (`autoMemoryMiB()` 512 MiB mobile cap) |
| S22 | [App Store rules for servers and services](../reference/app-store-policy.md) (Guideline 2.5.2) |
| S23 | [One omni model](omni-model.md) (iOS jetsam reference on 4 GB devices) |
| S24 | [Google Play policy by feature](../reference/play-policy.md) (Device and Network Abuse VM exemption) |
| S25 | [Browser and automation](browser-and-automation.md) and [In-app browser lane](../architecture/browser-lane.md) |
| S26 | Companion repos: `nocturne` (`README.md`, `docs/overview.md`) and `tendril` (`README.md`, `docs/overview.md`) |
