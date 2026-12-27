import CoreImage.CIFilterBuiltins
import SwiftUI

@main
struct SofieApp: App {
    @StateObject private var model = Model()

    var body: some Scene {
        Window("Sofie", id: "main") {
            MainView().environmentObject(model)
                .frame(minWidth: 860, minHeight: 640)
                .preferredColorScheme(.light)
        }
        .windowStyle(.hiddenTitleBar)
        .defaultSize(width: 920, height: 700)

        MenuBarExtra("Sofie", systemImage: "moon.zzz.fill") {
            QuickMenu().environmentObject(model)
        }
    }
}

/// Sends a ready message without opening the window.
private struct QuickMenu: View {
    @EnvironmentObject private var model: Model
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        if let p = model.phone, !p.removing {
            Text(p.news ?? "Send to \(p.name)")
            if p.isUp { Button("Take It Down") { Task { await model.takeDown() } } }
            Divider()
            ForEach(Array(model.messages.enumerated()), id: \.offset) { _, m in
                Button(m.title) { Task { await model.send(m) } }
            }
            if model.saved.phones.count > 1 {
                Picker("Phone", selection: $model.chosen) {
                    ForEach(model.saved.phones) { Text($0.name).tag(Optional($0.id)) }
                }
            }
            Divider()
        }
        if let problem = model.problem { Text(problem) }
        Button("Open Sofie") {
            openWindow(id: "main")
            NSApp.activate(ignoringOtherApps: true)
        }
        Button("Quit Sofie") { NSApp.terminate(nil) }
    }
}

private struct MainView: View {
    @EnvironmentObject private var model: Model
    @Local private var adding = false
    @Local private var showing: Phone.ID?

    var body: some View {
        HStack(spacing: 0) {
            if let p = model.phone {
                Stage(phone: p, message: p.isUp ? p.last ?? model.draft : model.draft)
                    .frame(width: 350)
                Composer(phone: p, add: { adding = true }, showCode: { showing = p.id })
            } else {
                Welcome { adding = true }
            }
        }
        .background(Color.paper)
        .foregroundColor(.ink)
        .ignoresSafeArea()
        .sheet(isPresented: $adding) {
            AddPhone { showing = $0 }.environmentObject(model)
        }
        .sheet(isPresented: Binding(get: { showing != nil && !adding }, set: { if !$0 { showing = nil } })) {
            if let id = showing { CodeSheet(id: id).environmentObject(model) }
        }
    }
}

private struct Welcome: View {
    let add: () -> Void
    var body: some View {
        VStack(spacing: 18) {
            SofieFace().frame(width: 150)
            Text("sofie").font(Face.brand)
            Text("Put a message on your child's phone that fills the whole screen, from this Mac.")
                .font(Face.body).foregroundColor(.muted).multilineTextAlignment(.center).frame(maxWidth: 340)
            Button("Add a phone", action: add).buttonStyle(LimeButton()).frame(width: 220)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// The child's screen, as it will look.
private struct Stage: View {
    let phone: Phone
    let message: Message

    var body: some View {
        VStack(spacing: 18) {
            VStack(alignment: .leading, spacing: 0) {
                SofieFace(asleep: message.asleep).frame(width: 92).padding(.top, 30)
                Spacer(minLength: 12)
                Text(message.title.isEmpty ? " " : message.title)
                    .font(Font(Self.fit(message.title, width: 214, height: 190) as CTFont))
                    .lineSpacing(-4)
                    .fixedSize(horizontal: false, vertical: true)
                Text(message.text).font(Face.make(15, 640, width: 94, opsz: 18)).padding(.top, 10)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 12)
                Group {
                    if message.closable {
                        Text("OK").font(Face.strong).foregroundColor(.ink).frame(maxWidth: .infinity, minHeight: 34).background(Capsule().fill(Color.lime))
                    } else {
                        VStack(spacing: 6) {
                            Text("Daddy will close this.").font(Face.small)
                            Text("Emergency call").font(Face.small.weight(.semibold)).foregroundColor(.lime)
                        }
                        .frame(maxWidth: .infinity)
                    }
                }
                .padding(.bottom, 24)
            }
            .padding(.horizontal, 20)
            .foregroundColor(.white)
            .frame(width: 254, height: 510)
            .background(LinearGradient(colors: message.asleep ? [Color(hex: 0x060F42), .navy] : [Color(hex: 0x1D42DC), .royal], startPoint: .top, endPoint: .bottom))
            .clipShape(RoundedRectangle(cornerRadius: 34, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 34, style: .continuous).strokeBorder(Color.ink, lineWidth: 5))
            .accessibilityElement(children: .combine)
            .accessibilityLabel("Preview: \(message.title). \(message.text)")

            Text(phone.isUp ? "What \(phone.name) sees" : "Preview")
                .font(Face.small).foregroundColor(.muted)
        }
        .frame(maxHeight: .infinity)
        .frame(maxWidth: .infinity)
        .background(Color(hex: 0xD9DFFF))
    }

    /// The biggest size at which no word breaks and the whole title fits.
    static func fit(_ text: String, width: CGFloat, height: CGFloat) -> NSFont {
        for size in stride(from: 62.0, through: 16.0, by: -2) {
            let font = Face.title(size)
            let a: [NSAttributedString.Key: Any] = [.font: font]
            let words = text.split(separator: " ").allSatisfy { ($0 as NSString).size(withAttributes: a).width <= width }
            let box = (text as NSString).boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin], attributes: a)
            if words, box.height <= height { return font }
        }
        return Face.title(16)
    }
}

