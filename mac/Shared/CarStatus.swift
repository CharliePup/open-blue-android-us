import Foundation

/// What the widget shows from a Bluelink USA status. Mirrors StatusModel.kt and
/// UsaBluelinkClient.translateStatus in the Android app; nil where the car didn't report.
struct CarStatus: Codable, Equatable {
    var battery: Int?
    var range: Double?
    var rangeIsMiles = true
    var charging = false
    var pluggedIn = false
    var fastCharging = false
    var chargeMinutesLeft: Int?
    var chargeKw: Double?
    var limitAC: Int?
    var limitDC: Int?
    var locked: Bool?
    var openDoors: [String] = []
    var openWindows: [String] = []
    var trunkOpen = false
    var frunkOpen = false
    var climateOn = false
    var setTempF: Double?
    var battery12v: Int?
    var tireWarning = false
    var odometer: Double?
    var driving = false
    var updatedAt: Date?

    private static let corners = [("front left", "frontLeft"), ("front right", "frontRight"),
                                  ("rear left", "backLeft"), ("rear right", "backRight")]

    init() {}

    /// `s` is the "vehicleStatus" object.
    init(_ s: Json) {
        let ev = s["evStatus"]
        let fuel = ev["drvDistance.0.rangeByFuel"]
        battery = ev["batteryStatus"].int
        range = fuel["totalAvailableRange.value"].double ?? fuel["evModeRange.value"].double ?? s["dte.value"].double
        // Unit 3 is miles, 1 is km.
        rangeIsMiles = (fuel["totalAvailableRange.unit"].int ?? s["dte.unit"].int) == 3
        charging = ev["batteryCharge"].bool == true
        let plug = ev["batteryPlugin"].int ?? 0
        pluggedIn = plug != 0
        // plugType 0 = DC fast charging, 1 = AC (Level 2).
        let limits = ev["reservChargeInfos.targetSOClist"].array
        func limit(_ type: Int) -> Int? { limits.first { $0["plugType"].int == type }?["targetSOClevel"].int }
        limitAC = limit(1)
        limitDC = limit(0)
        fastCharging = charging && plug == 1 && limitDC != nil
        if charging {
            chargeKw = ["realTimePower", "batteryStndChrgPower", "batteryFstChrgPower"]
                .lazy.compactMap { ev[$0].double }.first { $0 > 0 }
        }
        // While charging, US cars leave "atc" at 0 and fill in the estimate for the charger in
        // use: etc1 fast (DC), etc2 a household outlet, etc3 a Level 2 charger.
        let estimate = plug == 1 ? "etc1" : (chargeKw.map { $0 < 2.5 } ?? false) ? "etc2" : "etc3"
        func positive(_ n: Int?) -> Int? { n.flatMap { $0 > 0 ? $0 : nil } }
        chargeMinutesLeft = positive(ev["remainTime2.atc.value"].int)
            ?? (charging ? positive(ev["remainTime2.\(estimate).value"].int) : nil)

        locked = s["doorLock"].bool
        if locked == nil {
            switch s["doorLockStatus"].string?.uppercased() {
            case "TRUE", "LOCKED", "1": locked = true
            case "FALSE", "UNLOCKED", "0": locked = false
            default: break
            }
        }
        openDoors = Self.corners.filter { s["doorOpen.\($0.1)"].bool == true }.map(\.0)
        openWindows = Self.corners.filter { s["windowOpen.\($0.1)"].bool == true }.map(\.0)
        trunkOpen = s["trunkOpen"].bool == true
        frunkOpen = s["hoodOpen"].bool == true
        climateOn = s["airCtrlOn"].bool == true
        switch s["airTemp.value"].string?.uppercased() {
        case "LO": setTempF = 62
        case "HI": setTempF = 82
        case let v: setTempF = v.flatMap(Double.init)
        }
        battery12v = s["battery.batSoc"].int
        tireWarning = ["All", "FrontLeft", "FrontRight", "RearLeft", "RearRight"].contains {
            s["tirePressureLamp.tirePressureWarningLamp\($0)"].bool == true
        } || s["tirePressureLamp.tirePressureLampAll"].bool == true
        odometer = (s["odometer"].double ?? s["odometer.value"].double).flatMap { $0 > 0 ? $0 : nil }
        driving = s["engine"].bool == true && !climateOn
        updatedAt = (s["dateTime"].string ?? s["lastStatusDate"].string).flatMap(Self.parseDate)
    }

    /// "2026-12-22T15:42:10Z" or "20261222154210", both in UTC.
    static func parseDate(_ raw: String) -> Date? {
        let digits = raw.filter(\.isNumber)
        guard digits.count >= 14 else { return nil }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyyMMddHHmmss"
        return f.date(from: String(digits.prefix(14)))
    }
}
