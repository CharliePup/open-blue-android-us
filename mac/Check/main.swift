// Checks the status reading and the sign-in rules against made-up replies, then draws each widget
// size to PNGs. Usage: CAR_PNG=Resources/car.png Check <output folder>
import AppKit
import SwiftUI

var failures = 0
func expect(_ ok: Bool, _ what: String) { print(ok ? "ok    \(what)" : "FAIL  \(what)"); if !ok { failures += 1 } }

func usStatus(charging: Bool, extra: String = "") -> String {
    """
    {"vehicleStatus":{"dateTime":"2026-12-22T20:42:10Z","doorLockStatus":"true","airCtrlOn":false,"engine":false,
    "doorOpen":{"frontLeft":0,"frontRight":0,"backLeft":0,"backRight":0},"trunkOpen":false,"hoodOpen":false,
    "airTemp":{"value":"72","unit":1},"battery":{"batSoc":89},
    "tirePressureLamp":{"tirePressureWarningLampAll":"0","tirePressureWarningLampFrontLeft":0},
    "evStatus":{"batteryCharge":\(charging),"batteryStatus":62,"batteryPlugin":\(charging ? 2 : 0),"batteryStndChrgPower":\(charging ? 7.5 : 0),
    "remainTime2":{"atc":{"value":0},"etc1":{"value":18},"etc2":{"value":1500},"etc3":{"value":95}},
    "drvDistance":[{"rangeByFuel":{"totalAvailableRange":{"value":192.0,"unit":3}}}],
    "reservChargeInfos":{"targetSOClist":[{"plugType":0,"targetSOClevel":90},{"plugType":1,"targetSOClevel":80}]}},
    "vehicleLocation":{"coord":{"lat":40.0,"lon":-75.0}}\(extra)}}
    """
}

// MARK: Status

let us = Units(miles: true, fahrenheit: true)
let at = CarStatus.parseDate("2026-12-22T20:42:10Z")!
let charging = CarStatus(Json(data: Data(usStatus(charging: true).utf8))["vehicleStatus"])
expect(at.timeIntervalSince1970 == 1797972130, "time is read as UTC")
expect(charging.battery == 62 && charging.range == 192 && charging.rangeIsMiles, "battery and range")
expect(charging.locked == true, "doorLockStatus as text")
expect(charging.chargeMinutesLeft == 95 && charging.chargeKw == 7.5, "Level 2 estimate and power")
expect(charging.limitAC == 80 && charging.limitDC == 90 && !charging.fastCharging, "charge limits")
expect(!charging.tireWarning && charging.battery12v == 89, "tires and 12V")
var snap = Snapshot(signedIn: true, name: "IONIQ 5", status: charging, odometer: 3412.4, outsideC: 3.3, outsideAt: at, atHome: true)
var d = Display(snap, now: at.addingTimeInterval(60), units: us)
expect(d.line == "Charging 7.5 kW, 1 h 35 min left" && d.limit == 80, "charging line")
expect(d.outside == "38°" && d.odometer == "3,412 mi" && d.place == "Parked · Home", "outside, odometer, place")
d = Display(snap, now: at.addingTimeInterval(96 * 60), units: us)
expect(!d.charging && d.line.hasPrefix("Was charging"), "an old report stops saying it's charging")
var open = CarStatus(Json(data: Data(usStatus(charging: false).utf8))["vehicleStatus"])
open.locked = false; open.openDoors = ["rear left"]; open.tireWarning = true; open.climateOn = true; open.setTempF = 72
expect(Display(Snapshot(signedIn: true, status: open), now: at, units: us).details.prefix(3).allSatisfy(\.alert), "alerts come first")
expect(Display(Snapshot(signedIn: true, status: open), now: at, units: us).details.contains { $0.text == "Climate on · 72°" }, "climate while recent")
expect(!Display(Snapshot(signedIn: true, status: open), now: at.addingTimeInterval(3600), units: us).details.contains { $0.icon == "fan.fill" }, "climate off after 35 min")
expect(Display.changes(snap, after: at).first == at.addingTimeInterval(95 * 60), "timeline redraws when charging should end")
let round = try JSONDecoder().decode(Snapshot.self, from: JSONEncoder().encode(snap))
expect(round == snap, "snapshot survives saving")

// MARK: Bluelink client, against a pretend server