private struct Composer: View {
    @EnvironmentObject private var model: Model
    let phone: Phone
    let add: () -> Void
    let showCode: () -> Void
    @Local private var removing = false

    private static let times: [(Int, String)] = [(5, "5 minutes"), (15, "15 minutes"), (30, "30 minutes"), (60, "1 hour"), (120, "2 hours"), (240, "4 hours"), (720, "12 hours")]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                header
                notices
                VStack(alignment: .leading, spacing: 8) {
                    Text("Message").font(Face.heading)
                    ready
                    field("Title", text: $model.draft.title, limit: 80)
                    field("More (optional)", text: $model.draft.text, limit: 300)
                }
                options
                send
            }
            .padding(.horizontal, 32).padding(.top, 38).padding(.bottom, 28)
            .frame(maxWidth: 620, alignment: .leading)
        }
        .frame(maxWidth: .infinity)
        .confirmationDialog("Remove \(phone.name) from Sofie?", isPresented: $removing) {
            Button("Remove", role: .destructive) { Task { await model.remove(phone.id) } }
        } message: {
            Text("Sofie on the phone turns itself off and can then be uninstalled. If the phone is offline, this waits until it's back.")
        }
    }

    private var header: some View {
        HStack(alignment: .center, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(phone.name).font(Face.make(28, 740, width: 90, opsz: 40))
                HStack(spacing: 6) {
                    Circle().fill(line.phone ? Color.royal : Color.muted.opacity(0.4)).frame(width: 8, height: 8)
                    Text(status).font(Face.small).foregroundColor(.muted)
                }
            }
            Spacer()
            Menu {
                ForEach(model.saved.phones) { p in Button(p.name) { model.chosen = p.id } }
                Divider()
                Button("Add a Phone…", action: add)
                Button("Show \(phone.name)'s Code…", action: showCode)
                if phone.removing {
                    Button("Forget \(phone.name) Without Waiting") { model.forget(phone.id) }
                } else {
                    Button("Remove \(phone.name)…") { removing = true }
                }
            } label: { Text("Phones") }
            .fixedSize()
        }
    }

    private var line: LineState { model.lines[phone.id] ?? LineState() }

    private var status: String {
        if !line.relay { return "This Mac isn't connected to the relay" }
        if !phone.connectedOnce { return "Not set up yet" }
        return line.phone ? "Connected" : "The phone is offline"
    }

    @ViewBuilder private var notices: some View {
        if !phone.connectedOnce {
            Notice(text: "Finish on the phone: install Sofie there and scan this phone's code.", button: "Show the code", action: showCode)
        } else if let r = phone.report {
            if !r.overlay {
                Notice(text: "Sofie isn't allowed to cover the screen. On the phone, open Sofie and follow the step it shows.")
            }
            if r.protected.isEmpty {
                Notice(text: "\(phone.name) can still remove Sofie from this phone. Sofie's setup guide explains how to protect it.")
            }
        }
    }

    private var ready: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 128), spacing: 8)], alignment: .leading, spacing: 8) {
            ForEach(Array(model.messages.enumerated()), id: \.offset) { _, m in
                let on = model.draft == m
                Button { model.draft = m } label: {
                    Text(m.title).font(Face.strong).lineLimit(1)
                        .foregroundColor(on ? .white : .ink)
                        .padding(.horizontal, 14).frame(maxWidth: .infinity, minHeight: 34)
                        .background(Capsule().fill(on ? Color.royal : Color.white))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
                .contextMenu {
                    if model.saved.mine.contains(m) { Button("Delete This Message") { model.drop(m) } }
                }
            }
        }
        .padding(.bottom, 4)
    }

    private func field(_ label: String, text: Binding<String>, limit: Int) -> some View {
        TextField(label, text: Binding(get: { text.wrappedValue }, set: { text.wrappedValue = String($0.prefix(limit)) }), axis: .vertical)
            .textFieldStyle(.plain).font(Face.make(16, 520)).lineLimit(1...3)
            .padding(.horizontal, 14).padding(.vertical, 11)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(.white))
    }

    private var options: some View {
        VStack(alignment: .leading, spacing: 12) {
            Picker("", selection: $model.draft.closable) {
                Text("Stays until I take it down").tag(false)
                Text("Child can press OK").tag(true)
            }
            .pickerStyle(.segmented).labelsHidden()
            Picker(model.draft.closable ? "Goes away after" : "At the latest, goes away after", selection: $model.draft.minutes) {
                ForEach(Self.times, id: \.0) { Text($0.1).tag($0.0) }
            }
            .fixedSize()
            Toggle("Ring and vibrate, even if the phone is silenced", isOn: $model.draft.sound)
            Toggle("Sofie is asleep (night colors)", isOn: $model.draft.asleep)
        }
        .font(Face.body)
        .tint(.royal)
    }

    private var send: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button(phone.isUp ? "Replace with this message" : "Send to \(phone.name)") { Task { await model.send(model.draft) } }
                .buttonStyle(LimeButton())
                .keyboardShortcut(.return, modifiers: .command)
                .disabled(model.sending || phone.removing || model.draft.title.trimmingCharacters(in: .whitespaces).isEmpty)
            HStack {
                if phone.isUp {
                    Button("Take it down") { Task { await model.takeDown() } }.disabled(model.sending)
                }
                if !model.messages.contains(model.draft), !model.draft.title.isEmpty {
                    Button("Keep this message") { model.keep(model.draft) }
                }
            }
            if let p = model.problem {
                Text(p).font(Face.strong).foregroundColor(.dot).fixedSize(horizontal: false, vertical: true)
            } else if let n = phone.news {
                Text(n).font(Face.strong).foregroundColor(.navy).fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

private struct Notice: View {
    let text: String
    var button: String?
    var action: () -> Void = {}
    var body: some View {
        HStack(spacing: 12) {
            Text(text).font(Face.body).foregroundColor(.ink).fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if let button { Button(button, action: action) }
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.dot.opacity(0.1)))
    }
}

