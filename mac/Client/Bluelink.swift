import Foundation

struct Account: Codable {
    var username: String
    var password: String
    var accessToken: String?
    var refreshToken: String?
    var expiresAt: Date?
}

protocol AccountStore: AnyObject {
    var account: Account? { get set }
}

struct Vehicle: Codable, Equatable, Identifiable {
    var id: String
    var name: String
    var vin: String
    var generation: String
    var odometer: Double?
}

struct Place: Codable, Equatable {
    var lat: Double
    var lon: Double

    func metres(to o: Place) -> Double {
        let r = Double.pi / 180
        let a = pow(sin((o.lat - lat) * r / 2), 2) + cos(lat * r) * cos(o.lat * r) * pow(sin((o.lon - lon) * r / 2), 2)
        return 2 * 6_371_000 * asin(sqrt(a))
    }
}

struct BluelinkError: LocalizedError {
    enum Kind { case signIn, other }
    var kind: Kind = .other
    var code = ""
    var message: String
    var errorDescription: String? { message }
}

/// Reads from Hyundai USA Bluelink. A Swift version of the reading half of UsaBluelinkClient.kt;
/// it has no commands, so nothing here can lock, unlock or start the car.
final class Bluelink {
    // Public credentials of the official app, the same ones UsaBluelinkClient.kt uses.
    private static let common = [
        "Content-Type": "application/json",
        "client_id": "m66129Bb-em93-SPAHYN-bZ91-am4540zp19920",
        "clientSecret": "v558o935-6nne-423i-baa8",
        "appId": "14d5efbe-c194-4a5c-af66-e0ba8c8f4c80",
        "deviceType": "Android", "from": "SPA", "to": "ISS",
        "language": "0", "brandIndicator": "H", "encryptFlag": "false",
    ]
    private static let host = "https://api.telematics.hyundaiusa.com"

    private let store: AccountStore
    private let session: URLSession

    init(store: AccountStore, session: URLSession? = nil) {
        self.store = store
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 60
        self.session = session ?? URLSession(configuration: c)
    }

    // MARK: Requests

    private func request(_ method: String, _ path: String, body: [String: String]? = nil, headers: [String: String] = [:]) async throws -> Json {
        guard let url = URL(string: Self.host + path) else { throw BluelinkError(message: "Bad address") }
        var r = URLRequest(url: url)
        r.httpMethod = method
        for (k, v) in Self.common.merging(headers, uniquingKeysWith: { $1 }) { r.setValue(v, forHTTPHeaderField: k) }
        r.setValue(String(TimeZone.current.secondsFromGMT() / 3600), forHTTPHeaderField: "offset")
        if let body { r.httpBody = try JSONSerialization.data(withJSONObject: body) }
        let (data, response) = try await session.data(for: r)
        let json = Json(data: data)
        if let code = json["errorCode"].string, !code.isEmpty, code != "0" {
            let text = json["errorMessage"].string ?? json["errorSubMessage"].string ?? "Request failed"
            throw BluelinkError(code: code, message: code == "502" ? "Hyundai's server had a temporary problem. Try again." : text)
        }
        let http = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(http) else {
            throw BluelinkError(code: String(http), message: http == 429
                ? "Hyundai is limiting requests for this account. Try again later." : "Hyundai request failed (HTTP \(http))")
        }
        return json
    }

    // MARK: Signing in

    func signIn(username: String, password: String) async throws {
        let reply: Json
        do {
            reply = try await request("POST", "/v2/ac/oauth/token", body: ["username": username, "password": password])
        } catch let e as BluelinkError {
            switch e.code {
            case "400", "401": throw BluelinkError(kind: .signIn, code: e.code, message: "Wrong email or password for MyHyundai.")
            case "403": throw BluelinkError(kind: .signIn, code: e.code, message: "This MyHyundai account is locked. Unlock it in the official app, then sign in here.")
            case "429": throw BluelinkError(code: e.code, message: "Too many sign-in attempts. Wait a while and try again.")
            default: throw e
            }
        }
        if !(reply["otpKey"].raw == nil) {
            throw BluelinkError(kind: .signIn, message: "Hyundai wants a one-time verification. Sign in once in the official MyHyundai app, then try here.")
        }
        try save(reply, for: Account(username: username, password: password))
    }

    private func save(_ reply: Json, for account: Account) throws {
        guard let token = reply["access_token"].string else {
            throw BluelinkError(message: "Hyundai's sign-in reply had no access token.")
        }
        var a = account
        a.accessToken = token
        a.refreshToken = reply["refresh_token"].string ?? a.refreshToken
        a.expiresAt = Date().addingTimeInterval((reply["expires_in"].double ?? 1800) - 60)
        store.account = a
    }

