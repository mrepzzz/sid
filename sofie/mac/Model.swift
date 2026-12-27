import CryptoKit
import Foundation

/// A message for the child's phone. The same format as Message.kt in mobile/android/sofie.
struct Message: Codable, Equatable {
    var title: String
    var text: String
    /// Whether the child can close it, or it stays until the parent takes it down.
    var closable = false
    var minutes = 60
    var sound = true
    var asleep = false

    static let ready: [Message] = [
        Message(title: "Time for bed", text: "Enough with cellphones.", minutes: 720, asleep: true),
        Message(title: "Time to eat", text: "Put the phone down and come to the table.", minutes: 30),
        Message(title: "Homework first", text: "The phone can wait.", minutes: 60),
        Message(title: "Call me", text: "Please call me when you see this.", closable: true, minutes: 240),
    ]

    func json(seq: Int64, act: String) -> Data {
        let o: [String: Any] = [
            "v": 1, "seq": seq, "act": act, "title": title, "text": text,
            "closable": closable, "minutes": minutes, "sound": sound, "asleep": asleep,
        ]
        return try! JSONSerialization.data(withJSONObject: o)
    }
}

/// What the phone last said.
struct Report: Codable, Equatable {
    var device: String
    var seq: Int64
    var state: String
    var overlay: Bool
    var protected: String
    var at: Int64
}

struct Phone: Codable, Identifiable, Equatable {
    var id = UUID()
    var name: String
    var relay: String
    var key: Data
    var lastSeq: Int64 = 0
    var last: Message?
    var report: Report?
    var removing = false

    var link: RemoteLink { RemoteLink(relay: relay, key: key) }
    var connectedOnce: Bool { report != nil }

    /// Whether the last message is still on the phone, or still on its way there.
    var isUp: Bool {
        guard last != nil else { return false }
        guard let r = report, r.seq >= lastSeq else { return true }
        return ["showing", "waiting", "notification", "call"].contains(r.state)
    }

    /// What became of the last message, in words.
    var news: String? {
        if removing { return "Removing. This finishes when the phone is online." }
        guard lastSeq > 0 else { return nil }
        guard let r = report, r.seq >= lastSeq else {
            return last == nil ? "Taking it down. The phone hasn't answered yet." : "Sent. The phone hasn't answered yet; the message shows when it's online."
        }
        switch r.state {
        case "showing": return "On \(name)'s screen now."
        case "waiting": return "Arrived. It shows when the phone's screen is turned on."
        case "notification": return "Shown as a small notification only, because Sofie isn't allowed to cover the screen."
        case "call": return "Set aside during a call. It comes back after."
        case "closed": return "\(name) read it and pressed OK."
        case "cleared": return "Taken down."
        case "ended": return "Its time ended, so it went away."
        case "missed": return "The phone came online too late, so it wasn't shown."
        default: return nil
        }
    }
}

struct Saved: Codable {
    var phones: [Phone] = []
    var mine: [Message] = []
    var relay = ""
}

enum Relay {
    /// Why an address can't be used, or nil. A relay on this Mac is for tests.
    static func problem(_ relay: String) -> String? {
        relay.hasPrefix("http://localhost:") ? nil : RemoteLink.problem(relay)
    }
}

@MainActor
final class Model: ObservableObject {
    @Published private(set) var saved = Saved()
    @Published private(set) var lines: [UUID: LineState] = [:]
    @Published var chosen: UUID?
    @Published var draft = Message.ready[0]
    @Published var problem: String?
    @Published private(set) var sending = false

    private var open: [UUID: Line] = [:]
    private let file: URL

    init() {
        let dir = ProcessInfo.processInfo.environment["SOFIE_DIR"].map { URL(fileURLWithPath: $0) }
            ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Sofie")
        file = dir.appendingPathComponent("phones.json")
        if let data = try? Data(contentsOf: file) {
            if let s = try? JSONDecoder().decode(Saved.self, from: data) {
                saved = s
            } else {
                // Keep what can't be read, since it holds the phones' keys.
                try? FileManager.default.moveItem(at: file, to: dir.appendingPathComponent("phones-unreadable-\(Int(Date().timeIntervalSince1970)).json"))
                problem = "Sofie couldn't read its list of phones. The old file was kept in \(dir.path)."
            }
        }
        chosen = saved.phones.first?.id
        saved.phones.forEach(connect)
    }

    var phone: Phone? { saved.phones.first { $0.id == chosen } }
    var messages: [Message] { Message.ready + saved.mine }

    // MARK: Phones

