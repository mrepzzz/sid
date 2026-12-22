import CoreImage.CIFilterBuiltins
import FamilyControls
import SwiftUI

struct ChildRoot: View {
    @EnvironmentObject var model: ChildModel
    private var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "" }

    var body: some View {
        ZStack {
            Color.paper.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Logo(subtitle: "Parental Control for iPhone").padding(.bottom, 28)
                    if !model.authorized {
                        SetupView()
                    } else if !model.paired {
                        PairView()
                    } else if model.unlocked {
                        ParentView()
                    } else {
                        KidView()
                    }
                    Text("Version \(version)\nDeveloped by 2GS Development")
                        .style(SidFont.small).padding(.top, 48)
                }
                .padding(.horizontal, 20).padding(.vertical, 24)
                .frame(maxWidth: 560, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
        }
    }
}

private struct Heading: View {
    let text: String
    var body: some View { Text(text).style(SidFont.display, .ink, tracking: -1) }
}

private struct Para: View {
    let text: String
    var color: Color = .muted
    var body: some View { Text(text).style(SidFont.body, color) }
}

struct SetupView: View {
    @EnvironmentObject var model: ChildModel
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Heading(text: "Set up SID with Screen Time")
            Para(text: "SID uses Screen Time, so your child can't turn it off or delete it. This iPhone must belong to a child in your Family Sharing group. You'll be asked for your Apple ID password.")
            LimeButton(title: "Set up Screen Time", action: model.authorize)
            if let p = model.authProblem { Para(text: p, color: .dot) }
        }
    }
}

struct PairView: View {
    @EnvironmentObject var model: ChildModel
    @State private var code = ""
    @State private var problem: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Heading(text: "Pair your phone")
            Para(text: "In SID Parent on your own phone, choose Add a computer and scan this code. Only you should see it.")
            if let secret = model.pairing, let image = qr(PairingLink.make(secret, device: "iPhone")) {
                Image(uiImage: image).interpolation(.none).resizable().frame(width: 232, height: 232)
                    .padding(16).background(RoundedRectangle(cornerRadius: 28, style: .continuous).fill(Color.white))
                    .frame(maxWidth: .infinity)
                    .accessibilityLabel("Pairing QR code")
                Text(Base32.encode(secret).chunked(4)).style(SidFont.code).multilineTextAlignment(.center).frame(maxWidth: .infinity).textSelection(.enabled)
            }
            KeyField(code: $code, label: "Key from SID Parent")
            LimeButton(title: "Pair") { problem = model.pair(code); code = "" }
            if let problem { Para(text: problem, color: .dot) }
        }
    }
}

struct KidView: View {
    @EnvironmentObject var model: ChildModel
    @State private var asking = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if Shared.bedtimeNow {
                Heading(text: "It's bedtime")
                Para(text: "Apps open again at \(Rules.clock(model.config.bedtime.until)). You need your parent's approval to use them now.")
                    .padding(.bottom, 16)
            }
            Rules_(config: model.config)
            LimeButton(title: "Unlock to change") { asking = true }.padding(.top, 16)
        }
        .sheet(isPresented: $asking) {
            KeySheet(message: "Enter the key from SID Parent", action: "Unlock") { model.unlock($0) }
        }
    }
}

private struct Item: Identifiable {
    let id: String
    let color: Color
    let name: String
    let status: String
    var onTap: (() -> Void)?
}

/// The rules as a stack of pills, the same for the child and the parent.
private struct Rules_: View {
    let config: ChildConfig
    var onBedtime: (() -> Void)?

    private var items: [Item] {
        var out: [Item] = []
        if Rules.count(config.blocked) > 0 {
            let n = Rules.count(config.blocked)
            out.append(Item(id: "blocked", color: .ink, name: "Blocked", status: n == 1 ? "1 app or site" : "\(n) apps and sites"))
        }
        for l in config.limits {
            let n = Rules.count(l.selection)
            out.append(Item(id: l.id.uuidString, color: .royal, name: n == 1 ? "1 app" : "\(n) apps", status: "\(Rules.duration(l.minutes)) a day"))
        }
        let b = config.bedtime
        out.append(Item(id: "bedtime", color: .navy, name: "Bedtime", status: b.on ? "\(Rules.clock(b.from)) to \(Rules.clock(b.until))" : "Off", onTap: onBedtime))
        return out
    }

