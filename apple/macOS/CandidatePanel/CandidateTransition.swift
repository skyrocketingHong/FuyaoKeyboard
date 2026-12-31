// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// A display-clock transition. The edge nearest the text stays put. If the
/// expanded panel has to change sides, start on the destination side so the
/// animation never sweeps through the composition.
struct CandidateTransition {
    let start: CGRect
    let target: CGRect
    let begin: TimeInterval
    let duration: TimeInterval

    init(from frame: CGRect, to target: CGRect, caret: CGRect, begin: TimeInterval, duration: TimeInterval) {
        self.target = target
        self.begin = begin
        self.duration = duration
        var start = frame
        start.origin.y = target.maxY <= caret.minY ? target.maxY - frame.height : target.minY
        self.start = start
    }

    func frame(at time: TimeInterval) -> CGRect {
        guard duration > 0, time < begin + duration else { return target }
        let t = max(0, (time - begin) / duration)
        let progress = t * (2 - t)
        func interpolate(_ a: CGFloat, _ b: CGFloat) -> CGFloat {
            (a + (b - a) * progress).rounded()
        }
        let left = interpolate(start.minX, target.minX)
        let bottom = interpolate(start.minY, target.minY)
        return CGRect(x: left, y: bottom, width: interpolate(start.maxX, target.maxX) - left,
                      height: interpolate(start.maxY, target.maxY) - bottom)
    }
}
