import LocalAuthentication
import SwiftUI

@main
struct SIDParentApp: App {
    @StateObject private var model = Model()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .onChange(of: phase) { model.phaseChanged($0) }
        }
    }
}

/// Shows the keys only after Face ID, Touch ID or the passcode, hides them
/// in the app switcher, and locks again when the app leaves the screen.
@MainActor
final class Model: ObservableObject {
    @Published var unlocked = false
    @Published var noLock = false
    @Published var covered = false
    @Published var computers: [Computer] = []
    @Published var justAdded = false
    private var prompting = false

    /// Test builds started with -screenshots show the locked screen instead of asking for the passcode.
    #if DEBUG
    static let screenshots = ProcessInfo.processInfo.arguments.contains("-screenshots")
    #else
    static let screenshots = false
    #endif

    func phaseChanged(_ phase: ScenePhase) {
        switch phase {
        case .active:
            covered = false
            if !unlocked && !Self.screenshots { unlock() }
        case .inactive:
            covered = true
        case .background:
            if !prompting { lock() }
        @unknown default:
            break
        }
    }

    func lock() {
        unlocked = false
        computers = []
        justAdded = false
    }

    func unlock() {
        guard !prompting else { return }
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
            noLock = true
            return
        }
        noLock = false
        prompting = true
        context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Only you can see your children's keys.") { ok, _ in
            Task { @MainActor in
                self.prompting = false
                if ok {
                    self.computers = Vault.load()
                    self.unlocked = true
                }
            }
        }
    }

    /// False if the Keychain refused it, which happens without a passcode.
    func add(name: String, secret: Data) -> Bool {
        guard Vault.add(name: name, secret: secret) else { return false }
        computers = Vault.load()
        justAdded = true
        return true
    }

    func remove(_ c: Computer) {
        Vault.remove(c)
        computers = Vault.load()
        justAdded = false
    }
}