    private func renew() async throws {
        guard let a = store.account else { throw BluelinkError(kind: .signIn, message: "Not signed in.") }
        guard let refresh = a.refreshToken else { return try await signIn(username: a.username, password: a.password) }
        do {
            // The US endpoint wants all four fields, password included.
            let reply = try await request("POST", "/v2/ac/oauth/token", body: [
                "username": a.username, "password": a.password, "grant_type": "refresh_token", "refresh_token": refresh,
            ])
            try save(reply, for: a)
        } catch let e as BluelinkError where ["400", "401", "403", "invalid_grant", "invalid_token"].contains(e.code) {
            try await signIn(username: a.username, password: a.password)
        }
    }

    private func authed(_ path: String, vehicle: Vehicle? = nil, extra: [String: String] = [:]) async throws -> Json {
        if store.account?.accessToken == nil || (store.account?.expiresAt ?? .distantPast) <= Date() { try await renew() }
        func send() async throws -> Json {
            guard let a = store.account, let token = a.accessToken else { throw BluelinkError(kind: .signIn, message: "Not signed in.") }
            var h = ["username": a.username, "accessToken": token, "access_token": token]
            if let v = vehicle {
                h.merge(["registrationId": v.id, "gen": v.generation, "vin": v.vin, "APPCLOUD-VIN": v.vin]) { $1 }
            }
            return try await request("GET", path, headers: h.merging(extra) { $1 })
        }
        do { return try await send() } catch let e as BluelinkError where e.code == "401" {
            try await renew()
            return try await send()
        }
    }

    // MARK: Reading

    func vehicles() async throws -> [Vehicle] {
        let user = (store.account?.username ?? "").addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? ""
        let reply = try await authed("/ac/v2/enrollment/details/\(user)")
        return reply["enrolledVehicleDetails"].array.map { $0["vehicleDetails"] }.compactMap { d in
            guard d["enrollmentStatus"].string != "CANCELLED", let id = d["regid"].string else { return nil }
            let nick = d["nickName"].string ?? ""
            return Vehicle(id: id, name: nick.isEmpty ? d["modelCode"].string ?? "IONIQ 5" : nick, vin: d["vin"].string ?? "",
                           generation: d["vehicleGeneration"].string ?? "2", odometer: d["odometer"].double)
        }
    }

    /// Bluelink's stored copy of the status. REFRESH stays false, so this never wakes the car.
    func status(of v: Vehicle) async throws -> (CarStatus, Place?) {
        let reply = try await authed("/ac/v2/rcs/rvs/vehicleStatus", vehicle: v, extra: ["REFRESH": "false"])
        let s = reply["vehicleStatus"].isObject ? reply["vehicleStatus"] : reply
        let status = CarStatus(s)
        guard status.battery != nil || status.locked != nil else {
            throw BluelinkError(message: "Hyundai answered without any car status. Try again later.")
        }
        let places = [s["coord"], s["vehicleLocation.coord"], s["vehicleLocation"], reply["locationAccessInfo.coord"], reply["locationAccessInfo"]]
        return (status, places.lazy.compactMap(Self.place).first)
    }

    /// Asks Hyundai where the car is. Strictly rate-limited, so only on request.
    func locate(_ v: Vehicle) async throws -> Place {
        let reply = try await authed("/ac/v2/rcs/rfc/findMyCar", vehicle: v)
        guard let p = Self.place(reply["coord"]) ?? Self.place(reply) else {
            throw BluelinkError(message: "Hyundai didn't return a location. Try again in a bit.")
        }
        return p
    }

    /// Hyundai answers (0, 0) when it has no position to give.
    private static func place(_ j: Json) -> Place? {
        guard let lat = j["lat"].double ?? j["latitude"].double,
              let lon = j["lon"].double ?? j["lng"].double ?? j["longitude"].double, lat != 0 || lon != 0 else { return nil }
        return Place(lat: lat, lon: lon)
    }

    /// Open-Meteo, with the position rounded to about a kilometre as the Android app does.
    func outsideC(at p: Place) async throws -> Double? {
        let q = String(format: "latitude=%.2f&longitude=%.2f&current=temperature_2m", locale: Locale(identifier: "en_US_POSIX"), p.lat, p.lon)
        let (data, _) = try await session.data(from: URL(string: "https://api.open-meteo.com/v1/forecast?\(q)")!)
        return Json(data: data)["current.temperature_2m"].double
    }
}