    func add(name: String, relay: String) -> Phone {
        let p = Phone(name: name, relay: RemoteLink.clean(relay), key: SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
        saved.phones.append(p)
        saved.relay = p.relay
        chosen = p.id
        save()
        connect(p)
        return p
    }

    /// Asks the phone to let go first; it's taken off the list when it answers.
    func remove(_ id: UUID) async {
        guard let p = saved.phones.first(where: { $0.id == id }) else { return }
        if !p.connectedOnce { forget(id); return }
        if await put(id, act: "remove", message: Message(title: "", text: "")) {
            change(id) { $0.removing = true; $0.last = nil }
        }
    }

    func forget(_ id: UUID) {
        open.removeValue(forKey: id)?.close()
        lines[id] = nil
        saved.phones.removeAll { $0.id == id }
        if chosen == id { chosen = saved.phones.first?.id }
        save()
    }

    // MARK: Messages

    func send(_ m: Message) async {
        guard let id = chosen else { return }
        if await put(id, act: "show", message: m) { change(id) { $0.last = m } }
    }

    func takeDown() async {
        guard let id = chosen else { return }
        if await put(id, act: "clear", message: Message(title: "", text: "")) { change(id) { $0.last = nil } }
    }

    func keep(_ m: Message) {
        guard !messages.contains(m) else { return }
        saved.mine.append(m)
        save()
    }

    func drop(_ m: Message) {
        saved.mine.removeAll { $0 == m }
        save()
    }

    private func put(_ id: UUID, act: String, message: Message) async -> Bool {
        guard !sending, let p = saved.phones.first(where: { $0.id == id }) else { return false }
        sending = true
        defer { sending = false }
        problem = nil
        // Saved before it's sent, so a number is never used twice.
        let seq = max(p.lastSeq + 1, Int64(Date().timeIntervalSince1970 * 1000))
        guard let url = p.link.url("message"), let sealed = p.link.seal("message", message.json(seq: seq, act: act)) else {
            problem = "The relay's address isn't right. Remove the phone and add it again."
            return false
        }
        var r = URLRequest(url: url, timeoutInterval: 15)
        r.httpMethod = "PUT"
        r.setValue("text/plain", forHTTPHeaderField: "content-type")
        r.httpBody = Data(sealed.utf8)
        do {
            let (_, answer) = try await URLSession.shared.data(for: r)
            let code = (answer as? HTTPURLResponse)?.statusCode ?? 0
            guard 200..<300 ~= code else {
                problem = code == 400 || code == 404 ? "This relay doesn't know Sofie yet. Deploy the newest relay, then send again." : "The relay refused (error \(code)). Try again."
                return false
            }
            change(id) { $0.lastSeq = seq }
            return true
        } catch {
            problem = "Not sent: this Mac can't reach the relay. Check the internet connection, then send again."
            return false
        }
    }

    // MARK: The line

    private func connect(_ p: Phone) {
        let id = p.id
        lines[id] = LineState()
        open[id] = Line(link: p.link, onState: { [weak self] s in self?.lines[id] = s }, onReport: { [weak self] r in self?.took(r, id) })
    }

    private func took(_ r: Report, _ id: UUID) {
        if r.state == "removed", saved.phones.first(where: { $0.id == id })?.removing == true {
            forget(id)
        } else {
            change(id) { $0.report = r }
        }
    }

    private func change(_ id: UUID, _ edit: (inout Phone) -> Void) {
        guard let i = saved.phones.firstIndex(where: { $0.id == id }) else { return }
        edit(&saved.phones[i])
        save()
    }

    /// Only this Mac account may read the file: a phone's key is in it.
    private func save() {
        let dir = file.deletingLastPathComponent()
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            try JSONEncoder().encode(saved).write(to: file, options: .atomic)
            try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
        } catch {
            problem = "Sofie couldn't save: \(error.localizedDescription)"
        }
    }
}

struct LineState: Equatable {
    /// This Mac is connected to the relay.
    var relay = false
    /// The phone is connected to the relay.
    var phone = false
}

/// Listens to the relay for one phone's reports, and reconnects by itself.
@MainActor
final class Line {
    private let link: RemoteLink
    private let onState: (LineState) -> Void
    private let onReport: (Report) -> Void
    private var state = LineState() { didSet { if state != oldValue { onState(state) } } }
    private var job: Task<Void, Never>?
    private var socket: URLSessionWebSocketTask?

    init(link: RemoteLink, onState: @escaping (LineState) -> Void, onReport: @escaping (Report) -> Void) {
        self.link = link
        self.onState = onState
        self.onReport = onReport
        job = Task { [weak self] in
            var wait = 2.0
            while !Task.isCancelled {
                if await self?.listen() == true { wait = 2 }
                self?.state = LineState()
                try? await Task.sleep(nanoseconds: UInt64(wait * 1e9))
                wait = min(wait * 2, 60)
            }
        }
    }

    func close() {
        job?.cancel()
        socket?.cancel(with: .normalClosure, reason: nil)
    }

    /// Returns when the line breaks; true if it had worked.
    private func listen() async -> Bool {
        // https becomes wss: Apple's WebSocket takes no other address.
        guard let web = link.url("live/mac")?.absoluteString, let url = URL(string: "ws" + web.dropFirst(4)) else { return false }
        let ws = URLSession.shared.webSocketTask(with: url)
        socket = ws
        ws.resume()
        // A line that died quietly (sleep, another network) is noticed here.
        let pings = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 25_000_000_000)
                if Task.isCancelled { return }
                let ok = await Self.answers(ws)
                if !ok { ws.cancel(with: .goingAway, reason: nil); return }
            }
        }
        defer { pings.cancel() }
        var worked = false
        do {
            while true {
                guard case .string(let text) = try await ws.receive() else { continue }
                worked = true
                state.relay = true
                take(text)
            }
        } catch {
            ws.cancel(with: .goingAway, reason: nil)
            return worked
        }
    }

    private static func answers(_ ws: URLSessionWebSocketTask) async -> Bool {
        await withCheckedContinuation { done in
            let once = Once(done)
            ws.sendPing { once.finish($0 == nil) }
            DispatchQueue.global().asyncAfter(deadline: .now() + 10) { once.finish(false) }
        }
    }

    private func take(_ text: String) {
        guard let o = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else { return }
        switch o["kind"] as? String {
        case "phone": state.phone = o["on"] as? Bool ?? false
        case "report":
            guard let body = o["body"] as? String, let plain = link.open("report", body),
                  let r = try? JSONDecoder().decode(Report.self, from: plain) else { return }
            onReport(r)
        default: break
        }
    }
}

/// A ping's answer or its timeout, whichever comes first.
private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private var done: CheckedContinuation<Bool, Never>?
    init(_ done: CheckedContinuation<Bool, Never>) { self.done = done }
    func finish(_ ok: Bool) {
        lock.lock()
        let d = done
        done = nil
        lock.unlock()
        d?.resume(returning: ok)
    }
}
