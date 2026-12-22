import Foundation

/// Reads values out of Bluelink's replies by dotted path ("evStatus.drvDistance.0.type").
/// Numbers and flags sometimes arrive as strings, and flags sometimes as 0/1.
struct Json {
    let raw: Any?

    init(_ raw: Any?) { self.raw = raw }
    init(data: Data) { raw = try? JSONSerialization.jsonObject(with: data) }

    var isObject: Bool { raw is [String: Any] }

    subscript(path: String) -> Json {
        var cur = raw
        for part in path.split(separator: ".") {
            if let o = cur as? [String: Any] { cur = o[String(part)] }
            else if let a = cur as? [Any], let i = Int(part), a.indices.contains(i) { cur = a[i] }
            else { return Json(nil) }
        }
        return Json(cur is NSNull ? nil : cur)
    }

    var string: String? {
        if let s = raw as? String { return s }
        return (raw as? NSNumber)?.stringValue
    }
    var double: Double? {
        if let n = raw as? NSNumber { return n.doubleValue }
        return (raw as? String).flatMap(Double.init)
    }
    var int: Int? { double.flatMap { $0.isFinite && abs($0) < 1e12 ? Int($0) : nil } }
    var bool: Bool? {
        if let n = raw as? NSNumber { return n.doubleValue != 0 }
        switch (raw as? String)?.lowercased() {
        case "true", "1": return true
        case "false", "0": return false
        default: return nil
        }
    }
    var array: [Json] { (raw as? [Any])?.map(Json.init) ?? [] }
}
