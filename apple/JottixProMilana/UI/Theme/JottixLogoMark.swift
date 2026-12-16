import SwiftUI

/// Cohesive Jottix brand emblem in SwiftUI Canvas.
struct JottixLogoMark: View {
    var size: CGFloat = 40

    var body: some View {
        Canvas { ctx, sz in
            let w = sz.width
            let h = sz.height
            let corner = w * 0.27
            let scale = w / 72.0

            func vx(_ x: CGFloat) -> CGFloat { ((x - 18.0) / 72.0) * w }
            func vy(_ y: CGFloat) -> CGFloat { ((y - 18.0) / 72.0) * h }

            let clipRect = Path(roundedRect: CGRect(x: 0, y: 0, width: w, height: h), cornerRadius: corner)
            ctx.drawLayer { layerCtx in
                layerCtx.clip(to: clipRect)

                // 1. Deep obsidian backdrop
                layerCtx.fill(
                    Path(CGRect(x: 0, y: 0, width: w, height: h)),
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xFF0E1118), Color(argb: 0xFF151B29), Color(argb: 0xFF1C2336)]),
                        startPoint: .zero,
                        endPoint: CGPoint(x: w, y: h)
                    )
                )

                // 2. Ambient studio blue/violet glow
                let g1Center = CGPoint(x: vx(60), y: vy(46))
                layerCtx.fill(
                    Path(CGRect(x: 0, y: 0, width: w, height: h)),
                    with: .radialGradient(
                        Gradient(colors: [Color(argb: 0x455B9BFF), Color(argb: 0x229B7BFF), .clear]),
                        center: g1Center,
                        startRadius: 0,
                        endRadius: 44 * scale
                    )
                )

                // 3. Warm chromatic bloom
                let g2Center = CGPoint(x: vx(38), y: vy(68))
                layerCtx.fill(
                    Path(CGRect(x: 0, y: 0, width: w, height: h)),
                    with: .radialGradient(
                        Gradient(colors: [Color(argb: 0x30FF7B9C), .clear]),
                        center: g2Center,
                        startRadius: 0,
                        endRadius: 32 * scale
                    )
                )

                // 4. Calligraphic J
                var jPath = Path()
                jPath.move(to: CGPoint(x: vx(54.0), y: vy(26.5)))
                jPath.addCurve(to: CGPoint(x: vx(57.5), y: vy(23.5)), control1: CGPoint(x: vx(54.0), y: vy(24.8)), control2: CGPoint(x: vx(55.5), y: vy(23.5)))
                jPath.addLine(to: CGPoint(x: vx(72.5), y: vy(23.5)))
                jPath.addCurve(to: CGPoint(x: vx(76.9), y: vy(28.6)), control1: CGPoint(x: vx(75.2), y: vy(23.5)), control2: CGPoint(x: vx(77.2), y: vy(25.8)))
                jPath.addLine(to: CGPoint(x: vx(74.2), y: vy(57.0)))
                jPath.addCurve(to: CGPoint(x: vx(49.2), y: vy(81.5)), control1: CGPoint(x: vx(72.8), y: vy(71.8)), control2: CGPoint(x: vx(63.0), y: vy(81.5)))
                jPath.addCurve(to: CGPoint(x: vx(28.8), y: vy(66.2)), control1: CGPoint(x: vx(38.6), y: vy(81.5)), control2: CGPoint(x: vx(30.8), y: vy(75.2)))
                jPath.addCurve(to: CGPoint(x: vx(32.4), y: vy(62.8)), control1: CGPoint(x: vx(28.3), y: vy(63.8)), control2: CGPoint(x: vx(30.2), y: vy(62.0)))
                jPath.addCurve(to: CGPoint(x: vx(47.4), y: vy(68.8)), control1: CGPoint(x: vx(36.8), y: vy(64.4)), control2: CGPoint(x: vx(40.5), y: vy(68.6)))
                jPath.addCurve(to: CGPoint(x: vx(61.8), y: vy(54.4)), control1: CGPoint(x: vx(55.6), y: vy(69.0)), control2: CGPoint(x: vx(60.8), y: vy(63.6)))
                jPath.addLine(to: CGPoint(x: vx(63.6), y: vy(34.5)))
                jPath.addLine(to: CGPoint(x: vx(57.5), y: vy(34.5)))
                jPath.addCurve(to: CGPoint(x: vx(54.0), y: vy(31.5)), control1: CGPoint(x: vx(55.5), y: vy(34.5)), control2: CGPoint(x: vx(54.0), y: vy(33.2)))
                jPath.closeSubpath()

                layerCtx.fill(
                    jPath,
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xFF5B9BFF), Color(argb: 0xFF9B7BFF), Color(argb: 0xFFFF7B9C)]),
                        startPoint: CGPoint(x: vx(76), y: vy(24)),
                        endPoint: CGPoint(x: vx(30), y: vy(80))
                    )
                )

                // 5. Specular nib highlight
                var nib = Path()
                nib.move(to: CGPoint(x: vx(71.6), y: vy(26.6)))
                nib.addCurve(to: CGPoint(x: vx(74.0), y: vy(29.3)), control1: CGPoint(x: vx(73.2), y: vy(26.6)), control2: CGPoint(x: vx(74.2), y: vy(27.7)))
                nib.addLine(to: CGPoint(x: vx(72.0), y: vy(51.2)))
                nib.addCurve(to: CGPoint(x: vx(69.8), y: vy(51.6)), control1: CGPoint(x: vx(71.9), y: vy(52.4)), control2: CGPoint(x: vx(70.3), y: vy(52.7)))
                nib.addLine(to: CGPoint(x: vx(69.0), y: vy(49.4)))
                nib.addLine(to: CGPoint(x: vx(70.7), y: vy(29.5)))
                nib.addCurve(to: CGPoint(x: vx(71.6), y: vy(26.6)), control1: CGPoint(x: vx(70.8), y: vy(28.0)), control2: CGPoint(x: vx(70.9), y: vy(26.6)))
                nib.closeSubpath()

                layerCtx.fill(
                    nib,
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xD9FFFFFF), Color(argb: 0x1AFFFFFF)]),
                        startPoint: CGPoint(x: vx(73), y: vy(26)),
                        endPoint: CGPoint(x: vx(70), y: vy(52))
                    )
                )

                // 6. Lower sweep specular rim
                var rim = Path()
                rim.move(to: CGPoint(x: vx(65.8), y: vy(66.2)))
                rim.addCurve(to: CGPoint(x: vx(48.0), y: vy(77.2)), control1: CGPoint(x: vx(62.0), y: vy(73.2)), control2: CGPoint(x: vx(55.6), y: vy(77.2)))
                rim.addCurve(to: CGPoint(x: vx(34.4), y: vy(70.8)), control1: CGPoint(x: vx(42.2), y: vy(77.2)), control2: CGPoint(x: vx(37.4), y: vy(74.8)))
                layerCtx.stroke(rim, with: .color(Color(argb: 0x40FFFFFF)), style: StrokeStyle(lineWidth: 1.6 * scale, lineCap: .round))

                // 7. Ink droplet
                var droplet = Path()
                droplet.move(to: CGPoint(x: vx(34.5), y: vy(38.5)))
                droplet.addCurve(to: CGPoint(x: vx(41.8), y: vy(50.8)), control1: CGPoint(x: vx(34.5), y: vy(38.5)), control2: CGPoint(x: vx(41.8), y: vy(46.2)))
                droplet.addCurve(to: CGPoint(x: vx(34.5), y: vy(58.0)), control1: CGPoint(x: vx(41.8), y: vy(54.8)), control2: CGPoint(x: vx(38.5), y: vy(58.0)))
                droplet.addCurve(to: CGPoint(x: vx(27.2), y: vy(50.8)), control1: CGPoint(x: vx(30.5), y: vy(58.0)), control2: CGPoint(x: vx(27.2), y: vy(54.8)))
                droplet.addCurve(to: CGPoint(x: vx(34.5), y: vy(38.5)), control1: CGPoint(x: vx(27.2), y: vy(46.2)), control2: CGPoint(x: vx(34.5), y: vy(38.5)))
                droplet.closeSubpath()

                layerCtx.fill(
                    droplet,
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xFF64A2FF), Color(argb: 0xFFB388FF), Color(argb: 0xFFFF7B9C)]),
                        startPoint: CGPoint(x: vx(31), y: vy(39)),
                        endPoint: CGPoint(x: vx(39), y: vy(58))
                    )
                )

                // 8. Glint
                let gr = 1.9 * scale
                let gc = CGPoint(x: vx(32.2), y: vy(49.4))
                layerCtx.fill(
                    Path(ellipseIn: CGRect(x: gc.x - gr, y: gc.y - gr, width: gr * 2, height: gr * 2)),
                    with: .color(Color(argb: 0xE6FFFFFF))
                )
            }

            ctx.stroke(
                Path(roundedRect: CGRect(x: 0.5, y: 0.5, width: w - 1, height: h - 1), cornerRadius: corner),
                with: .linearGradient(
                    Gradient(colors: [Color.white.opacity(0.20), Color.white.opacity(0.06)]),
                    startPoint: .zero,
                    endPoint: CGPoint(x: w, y: h)
                ),
                lineWidth: 1
            )
        }
        .frame(width: size, height: size)
    }
}
