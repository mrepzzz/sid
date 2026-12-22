import BackgroundTasks
import FamilyControls
import Security
import SwiftUI

@main
struct SIDChildApp: App {
    @StateObject private var model = ChildModel()
    @Environment(\.scenePhase) private var phase

    init() {
        // Now and then iOS wakes SID in the background to check for rules from the computer.
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Sync.task, using: nil) { task in
            let work = Task {
                await Sync.run()
                task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { work.cancel() }
            SIDChildApp.scheduleSync()
        }
    }

    static func scheduleSync() {
        guard Sync.link != nil else { return }
        let r = BGAppRefreshTaskRequest(identifier: Sync.task)
        r.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(r)
    }

    var body: some Scene {
        WindowGroup {
            ChildRoot()
                .environmentObject(model)
                .onChange(of: phase) { p in
                    if p == .active { model.refresh(); model.sync() } else if p == .background { model.lock(); SIDChildApp.scheduleSync() }
                }
        }
    }
}

/// The parent key on this iPhone, in the Keychain. It never leaves the phone.
enum ChildKey {
    private static let service = "com.sidcon.sid.child.key"

    static func load() -> Data? {
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecReturnData as String: true,
        ]
        var out: CFTypeRef?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }

    static func save(_ secret: Data) {
        delete()
        let q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: secret,
        ]
        SecItemAdd(q as CFDictionary, nil)
    }

    static func delete() {
        SecItemDelete([kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service] as CFDictionary)
    }
}

@MainActor
final class ChildModel: ObservableObject {
    @Published var authorized = false
    @Published var paired = false
    @Published var unlocked = false
    @Published var config = ChildConfig()
    @Published var authProblem: String?
    @Published var pairing: Data?
    @Published var remote: String?
    @Published var remoteProblem: String?
    @Published var remoteSent: Date?
    private var syncTimer: Timer?
    private var unlockedUntil = Date.distantPast
    private let sessionLength: TimeInterval = 5 * 60

    init() { refresh() }

    func refresh() {
        authorized = AuthorizationCenter.shared.authorizationStatus == .approved
        paired = ChildKey.load() != nil
        config = Shared.load()
        if Date() > unlockedUntil { unlocked = false }
        if authorized && !paired && pairing == nil {
            var bytes = [UInt8](repeating: 0, count: 20)
            _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
            pairing = Data(bytes)
        }
        if authorized && paired { Enforce.apply(config) }
        remote = unlocked ? Sync.link?.text : nil
        remoteProblem = Sync.problem
        remoteSent = Sync.lastSent
        if syncTimer == nil {
            syncTimer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.sync() }
            }
        }
    }

    /// Checks the relay for rules from the computer and reports back.
    func sync() {
        guard authorized, paired, Sync.link != nil else { return }
        Task {
            await Sync.run()
            refresh()
        }
    }

    /// Turns on remote control with a new key. The old link stops working.
    func makeRemote(relay: String) -> String? {
        if let p = RemoteLink.problem(relay) { return p }
        guard Date() < unlockedUntil else { lock(); return "Unlock SID again first." }
        unlockedUntil = Date().addingTimeInterval(sessionLength)
        let link = RemoteLink.make(relay: relay)
        Sync.relay = link.relay
        Sync.link = link
        Sync.problem = nil
        refresh()
        sync()
        return nil
    }

    func stopRemote() {
        guard Date() < unlockedUntil else { lock(); return }
        Sync.link = nil
        Sync.problem = nil
        refresh()
    }

    func keepOpen() -> Bool {
        guard Date() < unlockedUntil else { lock(); return false }
        unlockedUntil = Date().addingTimeInterval(sessionLength)
        return true
    }

    /// Screen Time asks for the parent's Apple ID, so only a parent in Family Sharing can allow it.
    func authorize() {
        authProblem = nil
        Task {
            do {
                try await AuthorizationCenter.shared.requestAuthorization(for: .child)
            } catch {
                authProblem = "Screen Time wasn't allowed. This iPhone needs to belong to a child in your Family Sharing group, and a parent has to approve. (\(error.localizedDescription))"
            }
            refresh()
        }
    }

    private var gate: Gate {
        get { (UserDefaults.standard.data(forKey: "gate")).flatMap { try? JSONDecoder().decode(Gate.self, from: $0) } ?? Gate() }
        set { UserDefaults.standard.set(try? JSONEncoder().encode(newValue), forKey: "gate") }
    }

    private func check(_ code: String) -> String? {
        guard let secret = ChildKey.load() else { return "SID isn't set up yet." }
        var g = gate
        let r = g.attempt(secret, code, at: Int64(Date().timeIntervalSince1970))
        gate = g
        switch r {
        case .ok: return nil
        case .wrong: return "That key is wrong or already used. Enter the one showing in SID Parent now."
        case .wait(let s): return "Too many wrong keys. Try again in \((s + 59) / 60) min."
        }
    }

    func unlock(_ code: String) -> String? {
        if let problem = check(code) { return problem }
        unlockedUntil = Date().addingTimeInterval(sessionLength)
        unlocked = true
        remote = Sync.link?.text
        return nil
    }

    func pair(_ code: String) -> String? {
        guard let secret = pairing else { return nil }
        var g = Gate()
        guard g.attempt(secret, code, at: Int64(Date().timeIntervalSince1970)) == .ok else {
            return "That key doesn't match. Scan the QR code again, then type the key SID Parent shows."
        }
        ChildKey.save(secret)
        gate = g
        pairing = nil
        unlockedUntil = Date().addingTimeInterval(sessionLength)
        unlocked = true
        refresh()
        return nil
    }

    /// False when the parent's 5 minutes are over; the change is not made.
    func change(_ edit: (inout ChildConfig) -> Void) -> Bool {
        guard Date() < unlockedUntil else { lock(); return false }
        unlockedUntil = Date().addingTimeInterval(sessionLength)
        var c = config
        edit(&c)
        Shared.save(c)
        config = c
        Enforce.apply(c)
        sync()
        return true
    }

    func lock() {
        unlockedUntil = .distantPast
        unlocked = false
        remote = nil
    }

    /// Needs a new key even while unlocked.
    func remove(_ code: String) -> String? {
        if let problem = check(code) { return problem }
        Enforce.release()
        ChildKey.delete()
        Sync.link = nil
        UserDefaults.standard.removeObject(forKey: "gate")
        AuthorizationCenter.shared.revokeAuthorization { _ in }
        lock()
        refresh()
        return nil
    }
}