final class Server: URLProtocol {
    static var log: [URLRequest] = []
    static var answer: (URLRequest, Int) -> (Int, String) = { _, _ in (500, "") }
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        Self.log.append(request)
        let n = Self.log.filter { $0.url?.path == request.url?.path }.count
        let (code, body) = Self.answer(request, n)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: code, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
final class Memory: AccountStore { var account: Account? }

let config = URLSessionConfiguration.ephemeral
config.protocolClasses = [Server.self]
let store = Memory()
let api = Bluelink(store: store, session: URLSession(configuration: config))
let token = #"{"access_token":"A","refresh_token":"R","expires_in":"1799"}"#
func calls(_ part: String) -> Int { Server.log.filter { $0.url!.path.contains(part) }.count }

Server.answer = { r, n in
    let p = r.url!.path
    if p.contains("oauth") { return (200, token) }
    if p.contains("enrollment") {
        return (200, #"{"enrolledVehicleDetails":[{"vehicleDetails":{"regid":"X","enrollmentStatus":"CANCELLED"}},{"vehicleDetails":{"regid":"H1","nickName":"","modelCode":"IONIQ 5","vin":"TESTVIN","vehicleGeneration":"3","odometer":"3412","evStatus":"E"}}]}"#)
    }
    if p.contains("vehicleStatus") { return n == 1 ? (401, "{}") : (200, usStatus(charging: true)) }
    return (404, "")
}
try await api.signIn(username: "a@b.c", password: "p")
expect(store.account?.accessToken == "A", "sign-in keeps the token")
let cars = try await api.vehicles()
expect(cars == [Vehicle(id: "H1", name: "IONIQ 5", vin: "TESTVIN", generation: "3", odometer: 3412)], "car list skips cancelled cars")
let (st, place) = try await api.status(of: cars[0])
expect(st.battery == 62 && place == Place(lat: 40, lon: -75), "status and position")
expect(calls("oauth") == 2 && calls("vehicleStatus") == 2, "a refused token is renewed once")
let sent = Server.log.last!
expect(sent.value(forHTTPHeaderField: "REFRESH") == "false" && sent.value(forHTTPHeaderField: "gen") == "3"
    && sent.value(forHTTPHeaderField: "registrationId") == "H1", "status asks for the stored copy")
expect(Server.log.allSatisfy { $0.httpMethod == "GET" || $0.url!.path.contains("oauth") }, "nothing but sign-in is ever posted")

Server.log = []
store.account?.expiresAt = .distantPast
Server.answer = { r, _ in r.url!.path.contains("oauth") ? (400, #"{"error":"invalid_grant"}"#) : (200, "{}") }
do { _ = try await api.status(of: cars[0]); expect(false, "a changed password is reported") }
catch { expect((error as? BluelinkError)?.kind == .signIn && calls("oauth") == 2, "a changed password stops after one retry") }

// MARK: Pictures

let out = URL(fileURLWithPath: CommandLine.arguments.dropFirst().first ?? "shots")
try FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)

@MainActor func draw(_ name: String, _ view: some View, _ w: CGFloat, _ h: CGFloat, _ scheme: ColorScheme) {
    let framed = view.padding(16).frame(width: w, height: h)
        .background(scheme == .dark ? Color(white: 0.12) : .white)
        .clipShape(RoundedRectangle(cornerRadius: 20)).padding(12)
        .background(Color(white: 0.5)).environment(\.colorScheme, scheme)
    let r = ImageRenderer(content: framed)
    r.scale = 2
    guard let cg = r.cgImage, let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) else {
        return expect(false, "draw \(name)")
    }
    try? png.write(to: out.appendingPathComponent("\(name).png"))
}
struct Dot: View { var body: some View { Image(systemName: "arrow.clockwise").font(.system(size: 12, weight: .semibold)).foregroundStyle(.secondary).frame(width: 20, height: 18) } }

await MainActor.run {
    expect(CarPicture.image != nil && CarPicture.mono != nil, "car pictures load")
    var parked = snap
    parked.status = CarStatus(Json(data: Data(usStatus(charging: false).utf8))["vehicleStatus"])
    var alarm = snap
    open.battery = 9; open.range = 24; open.openWindows = ["front right"]
    alarm.status = open; alarm.name = "Charlie's IONIQ 5 Limited"; alarm.odometer = 123_456
    var failed = parked
    failed.error = "x"
    for (name, s, scheme) in [("charging", snap, ColorScheme.light), ("parked", parked, .dark), ("alerts", alarm, .light), ("failed", failed, .dark)] {
        let d = Display(s, now: at.addingTimeInterval(60), units: us)
        draw("\(name)-small", SmallCar(d: d) { Dot() }, 164, 164, scheme)
        draw("\(name)-medium", MediumCar(d: d) { Dot() }, 344, 164, scheme)
        draw("\(name)-large", LargeCar(d: d) { Dot() }, 344, 376, scheme)
    }
}
print(failures == 0 ? "All checks passed" : "\(failures) checks failed")
exit(failures == 0 ? 0 : 1)
