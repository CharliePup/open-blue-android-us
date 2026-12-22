import Foundation

struct Units {
    var miles: Bool
    var fahrenheit: Bool

    static var current: Units {
        let s = Locale.current.measurementSystem
        return Units(miles: s != .metric, fahrenheit: s == .us)
    }

    func distance(_ value: Double, isMiles: Bool) -> (number: String, unit: String) {
        let shown = isMiles == miles ? value : miles ? value / 1.609344 : value * 1.609344
        return (Int(shown.rounded()).formatted(), miles ? "mi" : "km")
    }
    func temp(celsius c: Double) -> String { "\(Int((fahrenheit ? c * 9 / 5 + 32 : c).rounded()))°" }
}

/// Words and numbers for the widget at one moment. Follows WidgetData.load in CarWidget.kt.
struct Display {
    struct Detail: Hashable { var text: String; var icon: String; var alert = false }

    /// Remote climate runs at most 30 minutes, so an older report can't still mean "on".
    static let climateLife: TimeInterval = 35 * 60

    let signedIn: Bool
    let name: String
    let battery: Int?
    let range: (number: String, unit: String)?
    let charging: Bool
    let limit: Int?
    let power: String?
    let line: String
    let locked: Bool?
    let battery12v: Int?
    let odometer: String?
    let outside: String?
    let place: String
    let updated: String?
    let details: [Detail]
    let failed: Bool

    init(_ s: Snapshot, now: Date = .now, units: Units = .current) {
        let st = s.status
        signedIn = s.signedIn
        name = s.name
        battery = st?.battery
        range = st?.range.map { units.distance($0, isMiles: st!.rangeIsMiles) }
        battery12v = st?.battery12v
        locked = st?.locked
        failed = s.error != nil
        updated = st?.updatedAt.map { Self.when($0, now: now) }
        outside = s.outsideAt.flatMap { now.timeIntervalSince($0) < 3 * 3600 ? s.outsideC : nil }.map(units.temp)
        odometer = [s.odometer, st?.odometer].compactMap { $0 }.max().map {
            let d = units.distance($0, isMiles: true); return "\(d.number) \(d.unit)"
        }
        place = [st?.driving == true ? "Driving" : "Parked",
                 st?.driving != true && s.atHome == true ? "Home" : nil].compactMap { $0 }.joined(separator: " · ")
        limit = st?.fastCharging == true ? st?.limitDC : st?.limitAC

        // Nothing refreshes by itself, so a charge that should have ended is no longer "charging".
        let ended = Self.chargeEnd(st).map { now >= $0 } ?? false
        charging = st?.charging == true && !ended
        power = charging ? st?.chargeKw.map(Self.power) : nil
        let climateOn = st?.climateOn == true && (st?.updatedAt.map { now.timeIntervalSince($0) < Self.climateLife } ?? true)

        if s.error != nil { line = "Refresh failed" }
        else if st == nil { line = "Click refresh to load the car" }
        else if charging {
            line = (["Charging" + (power.map { " \($0)" } ?? "")] + [st?.chargeMinutesLeft.map { "\(Self.minutes($0)) left" }].compactMap { $0 })
                .joined(separator: ", ")
        }
        else if st?.charging == true { line = "Was charging at \(updated ?? "last check")" }
        else if climateOn { line = "Climate on" }
        else { line = place }

        var d: [Detail] = []
        if let st {
            let open = st.openDoors.map { "\($0) door" } + st.openWindows.map { "\($0) window" }
                + (st.trunkOpen ? ["trunk"] : []) + (st.frunkOpen ? ["frunk"] : [])
            if !open.isEmpty { d.append(.init(text: "Open: " + open.joined(separator: ", "), icon: "exclamationmark.triangle.fill", alert: true)) }
            if st.locked == false { d.append(.init(text: "Unlocked", icon: "lock.open.fill", alert: true)) }
            if st.tireWarning { d.append(.init(text: "Tire pressure low", icon: "exclamationmark.tirepressure", alert: true)) }
            if climateOn {
                let t = st.setTempF.map { " · " + units.temp(celsius: ($0 - 32) * 5 / 9) } ?? ""
                d.append(.init(text: "Climate on" + t, icon: "fan.fill"))
            }
            if st.pluggedIn && !charging { d.append(.init(text: "Plugged in", icon: "powerplug.fill")) }
            if st.locked == true { d.append(.init(text: open.isEmpty ? "Locked · all closed" : "Locked", icon: "lock.fill")) }
            if !st.tireWarning { d.append(.init(text: "Tires OK", icon: "checkmark.circle")) }
            let limits = [st.limitAC.map { "AC \($0)%" }, st.limitDC.map { "DC \($0)%" }].compactMap { $0 }
            if !limits.isEmpty { d.append(.init(text: "Limit " + limits.joined(separator: " · "), icon: "bolt.badge.checkmark")) }
        }
        details = d
    }

    /// Moments when the same snapshot starts to read differently, for the widget's timeline.
    static func changes(_ s: Snapshot, after now: Date) -> [Date] {
        var out = [Calendar.current.nextDate(after: now, matching: DateComponents(hour: 0, minute: 0), matchingPolicy: .nextTime)]
        if s.status?.climateOn == true { out.append(s.status?.updatedAt?.addingTimeInterval(climateLife)) }
        out.append(chargeEnd(s.status))
        out.append(s.outsideAt?.addingTimeInterval(3 * 3600))
        return out.compactMap { $0 }.filter { $0 > now }.sorted()
    }

    private static func chargeEnd(_ st: CarStatus?) -> Date? {
        guard let st, st.charging, let m = st.chargeMinutesLeft, let at = st.updatedAt else { return nil }
        return at.addingTimeInterval(Double(m) * 60)
    }
    static func power(_ kw: Double) -> String { kw < 20 ? String(format: "%.1f kW", kw) : "\(Int(kw.rounded())) kW" }
    static func minutes(_ m: Int) -> String { m < 60 ? "\(m) min" : "\(m / 60) h \(m % 60) min" }
    static func when(_ d: Date, now: Date) -> String {
        Calendar.current.isDate(d, inSameDayAs: now)
            ? d.formatted(date: .omitted, time: .shortened)
            : d.formatted(.dateTime.month(.abbreviated).day())
    }
}
