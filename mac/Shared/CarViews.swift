import SwiftUI
import WidgetKit

/// The three widget layouts. `refresh` is the button, supplied by the widget.
struct SmallCar<R: View>: View {
    let d: Display
    @ViewBuilder let refresh: () -> R

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 4) {
                Text(d.name).font(.system(size: 12, weight: .medium)).foregroundStyle(.secondary).lineLimit(1)
                Spacer(minLength: 0)
                refresh()
            }
            Spacer(minLength: 0)
            BatteryText(d: d, size: 36)
            HStack(spacing: 5) {
                if let r = d.range { Text("\(r.number) \(r.unit)").font(.system(size: 13)).foregroundStyle(.secondary) }
                Spacer(minLength: 0)
                LockIcon(locked: d.locked).font(.system(size: 13))
            }
            .padding(.bottom, 8)
            BatteryBar(d: d).frame(height: 8)
            Text(d.failed ? d.line : d.updated.map { "Updated \($0)" } ?? d.line)
                .font(.system(size: 10)).foregroundStyle(d.failed ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
                .lineLimit(1).minimumScaleFactor(0.8).padding(.top, 6)
        }
    }
}

struct MediumCar<R: View>: View {
    let d: Display
    @ViewBuilder let refresh: () -> R

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 10) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(d.name).font(.system(size: 12, weight: .medium)).foregroundStyle(.secondary).lineLimit(1)
                    HStack(alignment: .firstTextBaseline, spacing: 7) {
                        BatteryText(d: d, size: 32)
                        if let r = d.range { Text("\(r.number) \(r.unit)").font(.system(size: 14)).foregroundStyle(.secondary) }
                    }
                    .lineLimit(1).fixedSize()
                    StatusLine(d: d)
                }
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 4) {
                    refresh()
                    CarPicture().frame(maxWidth: 136)
                }
            }
            Spacer(minLength: 4)
            BatteryBar(d: d).frame(height: 8)
            HStack(spacing: 12) {
                HStack(spacing: 4) { LockIcon(locked: d.locked); Text(d.locked == nil ? "Unknown" : d.locked! ? "Locked" : "Unlocked") }
                if let v = d.battery12v { Fact(icon: "minus.plus.batteryblock", text: "\(v)%", alert: v < 40) }
                if let t = d.outside { Fact(icon: "thermometer.medium", text: t) }
                Spacer(minLength: 0)
                if let u = d.updated { Text("Updated \(u)").foregroundStyle(.secondary) }
            }
            .font(.system(size: 11)).lineLimit(1).padding(.top, 8)
        }
    }
}

struct LargeCar<R: View>: View {
    let d: Display
    @ViewBuilder let refresh: () -> R

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(d.name).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                    Text(d.place).font(.system(size: 12)).foregroundStyle(.secondary)
                }
                Spacer()
                refresh()
            }
            CarPicture().frame(maxWidth: .infinity).frame(maxHeight: 104).padding(.vertical, 6)
            HStack(alignment: .firstTextBaseline) {
                BatteryText(d: d, size: 34)
                Spacer()
                if let r = d.range {
                    Text(r.number).font(.system(size: 34, weight: .semibold, design: .rounded))
                        + Text(" \(r.unit)").font(.system(size: 15)).foregroundColor(.secondary)
                }
            }
            .lineLimit(1)
            BatteryBar(d: d).frame(height: 12).padding(.top, 2)
            HStack {
                if d.charging || d.failed { StatusLine(d: d) }
                Spacer(minLength: 0)
                if let l = d.limit { Text("Charge limit \(l)%").foregroundStyle(.secondary) }
            }
            .font(.system(size: 11)).lineLimit(1).padding(.top, 5)
            Divider().padding(.vertical, 8)
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 7) {
                    // Most urgent first; there's room for four.
                    ForEach(d.details.prefix(4), id: \.self) { Fact(icon: $0.icon, text: $0.text, alert: $0.alert) }
                }
                Spacer(minLength: 0)
                VStack(alignment: .leading, spacing: 7) {
                    if let v = d.battery12v { Fact(icon: "minus.plus.batteryblock", text: "12V \(v)%", alert: v < 40) }
                    if let o = d.odometer { Fact(icon: "gauge.with.dots.needle.50percent", text: o) }
                    if let t = d.outside { Fact(icon: "thermometer.medium", text: "\(t) outside") }
                    if let u = d.updated { Fact(icon: "clock", text: u) }
                }
                .fixedSize()
            }
            .font(.system(size: 12))
            Spacer(minLength: 0)
        }
    }
}

