import AppIntents
import SwiftUI
import WidgetKit

@main
struct CarWidgets: WidgetBundle {
    var body: some Widget { CarWidget() }
}

struct CarWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Snapshot.widgetKind, provider: Provider()) { WidgetBody(entry: $0) }
            .configurationDisplayName("My IONIQ 5")
            .description("Battery, range, charging and locks. Updates when you click refresh.")
            .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

struct Entry: TimelineEntry {
    let date: Date
    let snapshot: Snapshot
    var appMissing = false
}

struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Entry { Entry(date: .now, snapshot: .sample) }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let s = Snapshot.load()
        completion(Entry(date: .now, snapshot: context.isPreview && s.status == nil ? .sample : s))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let s = Snapshot.load(), now = Date.now
        let missing = RefreshIntent.appMissing(since: s.finishedAt)
        let entries = ([now] + Display.changes(s, after: now)).map { Entry(date: $0, snapshot: s, appMissing: missing) }
        completion(Timeline(entries: entries, policy: .never))
    }
}

struct WidgetBody: View {
    @Environment(\.widgetFamily) private var family
    let entry: Entry

    var body: some View {
        Group {
            if !entry.snapshot.signedIn { SignedOut() }
            else if entry.appMissing { AppMissing() }
            else {
                let d = Display(entry.snapshot, now: entry.date)
                switch family {
                case .systemSmall: SmallCar(d: d) { RefreshButton() }
                case .systemMedium: MediumCar(d: d) { RefreshButton() }
                default: LargeCar(d: d) { RefreshButton() }
                }
            }
        }
        .invalidatableContent()
        .widgetURL(URL(string: "myioniq5://open"))
        .containerBackground(.background, for: .widget)
    }
}

private struct AppMissing: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack { Image(systemName: "car.side.fill").foregroundStyle(.secondary); Spacer(); RefreshButton() }
            Spacer(minLength: 0)
            Text("App isn't running").font(.headline)
            Text("Click to open My IONIQ 5, then refresh").font(.caption).foregroundStyle(.secondary)
        }
    }
}

struct RefreshButton: View {
    var body: some View {
        Button(intent: RefreshIntent()) {
            Image(systemName: "arrow.clockwise").font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.secondary).frame(width: 20, height: 18).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Refresh")
    }
}

/// Asks the app to refresh and waits for it, so the widget redraws with the answer. The app does
/// the network call: the account stays in its Keychain and never reaches the widget.
struct RefreshIntent: AppIntent {
    static let title: LocalizedStringResource = "Refresh car status"
    static let isDiscoverable = false
    private static let missingKey = "appMissingAt"

    func perform() async throws -> some IntentResult {
        let asked = Date.now
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                             CFNotificationName(Snapshot.refreshRequest as CFString), nil, nil, true)
        var heard = false
        for _ in 0..<100 {
            try? await Task.sleep(for: .milliseconds(250))
            let s = Snapshot.load()
            if let end = s.finishedAt, end >= asked { heard = true; break }
            if s.refreshingSince != nil { heard = true }
            if !heard && Date.now.timeIntervalSince(asked) > 4 { break }
        }
        UserDefaults.standard.set(heard ? nil : asked, forKey: Self.missingKey)
        return .result()
    }

    /// The last click got no answer, and the app hasn't refreshed since.
    static func appMissing(since finished: Date?) -> Bool {
        guard let at = UserDefaults.standard.object(forKey: missingKey) as? Date else { return false }
        return (finished ?? .distantPast) < at
    }
}

extension Snapshot {
    static var sample: Snapshot {
        var st = CarStatus()
        st.battery = 72; st.range = 214; st.locked = true; st.battery12v = 88
        st.limitAC = 80; st.limitDC = 90; st.updatedAt = .now
        return Snapshot(signedIn: true, status: st, odometer: 1250, outsideC: 12, outsideAt: .now, atHome: true)
    }
}