    var body: some View {
        PillStack(items: items) { item, tucked in
            Pill(color: item.color, tucked: tucked) { PillRow(name: item.name, status: item.status) }
                .contentShape(RoundedRectangle(cornerRadius: 34, style: .continuous))
                .onTapGesture { item.onTap?() }
                .accessibilityAddTraits(item.onTap == nil ? [] : .isButton)
        }
    }
}

struct ParentView: View {
    @EnvironmentObject var model: ChildModel
    @State private var pickingBlocked = false
    @State private var pickingLimit = false
    @State private var newLimit = FamilyActivitySelection()
    @State private var limitMinutes = 60
    @State private var askingMinutes = false
    @State private var bedtime = false
    @State private var removing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Heading(text: "Changing SID")
            Para(text: "Locks again after 5 minutes, or when you leave SID.").padding(.bottom, 6)
            Rules_(config: model.config, onBedtime: { bedtime = true })

            Card {
                Button("Choose blocked apps and sites") { pickingBlocked = true }.font(SidFont.strong).foregroundColor(.royal)
                if model.config.limits.count < Rules.maxLimits {
                    Button("Add a time limit") { newLimit = FamilyActivitySelection(); pickingLimit = true }.font(SidFont.strong).foregroundColor(.royal)
                        .padding(.top, 6)
                }
                ForEach(model.config.limits) { l in
                    HStack {
                        Text("\(Rules.count(l.selection)) apps, \(Rules.duration(l.minutes)) a day").style(SidFont.body, .ink)
                        Spacer()
                        Button("Remove") { _ = model.change { $0.limits.removeAll { $0.id == l.id } } }.font(SidFont.strong).foregroundColor(.dot)
                    }
                    .padding(.top, 6)
                }
                Toggle(isOn: Binding(
                    get: { model.config.blockInstalls },
                    set: { v in _ = model.change { $0.blockInstalls = v } }
                )) { Text("Block new apps from the App Store").style(SidFont.body, .ink) }
                .tint(.royal).padding(.top, 8)
            }
            .padding(.top, 20)

            RemoteCard().padding(.top, 20)

            HStack(spacing: 16) {
                LimeButton(title: "Lock", action: model.lock)
                Button("Remove SID") { removing = true }.font(SidFont.strong).foregroundColor(.dot)
            }
            .padding(.top, 12)
        }
        .familyActivityPicker(isPresented: $pickingBlocked, selection: Binding(
            get: { model.config.blocked },
            set: { s in _ = model.change { $0.blocked = s } }
        ))
        .familyActivityPicker(isPresented: $pickingLimit, selection: $newLimit)
        .onChange(of: pickingLimit) { open in
            if !open && Rules.count(newLimit) > 0 { askingMinutes = true }
        }
        .confirmationDialog("How long a day?", isPresented: $askingMinutes, titleVisibility: .visible) {
            ForEach([30, 60, 90, 120, 180], id: \.self) { m in
                Button(Rules.duration(m)) {
                    let selection = newLimit
                    _ = model.change { $0.limits.append(Limit(selection: selection, minutes: m)) }
                }
            }
        }
        .sheet(isPresented: $bedtime) { BedtimeSheet() }
        .sheet(isPresented: $removing) {
            KeySheet(message: "Remove SID from this iPhone? All its limits end. Enter a new key from SID Parent.", action: "Remove SID") { model.remove($0) }
        }
    }
}

struct BedtimeSheet: View {
    @EnvironmentObject var model: ChildModel
    @Environment(\.dismiss) private var dismiss
    @State private var on = false
    @State private var from = Date()
    @State private var until = Date()

