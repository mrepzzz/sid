import ManagedSettings
import ManagedSettingsUI
import UIKit

/// What a closed app shows: Sid, and that the child needs their parent's approval.
final class Shield: ShieldConfigurationDataSource {
    override func configuration(shielding application: Application) -> ShieldConfiguration {
        make(application.localizedDisplayName)
    }

    override func configuration(shielding application: Application, in category: ActivityCategory) -> ShieldConfiguration {
        make(application.localizedDisplayName)
    }

    override func configuration(shielding webDomain: WebDomain) -> ShieldConfiguration {
        make(webDomain.domain)
    }

    override func configuration(shielding webDomain: WebDomain, in category: ActivityCategory) -> ShieldConfiguration {
        make(webDomain.domain)
    }

    private func make(_ name: String?) -> ShieldConfiguration {
        let ink = UIColor(red: 0x0B / 255, green: 0x0F / 255, blue: 0x14 / 255, alpha: 1)
        let lime = UIColor(red: 0xD4 / 255, green: 0xF5 / 255, blue: 0x3C / 255, alpha: 1)
        let paper = UIColor(red: 0xEC / 255, green: 0xEF / 255, blue: 0xFF / 255, alpha: 1)
        let muted = UIColor(red: 0x4A / 255, green: 0x51 / 255, blue: 0x70 / 255, alpha: 1)
        let title = Shared.bedtimeNow ? "It's bedtime" : "\(name ?? "This app") is closed"
        return ShieldConfiguration(
            backgroundBlurStyle: .systemUltraThinMaterialLight,
            backgroundColor: paper,
            icon: UIImage(named: "Sid"),
            title: .init(text: title, color: ink),
            subtitle: .init(text: "You need your parent's approval to use it.", color: muted),
            primaryButtonLabel: .init(text: "OK", color: ink),
            primaryButtonBackgroundColor: lime
        )
    }
}
