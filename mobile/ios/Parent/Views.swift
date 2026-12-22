import AVFoundation
import SwiftUI

struct RootView: View {
    @EnvironmentObject var model: Model
    @State private var adding = false

    var body: some View {
        ZStack {
            Color.paper.ignoresSafeArea()
            Group {
                if !model.unlocked {
                    LockedView()
                } else if adding {
                    AddView(done: { adding = false })
                } else {
                    HomeView(add: { adding = true })
                }
            }
            .frame(maxWidth: 520)
            if model.covered {
                ZStack {
                    Color.paper
                    Sid().frame(width: 150, height: 150)
                }
                .ignoresSafeArea()
            }
        }
        .onChange(of: model.unlocked) { if !$0 { adding = false } }
    }
}

struct LockedView: View {
    @EnvironmentObject var model: Model
    var body: some View {
        VStack(spacing: 0) {
            Spacer()
            Sid().frame(width: 170, height: 170)
            Wordmark(delay: 0.82).padding(.top, 18)
            Text("Parent keys").style(SidFont.lead, .navy)
            Group {
                if model.noLock {
                    Text("Set a passcode on this iPhone first, so your children can't open this app.")
                        .style(SidFont.strong, .ink).multilineTextAlignment(.center)
                    LimeButton(title: "Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                    .padding(.top, 20)
                } else {
                    LimeButton(title: "Unlock") { model.unlock() }.frame(minWidth: 200)
                }
            }
            .padding(.top, 32)
            Spacer()
        }
        .padding(28)
    }
}

struct HomeView: View {
    @EnvironmentObject var model: Model
    let add: () -> Void
    @State private var removing: Computer?
    private let colors: [Color] = [.ink, .navy, .royal]
    private var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "" }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Logo(subtitle: "Parent keys").padding(.bottom, 28)
                if model.computers.isEmpty {
                    Text("Add your child's computer").style(SidFont.display, .ink, tracking: -1)
                    Text("This app shows the key SID asks for whenever something changes. It's a new key every 30 seconds.")
                        .style(SidFont.body).padding(.top, 8)
                } else {
                    TimelineView(.periodic(from: .now, by: 0.25)) { t in
                        let unix = Int64(t.date.timeIntervalSince1970)
                        let n = model.computers.count
                        PillStack(items: Array(model.computers.enumerated()).map { Indexed(index: $0.offset, computer: $0.element) }) { item, tucked in
                            // The newest is the royal pill on top, as on the computer.
                            pill(item.computer, color: colors[((colors.count - n + item.index) % colors.count + colors.count) % colors.count], tucked: tucked, unix: unix)
                        }
                    }
                    Text(model.justAdded ? "Type this key into SID on the computer to finish setting up." : "Press and hold a computer to remove it.")
                        .style(model.justAdded ? SidFont.strong : SidFont.small, model.justAdded ? .ink : .muted)
                        .padding(.top, 14)
                }
                LimeButton(title: "Add a computer", action: add).padding(.top, 28)
                Text("Version \(version)\nDeveloped by 2GS Development")
                    .style(SidFont.small).padding(.top, 48)
            }
            .padding(.horizontal, 20).padding(.vertical, 24)
        }
        .alert(item: $removing) { c in
            Alert(
                title: Text("Remove \(c.name)?"),
                message: Text("Its key won't be on this phone anymore. To change SID on that computer, you'd have to reset its key there."),
                primaryButton: .destructive(Text("Remove")) { model.remove(c) },
                secondaryButton: .cancel(Text("Keep"))
            )
        }
    }

    private struct Indexed: Identifiable {
        let index: Int
        let computer: Computer
        var id: Computer.ID { computer.id }
    }

    private func pill(_ c: Computer, color: Color, tucked: Bool, unix: Int64) -> some View {
        let code = Totp.code(c.secret, at: unix)
        let left = Totp.secondsLeft(at: unix)
        return Pill(color: color, tucked: tucked) {
            PillRow(name: c.name, status: "\(left)s")
            Text(String(code.prefix(3)) + " " + String(code.suffix(3)))
                .font(SidFont.digits)
                .padding(.top, 4)
                .accessibilityLabel(code.map(String.init).joined(separator: " "))
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.16))
                    Capsule().fill(Color.lime).frame(width: g.size.width * CGFloat(left) / 30)
                }
            }
            .frame(height: 5).padding(.top, 12)
        }
        .contentShape(RoundedRectangle(cornerRadius: 34, style: .continuous))
        .contextMenu {
            Button(role: .destructive) { removing = c } label: { Label("Remove", systemImage: "trash") }
        }
    }
}