    var body: some View {
        NavigationStack {
            Form {
                Toggle("Bedtime every day", isOn: $on)
                DatePicker("Starts", selection: $from, displayedComponents: .hourAndMinute)
                DatePicker("Ends", selection: $until, displayedComponents: .hourAndMinute)
                Text("At bedtime every app closes except the ones iOS always allows, such as Phone.").font(.footnote)
            }
            .navigationTitle("Bedtime")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let f = minutes(from), u = minutes(until), o = on
                        _ = model.change { $0.bedtime = Bedtime(on: o, from: f, until: u) }
                        dismiss()
                    }
                }
            }
        }
        .onAppear {
            on = model.config.bedtime.on
            from = date(model.config.bedtime.from)
            until = date(model.config.bedtime.until)
        }
    }

    private func minutes(_ d: Date) -> Int {
        let c = Calendar.current.dateComponents([.hour, .minute], from: d)
        return (c.hour ?? 0) * 60 + (c.minute ?? 0)
    }

    private func date(_ m: Int) -> Date {
        Calendar.current.date(bySettingHour: m / 60, minute: m % 60, second: 0, of: Date()) ?? Date()
    }
}

struct KeyField: View {
    @Binding var code: String
    let label: String
    var body: some View {
        SecureField(label, text: $code)
            .font(SidFont.code)
            .keyboardType(.numberPad)
            .textContentType(.oneTimeCode)
            .padding(16).background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.white))
            .onChange(of: code) { v in
                let digits = String(v.filter(\.isNumber).prefix(6))
                if digits != v { code = digits }
            }
    }
}

struct KeySheet: View {
    let message: String
    let action: String
    let check: (String) -> String?
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var problem: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(message).style(SidFont.heading, .ink)
            KeyField(code: $code, label: "Key")
            if let problem { Text(problem).foregroundColor(.dot) }
            HStack(spacing: 16) {
                LimeButton(title: action) {
                    problem = check(code)
                    code = ""
                    if problem == nil { dismiss() }
                }
                Button("Cancel") { dismiss() }.font(SidFont.strong).foregroundColor(.muted)
            }
            Spacer()
        }
        .padding(24)
        .background(Color.paper.ignoresSafeArea())
        .presentationDetents([.medium])
    }
}

private func qr(_ text: String) -> UIImage? {
    let f = CIFilter.qrCodeGenerator()
    f.message = Data(text.utf8)
    guard let out = f.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
          let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
    return UIImage(cgImage: cg)
}

private extension String {
    func chunked(_ n: Int) -> String {
        stride(from: 0, to: count, by: n).map { i -> String in
            let s = index(startIndex, offsetBy: i)
            return String(self[s..<(index(s, offsetBy: n, limitedBy: endIndex) ?? endIndex)])
        }.joined(separator: " ")
    }
}

/// Remote control from SID on the parent's computer, through a relay.
struct RemoteCard: View {
    @EnvironmentObject var model: ChildModel
    @State private var relay = Sync.relay
    @State private var problem: String?
    @State private var showing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Control from a computer").style(SidFont.heading, .ink)
            Card {
                if let link = model.remote {
                    Para(text: "On. In SID on your computer, unlock it, choose Phones, then Add a phone, and paste this link. Apps can only be chosen here on the iPhone; the computer changes bedtime, installs and time limits.")
                    if showing {
                        Text(link).style(SidFont.code, .ink).textSelection(.enabled)
                    } else {
                        Text("The link is hidden. It works like a key, so keep it private.").style(SidFont.small)
                    }
                    HStack(spacing: 18) {
                        Button(showing ? "Hide link" : "Show link") { if model.keepOpen() { showing.toggle() } }
                        Button("Copy") {
                            if model.keepOpen() {
                                // Kept on this iPhone only, and gone after 2 minutes.
                                UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: link]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)])
                            }
                        }
                        Button("Turn off") { model.stopRemote() }.foregroundColor(.dot)
                    }
                    .font(SidFont.strong).foregroundColor(.royal)
                    Text(model.remoteProblem ?? model.remoteSent.map { "Last checked in with the relay at \($0.formatted(date: .omitted, time: .shortened))." } ?? "Connecting to the relay…")
                        .style(SidFont.small, model.remoteProblem == nil ? .muted : .dot)
                } else {
                    Para(text: "Change this iPhone's bedtime, installs and time limits from SID on your Mac or PC. Changes go through a relay, sealed so only your computer and this iPhone can read them.")
                    TextField("https://sid-relay.example.workers.dev", text: $relay)
                        .font(SidFont.body)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(16).background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.paper))
                    LimeButton(title: "Turn on") { problem = model.makeRemote(relay: relay) }
                }
                if let problem { Para(text: problem, color: .dot) }
            }
        }
    }
}
