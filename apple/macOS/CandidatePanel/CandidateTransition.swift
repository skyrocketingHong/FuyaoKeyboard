// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// A display-clock transition. The edge nearest the text stays put. If the
/// expanded panel has to change sides, start on the destination side so the
/// animation never sweeps through the composition.
struct CandidateTransition {
    enum Kind { case resize, expand, collapse }
    let kind: Kind
    let start: CGRect
    let target: CGRect
    let begin: TimeInterval
    let duration: TimeInterval
    private let scale: CGFloat

    init(from frame: CGRect, to target: CGRect, caret: CGRect, begin: TimeInterval, duration: TimeInterval,
         kind: Kind = .resize, scale: CGFloat = 1) {
        self.kind = kind
        self.scale = scale.isFinite ? max(1, scale) : 1
        self.target = target
        self.begin = begin
        self.duration = duration
        var start = frame
        start.origin.y = target.maxY <= caret.minY ? target.maxY - frame.height : target.minY
        self.start = start
    }

    // Keep a short reversal responsive without making it as abrupt as a
    // constant-speed cutoff. Full transitions retain the configured duration.
    static func remainingDuration(_ duration: TimeInterval, from: CGFloat, to: CGFloat,
                                  fullDistance: CGFloat) -> TimeInterval {
        guard fullDistance > 0 else { return duration }
        return duration * sqrt(min(1, abs(to - from) / fullDistance))
    }

    func progress(at time: TimeInterval) -> CGFloat {
        guard duration > 0, time < begin + duration else { return 1 }
        let t = max(0, (time - begin) / duration)
        return t * (2 - t)
    }

    func frame(at time: TimeInterval) -> CGRect {
        let progress = progress(at: time)
        guard progress < 1 else { return target }
        func interpolate(_ a: CGFloat, _ b: CGFloat) -> CGFloat {
            ((a + (b - a) * progress) * scale).rounded() / scale
        }
        let left = interpolate(start.minX, target.minX)
        let bottom = interpolate(start.minY, target.minY)
        return CGRect(x: left, y: bottom, width: interpolate(start.maxX, target.maxX) - left,
                      height: interpolate(start.maxY, target.maxY) - bottom)
    }
}

/// Visibility and geometry use the same display clock, but typing can change
/// the target width without restarting the fade.
struct CandidateFade {
    let start: CGFloat
    let showing: Bool
    let begin: TimeInterval
    let duration: TimeInterval

    var target: CGFloat { showing ? 1 : 0 }

    func opacity(at time: TimeInterval) -> CGFloat {
        guard duration > 0, time < begin + duration else { return target }
        let t = max(0, (time - begin) / duration)
        let progress = showing ? t * (2 - t) : t * t
        return start + (target - start) * progress
    }
}