struct AddView: View {
    @EnvironmentObject var model: Model
    let done: () -> Void
    @State private var name = ""
    @State private var typing = false
    @State private var key = ""
    @State private var problem: String?
    @State private var scanning = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("Add a computer").style(SidFont.display, .ink, tracking: -1)
                Text("On the computer or phone, open SID and choose Set up. It shows a QR code.")
                    .style(SidFont.body).padding(.top, 8)
                TextField("Name, such as Kids' Mac", text: $name)
                    .font(SidFont.body)
                    .textInputAutocapitalization(.words)
                    .padding(16).background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.white))
                    .padding(.top, 24)
                if typing {
                    TextField("Key", text: $key)
                        .font(SidFont.code)
                        .textInputAutocapitalization(.characters).autocorrectionDisabled()
                        .padding(16).background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color.white))
                        .padding(.top, 20)
                    Text("The letters and numbers under SID's QR code").style(SidFont.small).padding(.top, 6)
                    LimeButton(title: "Add") { use(key) }.padding(.top, 12)
                } else {
                    LimeButton(title: "Scan the QR code", action: scan).padding(.top, 20)
                    Button("Type the key instead") { typing = true; problem = nil }
                        .font(SidFont.strong).foregroundColor(.royal).padding(.top, 14)
                }
                if let problem {
                    Text(problem).style(SidFont.body, .dot).padding(.top, 12)
                }
                Button("Cancel", action: done).font(SidFont.strong).foregroundColor(.muted).padding(.top, 20)
            }
            .padding(.horizontal, 20).padding(.vertical, 24)
        }
        .sheet(isPresented: $scanning) {
            ZStack(alignment: .bottom) {
                QRScanner { raw in
                    scanning = false
                    use(raw)
                }
                .ignoresSafeArea()
                Button("Cancel") { scanning = false }
                    .font(SidFont.button).foregroundColor(.ink)
                    .padding(.horizontal, 26).frame(minHeight: 52).background(Capsule().fill(Color.white))
                    .padding(.bottom, 30)
            }
        }
    }

    private func scan() {
        problem = nil
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            scanning = true
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { ok in
                Task { @MainActor in
                    if ok { scanning = true } else { problem = "Without the camera, type the key instead." }
                }
            }
        default:
            problem = "The camera is turned off for SID Parent. Turn it on in Settings, or type the key instead."
        }
    }

    private func use(_ text: String) {
        switch Pairing.parse(text) {
        case .key(let secret):
            let trimmed = name.trimmingCharacters(in: .whitespaces)
            if model.add(name: trimmed.isEmpty ? "Computer" : String(trimmed.prefix(40)), secret: secret) {
                done()
            } else {
                problem = "The key couldn't be saved. Check that this iPhone has a passcode."
            }
        case .problem(let message):
            problem = message
        }
    }
}

struct QRScanner: UIViewControllerRepresentable {
    let found: (String) -> Void
    func makeUIViewController(context: Context) -> ScannerController {
        let c = ScannerController()
        c.found = found
        return c
    }
    func updateUIViewController(_ controller: ScannerController, context: Context) {}
}

final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var found: ((String) -> Void)?
    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var done = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else { return }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        view.layer.addSublayer(layer)
        preview = layer
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame = view.bounds
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { s.startRunning() }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        let s = session
        DispatchQueue.global(qos: .userInitiated).async { s.stopRunning() }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard !done, let value = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else { return }
        done = true
        found?(value)
    }
}
