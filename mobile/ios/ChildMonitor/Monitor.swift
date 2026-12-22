import DeviceActivity
import ManagedSettings

/// Screen Time runs this even when SID isn't open: at midnight, when a
/// limit's time is up, and when bedtime starts and ends.
final class Monitor: DeviceActivityMonitor {
    override func intervalDidStart(for activity: DeviceActivityName) {
        super.intervalDidStart(for: activity)
        if activity == Enforce.bedtimeActivity {
            Enforce.setBedtime(true)
        } else {
            // A new day: the limit's apps open again.
            Enforce.store(for: activity).clearAllSettings()
        }
    }

    override func intervalDidEnd(for activity: DeviceActivityName) {
        super.intervalDidEnd(for: activity)
        if activity == Enforce.bedtimeActivity { Enforce.setBedtime(false) }
    }

    override func eventDidReachThreshold(_ event: DeviceActivityEvent.Name, activity: DeviceActivityName) {
        super.eventDidReachThreshold(event, activity: activity)
        Enforce.timeUp(activity)
    }
}
