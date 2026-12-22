import SwiftUI

@main
struct MyIoniq5App: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        MenuBarExtra("My IONIQ 5", systemImage: "car.side.fill") { MenuItems(model: delegate.model, open: delegate.showWindow) }
    }
}

private struct MenuItems: View {
    @ObservedObject var model: CarModel
    let open: () -> Void
    var body: some View {
        let d = Display(model.snapshot)
        if model.snapshot.signedIn {
            Text([d.battery.map { "\($0)%" }, d.range.map { "\($0.number) \($0.unit)" }].compactMap { $0 }.joined(separator: " · "))
            Button(model.busy ? "Refreshing…" : "Refresh") { Task { await model.refresh() } }.disabled(model.busy)
        }
        Button("Open My IONIQ 5", action: open)
        Divider()
        Button("Quit") { NSApp.terminate(nil) }
    }
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    let model = CarModel()
    private var window: NSWindow?

    func applicationDidFinishLaunching(_ note: Notification) {
        let me = Unmanaged.passUnretained(self).toOpaque()
        CFNotificationCenterAddObserver(CFNotificationCenterGetDarwinNotifyCenter(), me, { _, observer, _, _, _ in
            guard let observer else { return }
            let app = Unmanaged<AppDelegate>.fromOpaque(observer).takeUnretainedValue()
            Task { @MainActor in await app.model.refresh() }
        }, Snapshot.refreshRequest as CFString, nil, .deliverImmediately)

        // Started by macOS at login: stay quiet in the menu bar.
        let event = NSAppleEventManager.shared().currentAppleEvent
        let atLogin = event?.eventID == kAEOpenApplication
            && event?.paramDescriptor(forKeyword: keyAEPropData)?.enumCodeValue == keyAELaunchedAsLogInItem
        if !atLogin || !model.snapshot.signedIn { showWindow() }
    }

    func applicationShouldHandleReopen(_ app: NSApplication, hasVisibleWindows: Bool) -> Bool { showWindow(); return false }
    func application(_ app: NSApplication, open urls: [URL]) { showWindow() }
    func applicationShouldTerminateAfterLastWindowClosed(_ app: NSApplication) -> Bool { false }

    func showWindow() {
        if window == nil {
            let w = NSWindow(contentViewController: NSHostingController(rootView: MainView(model: model)))
            w.title = "My IONIQ 5"
            w.styleMask = [.titled, .closable]
            w.isReleasedWhenClosed = false
            w.center()
            window = w
        }
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }
}
