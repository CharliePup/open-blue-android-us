import SwiftUI

struct MainView: View {
    @ObservedObject var model: CarModel
    @State private var email = ""
    @State private var password = ""
    @State private var atLogin = true

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if model.snapshot.signedIn { car } else { signIn }
            if let e = model.snapshot.error {
                Label(e, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red).font(.callout)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(20)
        .frame(width: 380)
    }

    private var signIn: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Sign in to MyHyundai").font(.title2.bold())
            Text("The same account as on your phone. It's kept in this Mac's Keychain and sent only to Hyundai.")
                .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            TextField("Email", text: $email).textContentType(.username)
            SecureField("Password", text: $password).textContentType(.password).onSubmit(submit)
            Toggle("Open at login, so the widget's refresh button works", isOn: $atLogin)
            HStack {
                Spacer()
                if model.busy { ProgressView().controlSize(.small) }
                Button("Sign In", action: submit).keyboardShortcut(.defaultAction)
                    .disabled(model.busy || email.isEmpty || password.isEmpty)
            }
        }
        .textFieldStyle(.roundedBorder)
    }

    private func submit() {
        guard !email.isEmpty, !password.isEmpty else { return }
        Task {
            await model.signIn(username: email.trimmingCharacters(in: .whitespaces), password: password)
            if model.snapshot.signedIn { password = ""; model.openAtLogin = atLogin }
        }
    }

    private var car: some View {
        let d = Display(model.snapshot)
        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(d.name).font(.title2.bold())
                Spacer()
                if model.busy { ProgressView().controlSize(.small) }
                Button("Refresh") { Task { await model.refresh() } }.disabled(model.busy)
            }
            Text([d.battery.map { "\($0)%" }, d.range.map { "\($0.number) \($0.unit)" }, d.updated.map { "Updated \($0)" }]
                .compactMap { $0 }.joined(separator: " · "))
            Text("\(model.checksToday) checks from this Mac today. Hyundai allows about 30 a day, shared with your phone.")
                .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            Divider()
            if model.cars.count > 1 {
                Picker("Car", selection: Binding(get: { model.car?.id ?? "" }, set: model.choose)) {
                    ForEach(model.cars) { Text($0.name).tag($0.id) }
                }
            }
            Toggle("Open at login, so the widget's refresh button works", isOn: $model.openAtLogin)
            HStack {
                Button(model.home == nil ? "The Car Is at Home Now" : "Forget Home") { Task { await model.toggleHome() } }
                    .disabled(model.busy)
                Spacer()
                Button("Sign Out", action: model.signOut).disabled(model.busy)
            }
            Text("To add the widget: Control-click the desktop, choose Edit Widgets, and search for My IONIQ 5.")
                .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        }
    }
}
