import AVFoundation
import CoreLocation
import Foundation
import SwiftData
import UserNotifications

/// Turns the live app state into the report of one part, and runs the fixes that `app_change` is allowed to make.
extension AppModel {
    private static let shClock: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm"; return f
    }()
    private static let shDayClock: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE d MMM HH:mm"; return f
    }()

    func shAt(_ d: Date?, now: Date = .now) -> String {
        guard let d else { return "never" }
        let cal = Calendar.current
        return (cal.isDate(d, inSameDayAs: now) ? "today " : "") + (cal.isDate(d, inSameDayAs: now) ? Self.shClock : Self.shDayClock).string(from: d)
    }

    func selfHelpReport(_ part: String) async -> SelfHelpState? {
        switch part {
        case "server": return selfHelpServer()
        case "models": return selfHelpModels()
        case "search": return selfHelpSearch()
        case "services": return selfHelpServices()
        case "mail": return selfHelpMail()
        case "memory": return selfHelpMemory()
        case "runs": return selfHelpRuns()
        case "phone": return await selfHelpPhone()
        case "tools": return selfHelpTools()
        default: return nil
        }
    }

    func selfHelpStatus(_ part: String) async -> String? {
        await selfHelpReport(part).map { SelfHelp.lines($0).joined(separator: "\n") }
    }

    private func serverName(_ s: ModelServer) -> String { s.name.isEmpty ? (settings.label(s).isEmpty ? "Server" : settings.label(s)) : s.name }

    private func selfHelpServer() -> SelfHelpState {
        let all = settings.servers.isEmpty ? [settings.main] : settings.servers
        if all.isEmpty { return SelfHelpState(part: "server", title: "Server", subject: "Server", status: "Not set up", tone: "amber", why: "No server is set up yet.", rows: ["No model server is set up."], fixes: [FixOpt(action: "check_server", target: "first", label: "Check again")], screen: "server:first", screenTitle: "Server", setup: true) }
        let rows = all.map { s -> String in
            let st = status(s); let jobs = jobs(of: s).map(\.noun).joined(separator: ", ")
            let words = st.words.trimmingCharacters(in: CharacterSet(charactersIn: "."))
            return "\(serverName(s)): \(words.prefix(1).lowercased() + words.dropFirst()). At \(s.url)." + (jobs.isEmpty ? "" : " Jobs: \(jobs).")
        }
        var primary = all[0], worst = -1
        for s in all {
            let l = status(s).light
            let rank = l == .refused || l == .down ? 3 : l == .checking ? 2 : l == .ok ? 1 : 0
            if rank > worst { worst = rank; primary = s }
        }
        let st = status(primary), words = st.words.trimmingCharacters(in: CharacterSet(charactersIn: "."))
        let rec = SelfHelpFaults.current.get("server", primary.id)
        let fault = (worst >= 2 ? rec.map { "\(shAt($0.at)), \($0.code.lowercased())." } : nil) ?? ""
        let statusWord = worst >= 3 ? "Not working" : worst == 2 ? "Needs you" : worst == 1 ? "Working" : "Not checked"
        let tone = worst >= 3 ? "red" : worst == 2 ? "amber" : worst == 1 ? "green" : "grey"
        let name = settings.label(primary).isEmpty ? serverName(primary) : settings.label(primary)
        let why = worst >= 2 ? (rec.map { "\(name) did not answer since \(Self.shClock.string(from: $0.at))." } ?? "\(name): \(words.prefix(1).lowercased() + words.dropFirst()).") : "The server answered."
        return SelfHelpState(part: "server", title: "Server", subject: name, status: statusWord, tone: tone, why: why, rows: rows, lastFault: fault,
                             fixes: [FixOpt(action: "check_server", target: primary.id, label: "Check again")], screen: "server:\(primary.id)", screenTitle: "Server")
    }

    private func selfHelpModels() -> SelfHelpState {
        var rows: [String] = [], cards: [[String]] = [], fixes: [FixOpt] = []
        let chatServer = settings.of(.chat), chatList = states[chatServer.url].list
        if chatList == nil { rows.append("The server has not answered yet.") }
        let jobNames: [(Job, String)] = [(.chat, "Chat"), (.images, "Pictures"), (.hear, "Hearing"), (.speak, "Voice"), (.research, "Research"), (.second, "Second opinion")]
        for (job, label) in jobNames {
            if job == .research && settings.pick(.research).model.isEmpty || job == .second && settings.pick(.second).model.isEmpty { continue }
            let m = model(job), s = settings.of(job), list = states[s.url].list
            if m.isEmpty {
                if job == .hear, ear.can != .hear {
                    let size = megabytes(ear.bytes)
                    if ear.can == .load {
                        rows.append("\(label): not chosen. This phone can listen after a download of \(size).")
                        fixes.append(FixOpt(action: "download_ear", target: "hear", label: "Download \(size)", asks: true, confirms: true))
                    } else { rows.append("\(label): not chosen.") }
                } else { rows.append("\(label): not chosen.") }
                cards.append([label, "Not chosen"])
                let choices = options(job, s).map(\.id)
                if choices.count == 1 { fixes.append(FixOpt(action: "set_model", target: "\(job.rawValue):\(choices[0])", label: "Use \(choices[0]) for \(job.noun)", asks: true)) }
            } else {
                let shown = ChatModel.named(m, s)
                if let check = list?.check(m) {
                    rows.append("\(label): \(shown). Checked: \(check.summary)")
                    cards.append([label, "\(shown) · checked: \(check.summary)"])
                } else {
                    let vision = list?.models.first { $0.id == m }?.vision
                    let says = vision == true ? "the list says it takes images" : vision == false ? "the list says it does not take images" : "the list does not say whether it takes images"
                    rows.append("\(label): \(shown). \(says).")
                    let short = vision == true ? "the list says it takes images" : vision == false ? "the list says it does not take images" : "the list does not say about images"
                    cards.append([label, "\(shown) · \(short)"])
                }
            }
        }
        if fixes.count == 1 && fixes[0].action == "download_ear" {
            let size = fixes[0].label.replacingOccurrences(of: "Download ", with: "")
            return SelfHelpState(part: "models", title: "Models", subject: "Hearing", status: "Not set up", tone: "amber", why: "This phone can listen after a download of \(size).",
                                 rows: ["Hearing: not chosen. This phone can listen after a download of \(size)."], fixes: fixes, screen: "models", screenTitle: "Models", cardState: "Hearing · Not set up")
        }
        if chatList == nil { return SelfHelpState(part: "models", title: "Models", subject: "Models", status: "Not checked", tone: "grey", why: "The server has not answered yet.", rows: rows, screen: "models", screenTitle: "Models", jobs: cards) }
        let first = fixes.first
        let why = first.map { $0.label.prefix(1).uppercased() + $0.label.dropFirst() + "." } ?? ""
        return SelfHelpState(part: "models", title: "Models", subject: "Models", status: fixes.isEmpty ? "Working" : "Needs you", tone: fixes.isEmpty ? "green" : "amber", why: why, rows: rows, fixes: fixes,
                             screen: "models", screenTitle: "Models", cardState: "", jobs: fixes.isEmpty ? cards : [])
    }

    private func selfHelpSearch() -> SelfHelpState {
        let s = settings, kind = s.search, login = searchLogin(kind)
        let kagiSignedIn = kind == .kagi && kagi.isSignedIn
        let hasKey = !kind.needsKey || !login.key.isEmpty || kagiSignedIn
        if searchShut(kind) {
            return SelfHelpState(part: "search", title: "Web search", subject: kind.label, status: "Not working", tone: "amber", why: KeyShut.words("key for \(kind.label)"),
                                 rows: ["Chosen: \(kind.label). Its key does not open right now."], screen: "search", screenTitle: "Web search")
        }
        let extra = kind != .builtIn && kind.billed ? "Credit is added on the \(kind.label) website." : ""
        if kind.needsKey && !hasKey {
            let why = "\(kind.label) needs a key from your \(kind.label) account." + (kind.billed ? " Each search is billed there." : "")
            return SelfHelpState(part: "search", title: "Web search", subject: kind.label, status: "Not set up", tone: "amber", why: why,
                                 rows: ["Chosen: Built in. \(kind.label) needs a key from your \(kind.label) account."], screen: "search", screenTitle: "Web search", extraScreen: extra, cardState: "Built in · \(kind.label) not set up", setup: true)
        }
        let key = kind == .builtIn ? "builtin" : kind.rawValue
        let rec = SelfHelpFaults.current.get("search", key)
        let chosen = "Chosen: \(kind.label). " + (kind == .builtIn ? "No account needed." : !kind.needsKey ? "Key: not needed." : (kagiSignedIn && login.key.isEmpty ? "Signed in on this iPhone." : "Key: saved on this phone."))
        var rows = [chosen]
        let failed = rec != nil || (kind != .builtIn && (searchStatus == .failed || searchStatus == .keyRefused))
        if failed {
            let reason = rec?.code ?? (searchStatus == .keyRefused ? "it did not accept the key" : "it gave an error")
            let at = rec?.at ?? searchCheckedAt ?? .now
            let fault = kind == .builtIn ? "\(shAt(at)), the built-in search was turned away. Its reason: \(reason)." : "\(shAt(at)), \(kind.label) could not be used: \(reason). The built-in search answered instead" + (rec.map { ", \($0.count) times since" } ?? "") + "."
            let why: String
            if reason.lowercased().contains("credit") { why = "No credit left on your \(kind.label) account since \(Self.shClock.string(from: at)). The built-in search answered instead" + (rec.map { ", \($0.count) times." } ?? ".") }
            else if kind == .builtIn { why = "The built-in search is turned away, so searches use Wikipedia only." }
            else { why = "\(kind.label) is not working: \(reason)." }
            var fixes: [FixOpt] = []
            if kind != .builtIn && kind.needsKey { fixes.append(FixOpt(action: "check_search", target: kind.rawValue, label: "Check \(kind.label) again", asks: kind.billed, confirms: kind.billed)) }
            if kind != .builtIn { fixes.append(FixOpt(action: "use_builtin_search", label: "Use the built-in search", asks: true)) }
            rows.append(kind == .builtIn ? "State: not working." : "Built in answered instead.")
            return SelfHelpState(part: "search", title: "Web search", subject: kind.label, status: "Not working", tone: "red", why: why, rows: rows, lastFault: fault, fixes: fixes, screen: "search", screenTitle: "Web search", extraScreen: extra)
        }
        let last = searchCheckedAt ?? (kind == .builtIn ? rec?.at : nil)
        if let last {
            rows.append("Last search: \(shAt(last)), it answered.")
            return SelfHelpState(part: "search", title: "Web search", subject: kind.label, status: "Working", tone: "green", why: "Last search \(Self.shClock.string(from: last)).", rows: rows, screen: "search", screenTitle: "Web search", extraScreen: extra)
        }
        return SelfHelpState(part: "search", title: "Web search", subject: kind.label, status: "Working", tone: "green", why: kind == .builtIn ? "The built-in search answers." : "Every web search, in chats, runs and research.", rows: rows, screen: "search", screenTitle: "Web search", extraScreen: extra)
    }

    private func selfHelpServices() -> SelfHelpState {
        let all = connections.all
        if all.isEmpty { return SelfHelpState(part: "services", title: "Services", subject: "Services", status: "Working", tone: "green", why: "No services are added.", rows: ["No services are added."], screen: "services", screenTitle: "Services", cardState: "No services") }
        var rows: [String] = []
        var worst = 0, primary = all[0], tone = "green", why = "", statusWord = "Working", fault = ""
        var fixes: [FixOpt] = []
        for c in all {
            let st = connections.signIns.status(c.id), count = connections.tools.lists[c.id]?.count
            let checking = connections.tools.asking[c.id] != nil || st.state == .checking
            var rank = 1, w = "Ready", word = "ready", t = "green"
            if !c.on { rank = 0; w = "Off. Caboose does not use it."; word = "off"; t = "grey" }
            else if checking { rank = 2; w = "Checking"; word = "checking"; t = "amber" }
            else {
                switch st.state {
                case .signIn: rank = 2; word = "sign in"; w = st.detail.isEmpty ? (connections.hasKey(c) ? "The service does not take this key." : "Sign in to use this service.") : st.detail; t = "amber"
                case .fault: rank = 3; word = "failed"; w = "Cannot connect. \(st.detail)"; t = "red"
                case .partial: rank = 2; word = "not well"; w = st.detail; t = "amber"
                case .added where count == nil: rank = 0; word = "not checked"; w = "Not checked"; t = "grey"
                case .added, .ready, .checking: rank = 1; word = "ready"; w = count.map { "Ready, \($0 == 1 ? "1 tool" : "\($0) tools")" } ?? "Ready"; t = "green"
                }
            }
            let toolLevel = c.on ? "ask" : "off"
            rows.append("\(c.name): \(word), \(w.trimmingCharacters(in: CharacterSet(charactersIn: "."))). \(count ?? 0) tools, their level is \(toolLevel).")
            if rank > worst {
                worst = rank; primary = c; tone = t; statusWord = rank >= 3 ? "Not working" : rank == 2 ? "Needs you" : "Working"
                why = "\(c.name) is \(word): \(w.prefix(1).lowercased() + w.dropFirst().trimmingCharacters(in: CharacterSet(charactersIn: ".")))."
                let rec = SelfHelpFaults.current.get("services", c.id.uuidString)
                fault = rank >= 2 ? (rec.map { "\(shAt($0.at)), \(c.name) failed: \($0.code)." } ?? "") : ""
            }
        }
        if worst >= 2 {
            if primary.on {
                if connections.signIns.status(primary.id).state != .signIn { fixes.append(FixOpt(action: "check_service", target: primary.id.uuidString, label: "Check \(primary.name) again")) }
                fixes.append(FixOpt(action: "switch_service", target: "\(primary.id.uuidString):off", label: "Switch \(primary.name) off", asks: true))
            } else { fixes.append(FixOpt(action: "switch_service", target: "\(primary.id.uuidString):on", label: "Switch \(primary.name) on", asks: true)) }
            return SelfHelpState(part: "services", title: "Services", subject: primary.name, status: statusWord, tone: tone, why: why, rows: rows, lastFault: fault, fixes: fixes, screen: "services", screenTitle: "Services")
        }
        return SelfHelpState(part: "services", title: "Services", subject: "Services", status: "Working", tone: "green", why: "Every service is ready or off.", rows: rows, screen: "services", screenTitle: "Services", cardState: "Services")
    }

    private func selfHelpMail() -> SelfHelpState {
        let boxes = mail.all
        if boxes.isEmpty { return SelfHelpState(part: "mail", title: "Mail", subject: "Mail", status: "Not set up", tone: "amber", why: "No mailbox is added yet.", rows: ["No mailbox is added."], screen: "mail", screenTitle: "mail", cardState: "No mailbox", setup: true) }
        var rows: [String] = [], worst = 0, primary = boxes[0], tone = "green", statusWord = "Working", why = "", fault = ""
        for b in boxes {
            let s = MailShown(b, mail)
            let name = b.address
            rows.append("\(name): \(s.line.trimmingCharacters(in: CharacterSet(charactersIn: "."))). Last checked \(shAt(b.checked)).")
            let rank = s.light == .red ? 3 : s.light == .amber ? 2 : 1
            if rank > worst {
                worst = rank; primary = b; tone = s.light == .red ? "red" : s.light == .amber ? "amber" : "green"
                statusWord = s.light == .red ? "Not working" : s.light == .amber ? "Needs you" : "Working"
                why = s.line.hasPrefix(b.provider) || s.line.contains("refused") || s.line.contains("needs") ? s.line : "\(b.address) is \(s.line.prefix(1).lowercased() + s.line.dropFirst().trimmingCharacters(in: CharacterSet(charactersIn: ".")))."
                let rec = SelfHelpFaults.current.get("mail", "\(b.id)")
                fault = rec.map { "\(shAt($0.at)), \(b.provider) failed: \($0.code)." } ?? ""
            }
        }
        var fixes: [FixOpt] = []
        if worst >= 2 {
            if !primary.read && !primary.send { fixes.append(FixOpt(action: "switch_mail", target: "\(primary.id):on", label: "Switch mail on", asks: true)) }
            else if case .failed(let k) = primary.state, k != .passwordRefused && k != .needsAppPassword && k != .appPasswordsOff, k != .offline { fixes.append(FixOpt(action: "check_mail", target: "\(primary.id)", label: "Check mail again")) }
        }
        return SelfHelpState(part: "mail", title: "Mail", subject: boxes.count == 1 ? primary.address : "Mail", status: statusWord, tone: tone, why: why, rows: rows, lastFault: fault,
                             fixes: fixes, screen: "mail:\(primary.id)", screenTitle: "the mailbox")
    }

    private func selfHelpMemory() -> SelfHelpState {
        let m = settings.mem
        if m.url.isEmpty || !m.on {
            let on = !m.url.isEmpty && !m.on
            return SelfHelpState(part: "memory", title: "Memory", subject: on ? "Nowledge Mem" : "On this phone", status: "Working", tone: "green",
                                 why: on ? "Off. Chats use About me." : "Chats use About me on this phone.",
                                 rows: [on ? "Nowledge Mem: off. Chats use About me." : "About me: on this phone. Nowledge Mem is off."], screen: "memory", screenTitle: "Memory")
        }
        if mem.shut {
            return SelfHelpState(part: "memory", title: "Memory", subject: "Nowledge Mem", status: "Not working", tone: "red", why: KeyShut.words("key"), rows: ["Nowledge Mem: its key does not open right now. Chats use About me."], screen: "memory", screenTitle: "Memory")
        }
        switch mem.status {
        case .connected: return SelfHelpState(part: "memory", title: "Memory", subject: "Nowledge Mem", status: "Working", tone: "green", why: "Nowledge Mem is connected.", rows: ["Nowledge Mem: connected."], screen: "memory", screenTitle: "Memory")
        case .refused: return SelfHelpState(part: "memory", title: "Memory", subject: "Nowledge Mem", status: "Needs you", tone: "amber", why: "Mem refused the key. Chats use About me.", rows: ["Nowledge Mem: the key was refused. Chats use About me."], screen: "memory", screenTitle: "Memory")
        case .unreachable: return SelfHelpState(part: "memory", title: "Memory", subject: "Nowledge Mem", status: "Not working", tone: "red", why: (mem.why.isEmpty ? "Cannot reach Mem." : mem.why) + " Using About me.", rows: ["Nowledge Mem: \(mem.why.isEmpty ? "cannot reach it" : "it answers, but not as it should"). Chats use About me."], screen: "memory", screenTitle: "Memory")
        default: return SelfHelpState(part: "memory", title: "Memory", subject: "Nowledge Mem", status: "Not checked", tone: "grey", why: "Nowledge Mem has not been checked yet.", rows: ["Nowledge Mem: not checked."], screen: "memory", screenTitle: "Memory")
        }
    }

    private func selfHelpRuns() -> SelfHelpState {
        let autos = ((try? store.context.fetch(FetchDescriptor<Automation>(sortBy: [SortDescriptor(\.number)]))) ?? [])
        if autos.isEmpty { return SelfHelpState(part: "runs", title: "Runs", subject: "Timetable", status: "Working", tone: "green", why: "No runs are scheduled.", rows: ["No runs are scheduled."], screen: "timetable", screenTitle: "Timetable", cardState: "No runs") }
        var rows: [String] = [], fixes: [FixOpt] = []
        var primary = autos[0], worst = 0, statusWord = "Working", tone = "green", why = "", cardState = ""
        let now = Date.now
        for a in autos {
            let next = a.on ? a.next(after: now).map { Self.shDayClock.string(from: $0) } : nil
            rows.append("\(a.name): \(a.on ? "on" : "off"), \(a.rhythm). Next: \(next ?? "none").")
            if let r = a.last {
                let word = r.end == .fault ? "failed" : r.end == .unsure ? "needs you" : r.end == .open ? (r.asks ? "needs you" : "stopped") : r.end == .missed ? "did not run" : "done"
                let reason = r.end == .unsure ? CutStep.waits : r.end == .open ? (r.asks ? RunCheck.waits : r.text) : r.end == .fault ? "The run reported a fault." : "It finished."
                rows.append("Last: \(shAt(r.at)), \(word). \(reason)")
                let rank = r.end == .fault ? 3 : r.end == .open || r.end == .unsure ? 2 : 0
                if rank > worst { worst = rank; primary = a; tone = r.end == .fault ? "red" : "amber"; statusWord = r.end == .fault ? "Failed" : r.asks || r.end == .unsure ? "Needs you" : "Stopped"; why = reason; cardState = "\(statusWord) \(shAt(r.at))" }
            }
            if !a.on && worst < 2 { worst = 2; primary = a; tone = "amber"; statusWord = "Off"; why = "\(a.name) is off."; cardState = "Off" }
        }
        if worst >= 2 { fixes.append(primary.on ? FixOpt(action: "run_now", target: "\(primary.number)", label: "Run it now", asks: true) : FixOpt(action: "turn_run_on", target: "\(primary.number)", label: "Turn it on", asks: true)) }
        return SelfHelpState(part: "runs", title: "Run · \(primary.name)", subject: primary.name, status: statusWord, tone: tone, why: why, rows: rows, fixes: fixes,
                             screen: "run:\(primary.number)", screenTitle: "the run", cardState: cardState.isEmpty ? statusWord : cardState)
    }

    private func selfHelpPhone() async -> SelfHelpState {
        let ns = await UNUserNotificationCenter.current().notificationSettings()
        let notif = ns.authorizationStatus == .authorized || ns.authorizationStatus == .provisional
        let mic = AVAudioApplication.shared.recordPermission == .granted
        let l = CLLocationManager().authorizationStatus
        let loc = l == .authorizedWhenInUse || l == .authorizedAlways
        let rows = ["Notifications: \(notif ? "allowed" : "not allowed").", "Microphone: \(mic ? "allowed" : "not allowed").", "Location: \(loc ? "allowed" : "not allowed")."]
        if notif && mic && loc { return SelfHelpState(part: "phone", title: "Phone", subject: "Phone", status: "Working", tone: "green", why: "All phone permissions are allowed.", rows: rows, screen: "phone", screenTitle: "phone settings") }
        let missing = !notif ? "Notifications" : !mic ? "Microphone" : "Location"
        return SelfHelpState(part: "phone", title: "Phone", subject: "Phone", status: "Needs you", tone: "amber", why: "\(missing) is blocked in phone settings.", rows: rows, screen: "phone", screenTitle: "phone settings")
    }


    private func selfHelpTools() -> SelfHelpState {
        var rows: [String] = [], fixes: [FixOpt] = []
        var firstOff: String?
        for (name, names) in Self.sahHelpGroups() {
            let tools = (Tools.all + ComputerTools.of("")).filter { names.contains($0.name) }
            if tools.isEmpty { continue }
            let levels = Set(tools.map { settings.level($0) })
            let level = levels.count == 1 ? levels.first!.rawValue : "mixed"
            rows.append("\(name): \(level).")
            if level == "off" { if firstOff == nil { firstOff = name }; fixes.append(FixOpt(action: "allow_again", target: name, label: "Let this ask again", asks: true)) }
        }
        rows.append("Auto mode: \(settings.autoMode ? "on" : "off").")
        if let off = firstOff {
            return SelfHelpState(part: "tools", title: "Tools", subject: "Tools", status: "Working", tone: "amber", why: "\(off) is off.", rows: rows, fixes: fixes, screen: "tools", screenTitle: "What Caboose may do")
        }
        return SelfHelpState(part: "tools", title: "Tools", subject: "Tools", status: "Working", tone: "green", why: "Auto mode is \(settings.autoMode ? "on" : "off").", rows: rows, screen: "tools", screenTitle: "What Caboose may do")
    }

    private nonisolated static func sahHelpGroups() -> [(String, [String])] {
        // Kept in a function so the main actor isolated list is built where it is read.
        [
            ("Search and read the web", ["web_search", "web_fetch", "open_url", "weather", "set_up_from_link"]),
            ("Use web pages", ["browser_open", "browser_read", "browser_click", "browser_type"]),
            ("Read files and calculate", ["document_read", "code_run"]),
            ("About me and past chats", ["memory_save", "memory_search", "chats_search", NotForMeTool.name]),
            ("Look at this phone", ["calendar_read", "contacts_read", "location_read", "trip_follow", "device_info"]),
            ("Do things on this phone", ["calendar_add", "calendar_change", "reminder_add", "alarm_set", "timer_set", "message_draft", "maps_open"]),
            ("Cards, documents and parts", ["ui_show", "document_write", "bill_read", "letter_read", "delegate", ShopTool.name]),
            ("Read mail", [MailTools.search, MailTools.read, MailTools.draft, MailTools.folder]),
            ("Draft, send and watch", [MailTools.send]),
            ("Look at your computer", [ComputerTools.files, ComputerTools.site]),
            ("Do things on your computer", [ComputerTools.job, ComputerTools.sort, ComputerTools.act]),
        ]
    }

    func selfHelpChange(_ a: Arguments, _ raw: JSON, personText: String) async -> SelfHelpResult {
        func out(_ text: String, _ undo: SelfHelpUndo? = nil) -> SelfHelpResult { SelfHelpResult(text: text, undo: undo.map(SelfHelp.encodeUndo)) }
        let action = a.text("action"), target = a.text("target"), value = a.text("value")
        if SelfHelp.forbidden.contains(action) { return out("Error: " + SelfHelp.refusal(action)) }
        if !SelfHelp.fixActions.contains(action) { return out("Error: There is no such fix: \(action.prefix(40)).") }
        switch action {
        case "use_builtin_search":
            let was = settings.search
            settings.searchBy = ""; resetSearchStatus()
            return was == .builtIn ? out("The built-in search was already in use.") : out("Built-in search in use. \(was.label) and its key stay saved.", SelfHelpUndo(action: "use_builtin_search", old: was.rawValue, now: SearchKind.builtIn.rawValue))
        case "check_search":
            let kind = settings.search
            if kind == .builtIn {
                do { _ = try await search("railway turntable"); SelfHelpFaults.clear("search", "builtin"); return out("Checked the built-in search: it answers.") } catch { SelfHelpFaults.record("search", "builtin", "turned_away"); return out("Still not working: the built-in search did not answer.") }
            }
            let login = searchLogin(kind)
            let kagiBearer: (@MainActor @Sendable () -> Bearer?)? = kind == .kagi && login.key.isEmpty ? { @MainActor @Sendable [weak self] in self?.kagi.bearerIfSignedIn() } : nil
            if searchShut(kind) { return out("Still not working: \(KeyShut.words("key for \(kind.label)"))") }
            if kind.needsKey && login.key.isEmpty && !kagi.isSignedIn { return out("Error: \(kind.label) needs its key on the Web search screen.") }
            do {
                let n = try await SearchProvider(kind, url: login.url, key: login.key, kagiBearer: kagiBearer).hits("railway turntable").count
                recordSearch(.ok); SelfHelpFaults.clear("search", kind.rawValue)
                return out("Checked \(kind.label): it answers" + (n == 0 ? " with no results for the test." : "."))
            } catch {
                let f = error as? SearchFault
                recordSearch(f?.refused == true ? .keyRefused : .failed)
                SelfHelpFaults.record("search", kind.rawValue, f?.why ?? "it gave an error")
                return out("Still not working: \(kind.label) said: \(f?.why ?? "it gave an error").")
            }
        case "check_server":
            let sv = settings.server(target) ?? settings.servers.first ?? settings.main
            await refresh(sv)
            let st = status(sv)
            if st.light == .ok { SelfHelpFaults.clear("server", sv.id); return out("Checked \(serverName(sv)): \(st.words).") }
            SelfHelpFaults.record("server", sv.id, st.words)
            return out("Still not working: \(st.words).")
        case "check_service":
            guard let id = UUID(uuidString: target), let c = connections.all.first(where: { $0.id == id }) else { return out("Error: There is no such service.") }
            do { try await connections.tools.list(c, refresh: true); SelfHelpFaults.clear("services", c.id.uuidString); return out("Checked \(c.name): ready, \(connections.tools.lists[c.id]?.count ?? 0) tools.") }
            catch { return out("Still not working: \(c.name) said: \(error.told("it did not answer"))") }
        case "check_mail":
            guard let id = Int(target), let b = mail[id] else { return out("Error: There is no such mailbox.") }
            await mail.check(b)
            if mail[id]?.state == .ready { SelfHelpFaults.clear("mail", "\(id)"); return out("Checked mail: connected.") }
            if case .failed(let k) = mail[id]?.state { SelfHelpFaults.record("mail", "\(id)", "\(k)") }
            return out("Still not working: \(mail[id].map { MailShown($0, mail).line } ?? "the mail connection failed").")
        case "set_model":
            let parts = target.split(separator: ":", maxSplits: 1).map(String.init)
            let jobKey = parts.first ?? target, job = Job(rawValue: jobKey)
            let model = parts.count > 1 && !parts[1].isEmpty ? parts[1] : value
            guard let job else { return out("Error: There is no such job.") }
            let sv = settings.of(job), candidates = options(job, sv).map(\.id)
            if !SelfHelp.modelAllowed(model, candidates: candidates, personText: personText) { return out("Error: " + SelfHelp.refusal("use_model")) }
            let old = settings.pick(job).model
            choose(job, model, on: sv)
            return out("\(job.title) now uses \(model).", SelfHelpUndo(action: "set_model", target: job.rawValue, old: old, now: settings.pick(job).words))
        case "switch_service":
            let parts = target.split(separator: ":", maxSplits: 1).map(String.init)
            guard let id = UUID(uuidString: parts.first ?? ""), let c = connections.all.first(where: { $0.id == id }) else { return out("Error: There is no such service.") }
            let on = parts.count > 1 ? parts[1] != "off" : true
            let old = c.on ? "on" : "off"
            connections.turn(c, on: on)
            return out("\(c.name) is \(on ? "on" : "off").", SelfHelpUndo(action: "switch_service", target: c.id.uuidString, old: old, now: on ? "on" : "off"))
        case "switch_mail":
            let parts = target.split(separator: ":", maxSplits: 1).map(String.init)
            guard let id = Int(parts.first ?? ""), let box = mail[id] else { return out("Error: There is no such mailbox.") }
            let on = parts.count > 1 ? parts[1] != "off" : true
            let old = "\(box.read ? 1 : 0)\(box.send ? 1 : 0)"
            mail.change(id) { $0.read = on; if !on { $0.send = false } }
            return out("Mail is \(on ? "on" : "off").", SelfHelpUndo(action: "switch_mail", target: "\(id)", old: old, now: mail[id].map { "\($0.read ? 1 : 0)\($0.send ? 1 : 0)" }))
        case "allow_again":
            let names: [String]
            if let group = Self.sahHelpGroups().first(where: { $0.0 == target }) { names = group.1 } else { names = [target] }
            let tools = (Tools.all + ComputerTools.all).filter { names.contains($0.name) }
            guard !tools.isEmpty else { return out("Error: There is no such tool or group.") }
            if tools.contains(where: { settings.level($0) != .off }) { return out("Error: Only a tool that is off can be set to ask again.") }
            for t in tools { settings.levels[t.name] = .ask }
            return out("\(target) asks again.", SelfHelpUndo(action: "allow_again", target: target))
        case "turn_run_on":
            guard let number = Int(target), let a = timetable(number) else { return out("Error: There is no such run.") }
            if a.on { return out("It is already on.") }
            Router.timetable?.turn(a, on: true)
            return out("\(a.name) is on.", SelfHelpUndo(action: "turn_run_on", target: "\(a.number)"))
        case "run_now":
            guard let number = Int(target), let a = timetable(number) else { return out("Error: There is no such run.") }
            Router.timetable?.start(a, .person)
            return out("Started \(a.name) now.")
        case "download_ear":
            ear.load(mobile: false)
            return out("The download of \(megabytes(ear.bytes)) for listening started.")
        default: return out("Error: That fix is not allowed.")
        }
    }

    /// Takes back one app_change. Returns what changed back in a sentence, or nil when it can no longer be done, also when it was changed since.
    func selfHelpUndo(_ u: SelfHelpUndo) -> String? {
        if let said = NotForMeTool.undo(u, store.context) { return said }
        switch u.action {
        case "use_builtin_search":
            // Every version of this change ends with the built-in search.
            guard settings.search == .builtIn || settings.search.rawValue == u.old else { return nil }
            settings.searchBy = u.old; resetSearchStatus()
            return "\((SearchKind(rawValue: u.old) ?? .builtIn).label) is in use again."
        case "set_model":
            guard let job = Job(rawValue: u.target), case let at = settings.pick(job), !u.over(at.words, before: JobPick(server: at.server, model: u.old).words) else { return nil }
            choose(job, u.old, on: settings.of(job))
            return "\(job.title) uses \(u.old.isEmpty ? "its usual model" : u.old) again."
        case "switch_service":
            guard let id = UUID(uuidString: u.target), let c = connections.all.first(where: { $0.id == id }), !u.over(c.on ? "on" : "off") else { return nil }
            let on = u.old == "on"
            connections.turn(c, on: on)
            return "\(c.name) is back \(on ? "on" : "off")."
        case "switch_mail":
            guard let id = Int(u.target), let box = mail[id], !u.over("\(box.read ? 1 : 0)\(box.send ? 1 : 0)") else { return nil }
            let read = u.old.hasPrefix("1"), send = u.old.count > 1 && u.old.dropFirst().hasPrefix("1")
            mail.change(id) { $0.read = read; $0.send = send }
            return "Mail is back \(read ? "on" : "off")."
        case "allow_again":
            let names: [String]
            if let group = Self.sahHelpGroups().first(where: { $0.0 == u.target }) { names = group.1 } else { names = [u.target] }
            let tools = (Tools.all + ComputerTools.all).filter { names.contains($0.name) }
            guard !tools.isEmpty, tools.allSatisfy({ settings.level($0) != .auto }) else { return nil }
            for t in tools { settings.levels[t.name] = .off }
            return "\(u.target) is off again."
        case "turn_run_on":
            guard let number = Int(u.target), let a = timetable(number) else { return nil }
            Router.timetable?.turn(a, on: false)
            return "\(a.name) is off again."
        default: return nil
        }
    }

    private func timetable(_ number: Int) -> Automation? {
        (try? store.context.fetch(FetchDescriptor<Automation>(predicate: #Predicate { $0.number == number })))?.first
    }
}
