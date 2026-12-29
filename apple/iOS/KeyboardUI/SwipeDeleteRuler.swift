// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

@MainActor
struct KeyboardDeletion {
    let range: SwipeDeleteRange
    let commit: (Int) -> Void

    init(range: SwipeDeleteRange, commit: @escaping (Int) -> Void) {
        self.range = range
        self.commit = commit
    }

    init?(local text: String, unit: SwipeDeleteRange.Unit, apply: @escaping (String) -> Void) {
        guard let snapshot = SwipeDeleteRange.Snapshot(before: text),
              let range = SwipeDeleteRange(snapshot, unit: unit) else { return nil }
        self.init(range: range) { step in apply(String(text.dropLast(range.text(at: step).count))) }
    }
}

/// One transient row and a plain-text preview. Hit testing stays on the original key.
final class SwipeDeleteRuler: UIView {
    private let track = UIView()
    private let ticks = CAShapeLayer()
    private let fill = UIView()
    private let thumb = UIImageView(image: UIImage(systemName: "delete.backward.fill"))
    private let caption = UIView()
    private let text = UILabel()
    private let count = UILabel()
    private let origin: CGFloat
    private let sign: CGFloat
    private let spacing: CGFloat
    private let travel: CGFloat
    private let style: KeyboardAppearance
    private(set) var step = 0

    init(area: CGRect, key: CGRect, row: CGRect, topInset: CGFloat, style: KeyboardAppearance,
         range: SwipeDeleteRange) {
        self.style = style
        let dx: CGFloat = key.width < 36 ? 2 : 3
        let dy: CGFloat = key.height < 42 ? 2 : 4
        let rail = row.insetBy(dx: dx, dy: dy)
        let cap = key.insetBy(dx: dx, dy: dy)
        spacing = range.unit.spacing
        origin = cap.midX - rail.minX
        sign = cap.midX < rail.midX ? 1 : -1
        travel = min(max(0, rail.width - cap.width), CGFloat(range.limit) * spacing)
        super.init(frame: area)
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
        let radius = min(11, cap.height / 2)
        track.frame = rail
        track.backgroundColor = style.key.withAlphaComponent(1)
        track.clipsToBounds = true
        track.layer.cornerRadius = radius
        track.layer.cornerCurve = .continuous
        if style.contrast {
            track.layer.borderWidth = 1
            track.layer.borderColor = UIColor.label.resolvedColor(with: traitCollection).cgColor
        }
        addSubview(track)
        fill.backgroundColor = style.action.withAlphaComponent(style.contrast ? 0.36 : 0.2)
        track.addSubview(fill)
        let path = UIBezierPath()
        let interval = range.unit == .character ? spacing : spacing / 4
        for i in 0...Int(travel / interval) {
            let x = origin + sign * CGFloat(i) * interval
            let h = rail.height * (i.isMultiple(of: 4) ? 0.19 : 0.08)
            path.move(to: CGPoint(x: x, y: rail.height / 2 - h))
            path.addLine(to: CGPoint(x: x, y: rail.height / 2 + h))
        }
        ticks.path = path.cgPath
        ticks.lineWidth = style.contrast ? 2 : 1.5
        ticks.lineCap = .round
        track.layer.addSublayer(ticks)
        thumb.frame = cap.offsetBy(dx: -rail.minX, dy: -rail.minY)
        thumb.layer.cornerRadius = radius
        thumb.layer.cornerCurve = .continuous
        thumb.contentMode = .center
        thumb.preferredSymbolConfiguration = .init(pointSize: min(21, cap.height * 0.55), weight: .medium)
        thumb.tintColor = style.actionInk
        thumb.backgroundColor = style.action
        track.addSubview(thumb)

        caption.frame = CGRect(x: 4, y: -topInset + 2, width: max(0, area.width - 8), height: max(0, topInset - 4))
        caption.backgroundColor = .secondarySystemBackground
        caption.layer.cornerRadius = 10
        caption.layer.cornerCurve = .continuous
        caption.isHidden = topInset < 20
        addSubview(caption)
        count.font = .monospacedDigitSystemFont(ofSize: 15, weight: .semibold)
        count.textAlignment = .right
        count.textColor = .secondaryLabel
        text.font = .preferredFont(forTextStyle: .body)
        text.adjustsFontForContentSizeCategory = true
        text.adjustsFontSizeToFitWidth = true
        text.minimumScaleFactor = 0.78
        text.lineBreakMode = .byTruncatingHead
        text.textAlignment = .natural
        caption.addSubview(text)
        caption.addSubview(count)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        ticks.strokeColor = (style.contrast ? UIColor.label : .secondaryLabel).resolvedColor(with: traitCollection).cgColor
        if window != nil, style.motion { KeyboardAppearance.reveal(self) }
    }

    func move(distance: CGFloat, range: SwipeDeleteRange) -> Bool {
        let offset = min(max(0, distance), travel)
        thumb.center.x = origin + sign * offset
        let width = min(track.bounds.width, offset + thumb.bounds.width / 2)
        fill.frame = CGRect(x: sign > 0 ? 0 : track.bounds.width - width, y: 0, width: width, height: track.bounds.height)
        let next = range.unit.steps(at: offset, limit: range.limit)
        guard next != step else { return false }
        step = next
        let fragment = range.text(at: step)
        count.text = step == 0 ? nil : keyboardString("待删除 \(fragment.count)")
        count.sizeToFit()
        let size = caption.bounds.size
        let w = min(size.width * 0.42, count.bounds.width)
        count.frame = CGRect(x: size.width - 12 - w, y: 0, width: w, height: size.height)
        text.frame = CGRect(x: 12, y: 0, width: max(0, size.width - 32 - w), height: size.height)
        if step == 0 { text.text = keyboardString("松手取消") }
        else {
            let spacesOnly = fragment.allSatisfy(\.isWhitespace)
            text.text = fragment.map { character in
                if character.isNewline { return "↵" }
                if character == "\t" { return "⇥" }
                return spacesOnly ? "␣" : String(character)
            }.joined()
        }
        return true
    }

    func dismiss(animated: Bool) {
        text.text = nil
        caption.isHidden = true
        guard animated, style.motion, window != nil else { removeFromSuperview(); return }
        UIView.animate(withDuration: 0.15, delay: 0, options: [.allowUserInteraction, .beginFromCurrentState, .curveEaseOut]) {
            self.thumb.center.x = self.origin
            self.fill.alpha = 0
            self.track.alpha = 0
        } completion: { _ in self.removeFromSuperview() }
    }
}
