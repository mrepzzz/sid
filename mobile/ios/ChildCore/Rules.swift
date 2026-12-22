import DeviceActivity
import FamilyControls
import Foundation
import ManagedSettings

/// A daily time limit for a set of apps, websites or categories.
struct Limit: Codable, Identifiable {
    var id = UUID()
    var selection: FamilyActivitySelection
    var minutes: Int

    var activity: DeviceActivityName { DeviceActivityName("limit.\(id.uuidString)") }
}

/// Bedtime: every app but the ones iOS always allows (calls, for one) closes. Minutes after midnight.
struct Bedtime: Codable, Equatable {
    var on = false
    var from = 21 * 60
    var until = 6 * 60
}

struct ChildConfig: Codable {
    var blocked = FamilyActivitySelection()
    var limits: [Limit] = []
    var bedtime = Bedtime()
    var blockInstalls = false
}

enum Rules {
    static let maxLimits = 15

    static func inBedtime(_ b: Bedtime, minuteOfDay m: Int) -> Bool {
        guard b.on, b.from != b.until else { return false }
        return b.from < b.until ? (m >= b.from && m < b.until) : (m >= b.from || m < b.until)
    }

    static func clock(_ minutes: Int) -> String {
        let h = minutes / 60, m = minutes % 60
        return String(format: "%d:%02d %@", h % 12 == 0 ? 12 : h % 12, m, h < 12 ? "AM" : "PM")
    }

    static func duration(_ minutes: Int) -> String {
        if minutes < 60 { return "\(minutes) min" }
        if minutes % 60 == 0 { return "\(minutes / 60) hr" }
        return "\(minutes / 60) hr \(minutes % 60) min"
    }

    /// How much screen time a limit allows, the way DeviceActivity wants it.
    static func threshold(_ minutes: Int) -> DateComponents {
        DateComponents(hour: minutes / 60, minute: minutes % 60)
    }

    static func time(_ minutes: Int) -> DateComponents {
        DateComponents(hour: minutes / 60, minute: minutes % 60)
    }

    static func count(_ s: FamilyActivitySelection) -> Int {
        s.applicationTokens.count + s.categoryTokens.count + s.webDomainTokens.count
    }
}

/// Where SID keeps its rules, shared with its Screen Time extensions.
enum Shared {
    static let group = "group.com.sidcon.sid.child"
    static var defaults: UserDefaults { UserDefaults(suiteName: group) ?? .standard }

    static func load() -> ChildConfig {
        guard let data = defaults.data(forKey: "config"), let c = try? JSONDecoder().decode(ChildConfig.self, from: data) else { return ChildConfig() }
        return c
    }

    static func save(_ c: ChildConfig) {
        if let data = try? JSONEncoder().encode(c) { defaults.set(data, forKey: "config") }
    }

    /// Set while bedtime is on, so the shield can say so.
    static var bedtimeNow: Bool {
        get { defaults.bool(forKey: "bedtimeNow") }
        set { defaults.set(newValue, forKey: "bedtimeNow") }
    }
}

/// Hands SID's rules to Screen Time, which enforces them even when SID isn't running.
enum Enforce {
    static let base = ManagedSettingsStore()
    static let bedtimeStore = ManagedSettingsStore(named: .init("bedtime"))
    static let bedtimeActivity = DeviceActivityName("bedtime")

    static func store(for activity: DeviceActivityName) -> ManagedSettingsStore {
        ManagedSettingsStore(named: .init(activity.rawValue))
    }

    static func apply(_ c: ChildConfig, now: Date = Date()) {
        let b = c.blocked
        base.shield.applications = b.applicationTokens.isEmpty ? nil : b.applicationTokens
        base.shield.applicationCategories = b.categoryTokens.isEmpty ? nil : .specific(b.categoryTokens)
        base.shield.webDomains = b.webDomainTokens.isEmpty ? nil : b.webDomainTokens
        base.shield.webDomainCategories = b.categoryTokens.isEmpty ? nil : .specific(b.categoryTokens)
        // SID can't be deleted, and the clock can't be moved to get more time.
        base.application.denyAppRemoval = true
        base.dateAndTime.requireAutomaticDateAndTime = true
        base.application.denyAppInstallation = c.blockInstalls ? true : nil

        let center = DeviceActivityCenter()
        center.stopMonitoring()
        let kept = Set(c.limits.map(\.activity.rawValue))
        for old in Shared.defaults.stringArray(forKey: "limitNames") ?? [] where !kept.contains(old) {
            store(for: DeviceActivityName(old)).clearAllSettings()
        }
        Shared.defaults.set(Array(kept), forKey: "limitNames")

        let allDay = DeviceActivitySchedule(intervalStart: DateComponents(hour: 0, minute: 0), intervalEnd: DateComponents(hour: 23, minute: 59), repeats: true)
        for l in c.limits.prefix(Rules.maxLimits) {
            let event = DeviceActivityEvent(
                applications: l.selection.applicationTokens,
                categories: l.selection.categoryTokens,
                webDomains: l.selection.webDomainTokens,
                threshold: Rules.threshold(l.minutes)
            )
            try? center.startMonitoring(l.activity, during: allDay, events: [DeviceActivityEvent.Name(l.activity.rawValue): event])
        }

        let minute = Calendar.current.component(.hour, from: now) * 60 + Calendar.current.component(.minute, from: now)
        setBedtime(Rules.inBedtime(c.bedtime, minuteOfDay: minute))
        if c.bedtime.on {
            let s = DeviceActivitySchedule(intervalStart: Rules.time(c.bedtime.from), intervalEnd: Rules.time(c.bedtime.until), repeats: true)
            try? center.startMonitoring(bedtimeActivity, during: s)
        }
    }

    static func setBedtime(_ on: Bool) {
        Shared.bedtimeNow = on
        if on {
            bedtimeStore.shield.applicationCategories = .all()
            bedtimeStore.shield.webDomainCategories = .all()
        } else {
            bedtimeStore.clearAllSettings()
        }
    }

    /// A limit's time is up: close its apps until midnight.
    static func timeUp(_ activity: DeviceActivityName) {
        guard let l = Shared.load().limits.first(where: { $0.activity == activity }) else { return }
        let s = store(for: activity)
        s.shield.applications = l.selection.applicationTokens.isEmpty ? nil : l.selection.applicationTokens
        s.shield.applicationCategories = l.selection.categoryTokens.isEmpty ? nil : .specific(l.selection.categoryTokens)
        s.shield.webDomains = l.selection.webDomainTokens.isEmpty ? nil : l.selection.webDomainTokens
    }

    /// Everything SID set is undone, so the parent can delete SID.
    static func release() {
        DeviceActivityCenter().stopMonitoring()
        for name in Shared.defaults.stringArray(forKey: "limitNames") ?? [] { store(for: DeviceActivityName(name)).clearAllSettings() }
        bedtimeStore.clearAllSettings()
        base.clearAllSettings()
        Shared.defaults.removeObject(forKey: "config")
        Shared.defaults.removeObject(forKey: "limitNames")
        Shared.bedtimeNow = false
    }
}
