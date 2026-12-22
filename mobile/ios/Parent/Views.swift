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
                    Sid().frame(width: 140, height: 140)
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
            Sid().frame(width: 150, height: 150)
            Wordmark().padding(.top, 20)
            Text("Parent keys").font(.system(size: 16, weight: .semibold)).foregroundColor(.navy)
            Group {
                if model.noLock {
                    Text("Set a passcode on this iPhone first, so your children can't open this app.")
                        .font(.system(size: 16)).foregroundColor(.ink).multilineTextAlignment(.center)
                    LimeButton(title: "Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                    .padding(.top, 20)
                } else {
                    LimeButton(title: "Unlock") { model.unlock() }
                }
            }
            .padding(.top, 28)
            Spacer()
        }
        .padding(28)
    }
}

struct HomeView: View {
    @EnvironmentObject var model: Model
    let add: () -> Void
    @State private var removing: Computer?
    private let colors: [Color] = [.royal, .navy, .ink]
    private var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "" }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Wordmark()
                Text("Parent keys").font(.system(size: 16, weight: .semibold)).foregroundColor(.navy)
                    .padding(.bottom, 24)
                if model.computers.isEmpty {
                    Sid().frame(width: 140, height: 140).frame(maxWidth: .infinity)
                    Text("Add your child's computer").font(.system(size: 30, weight: .bold)).foregroundColor(.ink)
                        .padding(.top, 16)
                    Text("This app shows the key SID asks for whenever something changes. It's a new key every 30 seconds.")
                        .font(.system(size: 16)).foregroundColor(.muted).padding(.top, 6)
                } else {
                    TimelineView(.periodic(from: .now, by: 0.25)) { t in
                        let unix = Int64(t.date.timeIntervalSince1970)
                        VStack(spacing: 10) {
                            ForEach(Array(model.computers.enumerated()), id: \.element.id) { i, c in
                                pill(c, color: colors[i % colors.count], unix: unix)
                            }
                        }
                    }
                    Text(model.justAdded ? "Type this key into SID on the computer to finish setting up." : "Press and hold a computer to remove it.")
                        .font(.system(size: model.justAdded ? 16 : 14))
                        .foregroundColor(model.justAdded ? .ink : .muted)
                        .padding(.top, 10)
                }
                LimeButton(title: "Add a computer", action: add).padding(.top, 24)
                Text("Version \(version)\nDeveloped by 2GS Development")
                    .font(.system(size: 13)).foregroundColor(.muted).padding(.top, 48)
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

    private func pill(_ c: Computer, color: Color, unix: Int64) -> some View {
        let code = Totp.code(c.secret, at: unix)
        let left = Totp.secondsLeft(at: unix)
        return VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(c.name).font(.system(size: 18, weight: .semibold))
                Spacer()
                Text("\(left)s").font(.system(size: 14)).opacity(0.75)
            }
            Text(String(code.prefix(3)) + " " + String(code.suffix(3)))
                .font(.system(size: 46, weight: .bold).monospacedDigit())
                .accessibilityLabel(code.map(String.init).joined(separator: " "))
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.18))
                    Capsule().fill(Color.lime).frame(width: g.size.width * CGFloat(left) / 30)
                }
            }
            .frame(height: 4).padding(.top, 10)
        }
        .foregroundColor(.white)
        .padding(.horizontal, 26).padding(.vertical, 20)
        .background(RoundedRectangle(cornerRadius: 36, style: .continuous).fill(color))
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
                Text("Add a computer").font(.system(size: 30, weight: .bold)).foregroundColor(.ink)
                Text("On the computer, open SID and choose Set up. It shows a QR code.")
                    .font(.system(size: 16)).foregroundColor(.muted).padding(.top, 8)
                TextField("Name, such as Kids' Mac", text: $name)
                    .textInputAutocapitalization(.words)
                    .padding(14).background(RoundedRectangle(cornerRadius: 14).fill(Color.white))
                    .padding(.top, 20)
                if typing {
                    TextField("Key", text: $key)
                        .textInputAutocapitalization(.characters).autocorrectionDisabled()
                        .padding(14).background(RoundedRectangle(cornerRadius: 14).fill(Color.white))
                        .padding(.top, 20)
                    Text("The letters and numbers under SID's QR code").font(.system(size: 13)).foregroundColor(.muted).padding(.top, 6)
                    LimeButton(title: "Add") { use(key) }.padding(.top, 12)
                } else {
                    LimeButton(title: "Scan the QR code", action: scan).padding(.top, 20)
                    Button("Type the key instead") { typing = true; problem = nil }
                        .foregroundColor(.royal).padding(.top, 12)
                }
                if let problem {
                    Text(problem).font(.system(size: 16)).foregroundColor(.dot).padding(.top, 12)
                }
                Button("Cancel", action: done).foregroundColor(.muted).padding(.top, 20)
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
                    .font(.system(size: 16, weight: .semibold)).foregroundColor(.ink)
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
