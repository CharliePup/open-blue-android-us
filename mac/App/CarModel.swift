import Foundation
import ServiceManagement
import WidgetKit

@MainActor
final class CarModel: ObservableObject {
    @Published private(set) var snapshot = Snapshot.load()
    @Published private(set) var busy = false
    @Published private(set) var cars: [Vehicle]
    @Published private(set) var home: Place?
    @Published private(set) var checksToday = 0
    @Published var openAtLogin = SMAppService.mainApp.status == .enabled {
        didSet { if openAtLogin != oldValue { setOpenAtLogin(openAtLogin) } }
    }

    private let keychain = Keychain()
    private lazy var api = Bluelink(store: keychain)
    private let prefs = UserDefaults.standard
    private var carsAt: Date?
    private var place: Place?

    init() {
        cars = Self.read("cars") ?? []
        home = Self.read("home")
        place = Self.read("place")
        carsAt = prefs.object(forKey: "carsAt") as? Date
        // Left over if the app quit in the middle of a refresh.
        if snapshot.refreshingSince != nil { snapshot.refreshingSince = nil; publish() }
        countChecks(adding: 0)
    }

    var car: Vehicle? { cars.first { $0.id == prefs.string(forKey: "car") } ?? cars.first }

    func signIn(username: String, password: String) async {
        guard !busy else { return }
        busy = true
        snapshot.error = nil
        do {
            try await api.signIn(username: username, password: password)
            try await loadCars()
            snapshot.signedIn = true
            snapshot.name = car?.name ?? snapshot.name
            busy = false
            await refresh()
        } catch {
            keychain.account = nil
            snapshot.error = error.localizedDescription
            busy = false
        }
    }

    func signOut() {
        keychain.account = nil
        for k in ["cars", "carsAt", "car", "home", "place"] { prefs.removeObject(forKey: k) }
        cars = []; carsAt = nil; home = nil; place = nil
        snapshot = Snapshot()
        publish()
        reloadWidgets()
    }

    func choose(_ id: String) {
        guard id != car?.id else { return }
        prefs.set(id, forKey: "car")
        place = nil
        prefs.removeObject(forKey: "place")
        snapshot = Snapshot(signedIn: true, name: car?.name ?? "IONIQ 5")
        Task { await refresh() }
    }

    /// Only ever runs from a click: Hyundai allows about 30 calls a day, shared with the phone.
    func refresh() async {
        guard !busy, snapshot.signedIn else { return }
        // A second click right after the first gets the answer already here.
        if snapshot.error == nil, let last = snapshot.finishedAt, Date().timeIntervalSince(last) < 10 {
            snapshot.finishedAt = Date()
            publish()
            return
        }
        busy = true
        snapshot.refreshingSince = Date()
        publish()
        do {
            // The odometer comes with the car list; twice a day is plenty for it.
            if car == nil || Date().timeIntervalSince(carsAt ?? .distantPast) > 12 * 3600 { try await loadCars() }
            guard let car else { throw BluelinkError(message: "This MyHyundai account has no cars.") }
            countChecks(adding: 1)
            let (status, found) = try await api.status(of: car)
            snapshot.status = status
            snapshot.name = car.name
            snapshot.odometer = car.odometer
            if let found { place = found; write(found, "place") }
            updateHome()
            if let place, let t = try? await api.outsideC(at: place) {
                snapshot.outsideC = t
                snapshot.outsideAt = Date()
            }
            snapshot.error = nil
        } catch {
            snapshot.error = error.localizedDescription
            // Trying a bad password again and again would lock the account.
            if (error as? BluelinkError)?.kind == .signIn {
                keychain.account = nil
                snapshot.signedIn = false
            }
        }
        snapshot.refreshingSince = nil
        snapshot.finishedAt = Date()
        busy = false
        publish()
        reloadWidgets()
    }

    /// Saves where the car is now as Home, so the widget can say "Parked · Home".
    func toggleHome() async {
        if home != nil {
            home = nil
            prefs.removeObject(forKey: "home")
        } else {
            guard let car, !busy else { return }
            busy = true
            defer { busy = false }
            do {
                if place == nil {
                    countChecks(adding: 1)
                    place = try await api.locate(car)
                    write(place, "place")
                }
                home = place
                write(home, "home")
                snapshot.error = nil
            } catch { snapshot.error = error.localizedDescription }
        }
        updateHome()
        publish()
        reloadWidgets()
    }

    private func updateHome() {
        snapshot.atHome = home.flatMap { h in place.map { $0.metres(to: h) < 150 } }
    }

    private func loadCars() async throws {
        let found = try await api.vehicles()
        guard !found.isEmpty else { throw BluelinkError(message: "This MyHyundai account has no cars.") }
        cars = found
        carsAt = Date()
        write(found, "cars")
        prefs.set(carsAt, forKey: "carsAt")
    }

    private func countChecks(adding n: Int) {
        let day = String(Int(Calendar.current.startOfDay(for: Date()).timeIntervalSince1970))
        checksToday = (prefs.string(forKey: "checksDay") == day ? prefs.integer(forKey: "checks") : 0) + n
        prefs.set(day, forKey: "checksDay")
        prefs.set(checksToday, forKey: "checks")
    }

    private func setOpenAtLogin(_ on: Bool) {
        do { if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() } }
        catch { snapshot.error = "Couldn't change Open at Login: \(error.localizedDescription)" }
    }

    private func publish() {
        do { try snapshot.save() } catch { snapshot.error = "Couldn't save for the widget: \(error.localizedDescription)" }
    }
    private func reloadWidgets() { WidgetCenter.shared.reloadTimelines(ofKind: Snapshot.widgetKind) }
    private static func read<T: Decodable>(_ key: String) -> T? {
        UserDefaults.standard.data(forKey: key).flatMap { try? JSONDecoder().decode(T.self, from: $0) }
    }
    private func write<T: Encodable>(_ value: T, _ key: String) { prefs.set(try? JSONEncoder().encode(value), forKey: key) }
}
