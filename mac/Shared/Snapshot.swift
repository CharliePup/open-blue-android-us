import Foundation

/// The one file the app hands to the widget. It never holds the account, VIN or location.
struct Snapshot: Codable, Equatable {
    var signedIn = false
    var name = "IONIQ 5"
    var status: CarStatus?
    var odometer: Double?
    var outsideC: Double?
    var outsideAt: Date?
    var atHome: Bool?
    /// Set while the app is asking Bluelink; the widget's button waits for it to clear.
    var refreshingSince: Date?
    var error: String?
    /// When the last refresh ended, well or badly.
    var finishedAt: Date?

    static let folder: URL = {
        // The widget is sandboxed, where the usual home folder is its own container.
        let home = getpwuid(getuid()).flatMap { $0.pointee.pw_dir }.map { String(cString: $0) } ?? NSHomeDirectory()
        return URL(fileURLWithPath: home).appendingPathComponent("Library/Application Support/My IONIQ 5", isDirectory: true)
    }()
    static let file = folder.appendingPathComponent("widget.json")

    static func load() -> Snapshot {
        (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Snapshot.self, from: $0) } ?? Snapshot()
    }

    func save() throws {
        try FileManager.default.createDirectory(at: Self.folder, withIntermediateDirectories: true)
        try JSONEncoder().encode(self).write(to: Self.file, options: .atomic)
    }

    /// Posted by the widget's refresh button, heard by the app.
    static let refreshRequest = "com.charliepup.myioniq5.refresh"
    static let widgetKind = "CarWidget"
}