struct SignedOut: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Image(systemName: "car.side.fill").font(.title2).foregroundStyle(.secondary)
            Spacer(minLength: 0)
            Text("My IONIQ 5").font(.headline)
            Text("Click to sign in and see your car here").font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

private struct BatteryText: View {
    let d: Display
    let size: CGFloat
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 3) {
            Text(d.battery.map { "\($0)%" } ?? "–").font(.system(size: size, weight: .semibold, design: .rounded))
            if d.charging { Image(systemName: "bolt.fill").font(.system(size: size * 0.45)).foregroundStyle(.green) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Battery \(d.battery.map { "\($0) percent" } ?? "unknown")\(d.charging ? ", charging" : "")")
    }
}

private struct StatusLine: View {
    let d: Display
    var body: some View {
        Text(d.line).font(.system(size: 12)).lineLimit(1).minimumScaleFactor(0.75)
            .foregroundStyle(d.failed ? AnyShapeStyle(.red) : d.charging ? AnyShapeStyle(.green) : AnyShapeStyle(.secondary))
    }
}

private struct LockIcon: View {
    let locked: Bool?
    var body: some View {
        Image(systemName: locked == nil ? "lock.slash" : locked! ? "lock.fill" : "lock.open.fill")
            .foregroundStyle(locked == false ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
            .accessibilityLabel(locked == nil ? "Lock state unknown" : locked! ? "Locked" : "Unlocked")
    }
}

private struct Fact: View {
    let icon: String
    let text: String
    var alert = false
    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: icon).foregroundStyle(alert ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary)).frame(width: 15)
            Text(text).foregroundStyle(alert ? AnyShapeStyle(.red) : AnyShapeStyle(.primary)).lineLimit(1).minimumScaleFactor(0.8)
        }
    }
}

/// The charge, with a tick at the charge limit.
private struct BatteryBar: View {
    let d: Display
    private var color: Color {
        guard let b = d.battery else { return .gray }
        return d.charging ? .green : b <= 10 ? .red : b <= 20 ? .orange : .blue
    }
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(.quaternary)
                Capsule().fill(color.gradient)
                    .frame(width: max(g.size.height, g.size.width * CGFloat(min(max(d.battery ?? 0, 0), 100)) / 100))
                    .opacity(d.battery == nil ? 0 : 1)
                if let l = d.limit, (1...99).contains(l) {
                    Capsule().fill(.primary.opacity(0.6)).frame(width: 2)
                        .padding(.vertical, 1.5).offset(x: g.size.width * CGFloat(l) / 100 - 1)
                }
            }
        }
        .accessibilityHidden(true)
    }
}

/// macOS dims desktop widgets to one colour while a window is in front, and then keeps only each
/// pixel's opacity. car-mono.png is white with the car's shading in its opacity, so it still
/// looks like the car there instead of a solid silhouette.
struct CarPicture: View {
    @Environment(\.widgetRenderingMode) private var mode
    static let image = load("car")
    static let mono = load("car-mono")

    private static func load(_ name: String) -> NSImage? {
        let url = Bundle.main.url(forResource: name, withExtension: "png")
            ?? ProcessInfo.processInfo.environment["CAR_PNG"].map {
                URL(fileURLWithPath: $0).deletingLastPathComponent().appendingPathComponent(name + ".png")
            }
        return url.flatMap(NSImage.init(contentsOf:))
    }
    var body: some View {
        if let i = mode == .fullColor ? Self.image : Self.mono ?? Self.image {
            Image(nsImage: i).resizable().scaledToFit().accessibilityHidden(true)
        }
    }
}
