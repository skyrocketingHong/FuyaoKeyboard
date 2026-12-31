// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

/// Synthetic examples exercise the actual panel controls without an input
/// session, vocabulary, network access or a connection to the active client.
struct CandidatePreview: View {
    enum Example: CaseIterable {
        case words, sentence, suggestion

        var title: LocalizedStringResource {
            switch self {
            case .words: "短词"
            case .sentence: "长句"
            case .suggestion: "上屏联想"
            }
        }
    }

    let example: Example
    let style: CandidateStyle
    let dark: Bool?
    @Binding var expanded: Bool
    let available: CGSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var tab = CandidateTab.frequency
    @State private var page = 0

    var body: some View {
        let open = expanded && example != .suggestion
        let duration = reduceMotion || example == .suggestion ? 0 : style.transitionDuration(expanding: open)
        Reveal(progress: open ? 1 : 0) { progress in
            Sample(example: example, style: style, dark: dark, expanded: $expanded, tab: $tab, page: $page,
                   available: available, progress: duration > 0 ? progress : (open ? 1 : 0))
        }
        .animation(duration > 0 ? .timingCurve(1.0 / 3, 2.0 / 3, 2.0 / 3, 1, duration: duration) : nil,
                   value: open)
        .shadow(color: .black.opacity(style.shadow ? 0.17 : 0), radius: 6, y: 2)
        .onChange(of: style.mode) { page = 0 }
        .onChange(of: example) { page = 0; tab = .frequency }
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
        let example: Example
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
            var selected: Candidate?

            @objc func select(_ sender: CandidateButton) {
                selected = sender.word
                row.highlight(selected)
                if gridContent != nil { grid.highlight(selected) }
            }
        }

        func updateNSView(_ view: NSView, context: Context) {
            let coordinator = context.coordinator
            let locale = context.environment.locale
            let row = Content(example: example, style: style, dark: dark, locale: locale, expanded: false,
                              tab: .frequency, page: style.mode == .compact || example == .suggestion ? 0 : page)
            if coordinator.rowContent != row {
                row.populate(coordinator.row, target: coordinator)
                coordinator.rowContent = row
            }
            if progress > 0 {
                let content = Content(example: example, style: style, dark: dark, locale: locale, expanded: true,
                                      tab: tab, page: row.page)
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
            active.revealSize = progress > 0 && progress < 1 ? gridSize(coordinator) : nil
            active.toggleExpanded = { expanded.toggle() }
            active.changeTab = { tab = $0 }
            active.pageAction = { page = min(1, max(0, page + $0)) }
        }

        private func gridSize(_ coordinator: Coordinator) -> CGSize {
            let row = coordinator.row.fittedSize(maxWidth: available.width)
            let grid = coordinator.grid.fittedSize(maxWidth: available.width, matching: row.width)
            return CGSize(width: row.width, height: min(available.height, grid.height))
        }

        func sizeThatFits(_ proposal: ProposedViewSize, nsView: NSView, context: Context) -> CGSize? {
            let coordinator = context.coordinator
            var size = coordinator.row.fittedSize(maxWidth: available.width)
            size.height = min(size.height, available.height)
            if progress > 0 {
                let grid = gridSize(coordinator)
                size.height += (grid.height - size.height) * progress
            }
            return CGSize(width: min(proposal.width ?? size.width, size.width),
                          height: min(proposal.height ?? size.height, size.height))
        }
    }

    private struct Content: Equatable {
        let example: Example
        let style: CandidateStyle
        let dark: Bool?
        let locale: Locale
        let expanded: Bool
        let tab: CandidateTab
        let page: Int

        private var rowWords: [String] {
            if example == .suggestion { return ["一起去"] }
            if example == .sentence {
                return page == 0 ? ["今天下午三点开会", "今天", "今年", "明天", "今晚", "今日"]
                    : ["开会", "会议", "三点", "下午", "时间", "安排"]
            }
            if page == 1 { return ["我局", "我接", "我将", "我就", "我叫", "我家"] }
            return style.mode == .paged
                ? ["我觉得", "我决定", "我绝对", "我觉", "我绝", "莴苣", "卧具", "蜗居", "我局"]
                : ["多少啊", "打算", "大事", "大师", "大赛", "大叔", "打扫", "大声", "打算好", "大树", "大使", "大山"]
        }

        private var words: [String] {
            if !expanded { return rowWords }
            switch tab {
            case .frequency:
                return rowWords + ["得到", "到底", "达到", "单独", "登的", "多多", "大的", "夺得", "等待", "⌛️", "懂得", "当地",
                        "等到", "弟弟", "🧍", "等等", "大大", "对待", "打底", "对的", "地点", "多大", "到达", "淡定",
                        "痘痘", "点的", "党的", "懂的", "抵达", "道德", "电动", "大地", "单调", "叮咚", "当代", "点点"]
            case .radical, .strokes: return Array("得待到对道地单动淡定点党懂抵达打登多等弟").map(String.init)
            case .emoji: return ["✅", "🉐", "⌛️", "🧍", "👏🏽", "❤️", "🌦️", "👩🏻‍💻"]
            case .components: return ["骉", "驫"]
            }
        }

        @MainActor func populate(_ view: CandidateView, target: Sample.Coordinator) {
            let suggestion = example == .suggestion
            let code: String = switch example {
            case .suggestion: ""
            case .sentence: "jin tian xia wu san dian kai hui"
            case .words: style.mode == .paged ? "wo jue d" : "d s a"
            }
            view.configure(style: style, expanded: expanded, canExpand: !suggestion, tab: tab,
                           preedit: style.showCode ? (tab == .components ? "ma ma ma" : code) : "",
                           page: page, last: suggestion || page == 1, conversion: false,
                           darkOverride: dark)
            let examples = words.enumerated().map { index, text in
                let note = switch text {
                case "多少啊": "duō shǎo a"
                case "今天": "jīn tiān"
                case "得到": "dé dào"
                case "我觉得": "wǒ jué de"
                default: ""
                }
                return Candidate(index: index, text: text, comment: note)
            }
            let filter = expanded ? tab.filter : .all
            let groups = filter == .all ? [CandidateGroup(words: examples)]
                : HanIndex.bundled?.filter(examples, mode: filter) ?? [CandidateGroup(words: examples)]
            // Let the shared panel label keys in display order, including filtered groups.
            for group in groups {
                if let heading = group.heading { view.addHeading(heading) }
                for word in group.words {
                    let button = view.addWord(word, numbered: !suggestion)
                    if !suggestion {
                        button.target = target
                        button.action = #selector(Sample.Coordinator.select(_:))
                    }
                }
            }
            view.finishUpdates()
            view.highlight(target.selected)
        }
    }
}
