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
                    Wordmark()
                    Text("Parental Control for iPhone").font(.system(size: 16, weight: .semibold)).foregroundColor(.navy)
                        .padding(.bottom, 24)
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
                        .font(.system(size: 13)).foregroundColor(.muted).padding(.top, 48)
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
    var body: some View { Text(text).font(.system(size: 28, weight: .bold)).foregroundColor(.ink) }
}

private struct Para: View {
    let text: String
    var color: Color = .muted
    var body: some View { Text(text).font(.system(size: 16)).foregroundColor(color).fixedSize(horizontal: false, vertical: true) }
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
                Image(uiImage: image).interpolation(.none).resizable().frame(width: 230, height: 230)
                    .padding(12).background(RoundedRectangle(cornerRadius: 20).fill(Color.white))
                    .frame(maxWidth: .infinity)
                    .accessibilityLabel("Pairing QR code")
                Text(Base32.encode(secret).chunked(4)).font(.system(size: 13, design: .monospaced)).foregroundColor(.muted).textSelection(.enabled)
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
                Sid().frame(width: 120, height: 120).frame(maxWidth: .infinity)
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

/// The rules as pills, the same for the child and the parent.
private struct Rules_: View {
    let config: ChildConfig
    var onBedtime: (() -> Void)?

    var body: some View {
        VStack(spacing: 8) {
            let b = config.bedtime
            Pill(color: .navy, name: "Bedtime", status: b.on ? "\(Rules.clock(b.from)) to \(Rules.clock(b.until))" : "Off", onTap: onBedtime)
            if Rules.count(config.blocked) > 0 {
                Pill(color: .ink, name: "Blocked", status: "\(Rules.count(config.blocked)) apps and sites")
            }
            ForEach(config.limits) { l in
                Pill(color: .royal, name: names(l.selection), status: "\(Rules.duration(l.minutes)) a day")
            }
        }
    }

    private func names(_ s: FamilyActivitySelection) -> String {
        let n = Rules.count(s)
        return n == 1 ? "1 app" : "\(n) apps"
    }
}

private struct Pill: View {
    let color: Color
    let name: String
    let status: String
    var onTap: (() -> Void)?

    var body: some View {
        HStack {
            Text(name).font(.system(size: 18, weight: .semibold))
            Spacer()
            Text(status).font(.system(size: 14)).opacity(0.85)
        }
        .foregroundColor(.white)
        .padding(.horizontal, 24).padding(.vertical, 18)
        .background(RoundedRectangle(cornerRadius: 32, style: .continuous).fill(color))
        .contentShape(Rectangle())
        .onTapGesture { onTap?() }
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

            Button("Choose blocked apps") { pickingBlocked = true }.foregroundColor(.royal).padding(.top, 8)
            if model.config.limits.count < Rules.maxLimits {
                Button("Add a time limit") { newLimit = FamilyActivitySelection(); pickingLimit = true }.foregroundColor(.royal)
            }
            ForEach(model.config.limits) { l in
                HStack {
                    Text("\(Rules.count(l.selection)) apps, \(Rules.duration(l.minutes)) a day").foregroundColor(.ink)
                    Spacer()
                    Button("Remove") { _ = model.change { $0.limits.removeAll { $0.id == l.id } } }.foregroundColor(.dot)
                }
                .padding(.vertical, 4)
            }
            Toggle("Block new apps from the App Store", isOn: Binding(
                get: { model.config.blockInstalls },
                set: { v in _ = model.change { $0.blockInstalls = v } }
            ))
            .tint(.royal).padding(.vertical, 8)

            HStack(spacing: 16) {
                LimeButton(title: "Lock", action: model.lock)
                Button("Remove SID") { removing = true }.foregroundColor(.dot)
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
            .keyboardType(.numberPad)
            .textContentType(.oneTimeCode)
            .padding(14).background(RoundedRectangle(cornerRadius: 14).fill(Color.white))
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
            Text(message).font(.system(size: 18, weight: .semibold)).foregroundColor(.ink)
            KeyField(code: $code, label: "Key")
            if let problem { Text(problem).foregroundColor(.dot) }
            HStack(spacing: 16) {
                LimeButton(title: action) {
                    problem = check(code)
                    code = ""
                    if problem == nil { dismiss() }
                }
                Button("Cancel") { dismiss() }.foregroundColor(.muted)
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