private struct AddPhone: View {
    @EnvironmentObject private var model: Model
    @Environment(\.dismiss) private var dismiss
    let added: (UUID) -> Void
    @Local private var name = ""
    @Local private var relay = ""
    @Local private var problem: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Add a phone").font(Face.heading)
            TextField("Child's name", text: $name)
            TextField("Relay address", text: $relay)
            Text(verbatim: "The relay carries the messages. Its address looks like https://sid-relay.yourname.workers.dev. If you use SID's relay already, enter the same one.")
                .font(Face.small).foregroundColor(.muted).fixedSize(horizontal: false, vertical: true)
            if let problem { Text(problem).font(Face.strong).foregroundColor(.dot) }
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Show the code") { go() }.keyboardShortcut(.defaultAction)
            }
        }
        .textFieldStyle(.roundedBorder).font(Face.body)
        .padding(24).frame(width: 470)
        .onAppear { relay = model.saved.relay }
    }

    private func go() {
        let n = name.trimmingCharacters(in: .whitespaces)
        if n.isEmpty { problem = "Enter your child's name."; return }
        problem = Relay.problem(relay)
        if problem != nil { return }
        added(model.add(name: n, relay: relay).id)
        dismiss()
    }
}

/// The code to scan on the phone. It holds the key, so it's shown only when asked for.
private struct CodeSheet: View {
    @EnvironmentObject private var model: Model
    @Environment(\.dismiss) private var dismiss
    let id: UUID

    var body: some View {
        if let p = model.saved.phones.first(where: { $0.id == id }) {
            VStack(spacing: 14) {
                if p.connectedOnce {
                    Text("\(p.name)'s phone is connected").font(Face.heading)
                } else {
                    Text("Scan this on \(p.name)'s phone").font(Face.heading)
                    Text("Open Sofie on the phone and choose Scan the code.").font(Face.body).foregroundColor(.muted)
                }
                if let qr = Self.qr(p.link.text) {
                    Image(nsImage: qr).interpolation(.none).resizable().frame(width: 250, height: 250)
                        .padding(14).background(RoundedRectangle(cornerRadius: 18).fill(.white))
                        .accessibilityLabel("QR code with \(p.name)'s link")
                }
                Text("Anyone with this code can send messages to the phone. Keep it private.")
                    .font(Face.small).foregroundColor(.muted)
                HStack {
                    Button("Copy the link") {
                        let b = NSPasteboard.general
                        b.clearContents()
                        b.setString(p.link.text, forType: .string)
                        // Clipboard managers leave this out.
                        b.setString("", forType: NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType"))
                    }
                    Button("Done") { dismiss() }.keyboardShortcut(.defaultAction)
                }
            }
            .padding(26).frame(width: 420)
        }
    }

    private static func qr(_ text: String) -> NSImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage, let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return NSImage(cgImage: cg, size: out.extent.size)
    }
}
