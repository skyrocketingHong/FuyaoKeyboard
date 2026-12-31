// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

/// Synthetic examples exercise the actual panel controls without an input
/// session, vocabulary, network access or a connection to the active client.
struct CandidatePreview: View {
    let style: CandidateStyle
    let dark: Bool?
    @Binding var expanded: Bool
    let available: CGSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var tab = CandidateTab.frequency
    @State private var page = 0

    var body: some View {
        let duration = reduceMotion ? 0 : style.transitionDuration(expanding: expanded)
        Reveal(progress: expanded ? 1 : 0) { progress in
            Sample(style: style, dark: dark, expanded: $expanded, tab: $tab, page: $page,
                   available: available, progress: duration > 0 ? progress : (expanded ? 1 : 0))
        }
        .animation(duration > 0 ? .timingCurve(1.0 / 3, 2.0 / 3, 2.0 / 3, 1, duration: duration) : nil,
                   value: expanded)
        .shadow(color: .black.opacity(style.shadow ? 0.17 : 0), radius: 6, y: 2)
        .onChange(of: style.mode) { page = 0 }
    }

    // Animate only the viewport. The grid keeps its final column widths, even
    // when the user reverses the transition before the previous one finishes.
    private struct Reveal: View, Animatable {
        nonisolated var progress: CGFloat
        let sample: (CGFloat) -> Sample

        nonisolated var animatableData: CGFloat {
            get { progress }
            set { progress = newValue }
        }

        var body: some View { sample(progress).transaction { $0.animation = nil } }
    }

    private struct Sample: NSViewRepresentable {
        let style: CandidateStyle
        let dark: Bool?
        @Binding var expanded: Bool
        @Binding var tab: CandidateTab
        @Binding var page: Int
        let available: CGSize
        let progress: CGFloat

        func makeNSView(context: Context) -> NSView { NSView() }
        func makeCoordinator() -> Coordinator { Coordinator() }

        @MainActor final class Coordinator: NSObject {
            let row = CandidateView(preview: true)
            lazy var grid = CandidateView(preview: true)
            var rowContent: Content?
            var gridContent: Content?

            @objc func select(_ sender: CandidateButton) {
                for case let button as CandidateButton in sender.superview?.subviews ?? [] {
                    button.current = button === sender
                }
            }
        }

        func updateNSView(_ view: NSView, context: Context) {
            let coordinator = context.coordinator
            let locale = context.environment.locale
            if progress < 1 {
                let content = Content(style: style, dark: dark, locale: locale, expanded: false,
                                      tab: .frequency, page: style.mode == .compact ? 0 : page)
                if coordinator.rowContent != content {
                    content.populate(coordinator.row, target: coordinator)
                    coordinator.rowContent = content
                }
            }
            if progress > 0 {
                let content = Content(style: style, dark: dark, locale: locale, expanded: true, tab: tab, page: 0)
                if coordinator.gridContent != content {
                    content.populate(coordinator.grid, target: coordinator)
                    coordinator.gridContent = content
                }
            }
            let active = progress > 0 ? coordinator.grid : coordinator.row
            if active.superview !== view {
                active.autoresizingMask = [.width, .height]
                active.frame = view.bounds
                view.subviews = [active]
            }
            active.revealSize = progress > 0 && progress < 1 ? fitted(active.contentSize) : nil
            active.toggleExpanded = { expanded.toggle() }
            active.changeTab = { tab = $0 }
            active.pageAction = { page = min(1, max(0, page + $0)) }
        }

        private func fitted(_ size: CGSize) -> CGSize {
            CGSize(width: min(available.width, size.width), height: min(available.height, size.height))
        }

        func sizeThatFits(_ proposal: ProposedViewSize, nsView: NSView, context: Context) -> CGSize? {
            let coordinator = context.coordinator
            let size: CGSize
            if progress <= 0 { size = fitted(coordinator.row.contentSize) }
            else if progress >= 1 { size = fitted(coordinator.grid.contentSize) }
            else {
                let row = fitted(coordinator.row.contentSize)
                let grid = fitted(coordinator.grid.contentSize)
                size = CGSize(width: row.width + (grid.width - row.width) * progress,
                              height: row.height + (grid.height - row.height) * progress)
            }
            return CGSize(width: min(proposal.width ?? size.width, size.width),
                          height: min(proposal.height ?? size.height, size.height))
        }
    }

    private struct Content: Equatable {
        let style: CandidateStyle
        let dark: Bool?
        let locale: Locale
        let expanded: Bool
        let tab: CandidateTab
        let page: Int

        private var words: [String] {
            if !expanded {
                if page == 1 { return ["我局", "我接", "我将", "我就", "我叫", "我家"] }
                return style.mode == .paged
                    ? ["我觉得", "我决定", "我绝对", "我觉", "我绝", "莴苣", "卧具", "蜗居", "我局"]
                    : ["的", "到", "对", "✅", "道", "多", "得", "🉐"]
            }
            switch tab {
            case .frequency:
                return ["得到", "到底", "达到", "单独", "登的", "多多", "大的", "夺得", "等待", "⌛️", "懂得", "当地",
                        "等到", "弟弟", "🧍", "等等", "大大", "对待", "打底", "对的", "地点", "多大", "到达", "淡定",
                        "痘痘", "点的", "党的", "懂的", "抵达", "道德", "电动", "大地", "单调", "叮咚", "当代", "点点"]
            case .radical, .strokes: return Array("得待到对道地单动淡定点党懂抵达打登多等弟").map(String.init)
            case .emoji: return ["✅", "🉐", "⌛️", "🧍", "👏🏽", "❤️", "🌦️", "👩🏻‍💻"]
            case .components: return ["骉", "驫"]
            }
        }

        @MainActor func populate(_ view: CandidateView, target: Sample.Coordinator) {
            let code = expanded ? (tab == .components ? "ma ma ma" : "d d") : (style.mode == .paged ? "wo jue d" : "d")
            view.configure(style: style, expanded: expanded, canExpand: true, tab: tab,
                           preedit: style.showCode ? code : "", page: page, last: page == 1, conversion: false,
                           darkOverride: dark)
            let examples = words.enumerated().map { index, text in
                let note = switch text {
                case "的": "de"
                case "得到": "dé dào"
                case "我觉得": "wǒ jué de"
                default: ""
                }
                return Candidate(index: index, text: text, comment: note)
            }
            let filter = expanded ? tab.filter : .all
            let groups = filter == .all ? [CandidateGroup(words: examples)]
                : HanIndex.bundled?.filter(examples, mode: filter) ?? [CandidateGroup(words: examples)]
            // Keyboard shortcuts belong to the source page, independently of grid width.
            let numbered = expanded ? (tab == .components ? 0 : 6) : 9
            var first = true
            for group in groups {
                if let heading = group.heading { view.addHeading(heading) }
                for word in group.words {
                    let number = word.index < numbered ? word.index + 1 : nil
                    let button = view.addWord(word, number: number)
                    button.target = target
                    button.action = #selector(Sample.Coordinator.select(_:))
                    button.current = first
                    first = false
                }
            }
            view.finishUpdates()
        }
    }
}
