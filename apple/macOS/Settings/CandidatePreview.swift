// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

/// Synthetic examples exercise the actual panel controls without an input
/// session, vocabulary, network access or a connection to the active client.
struct CandidatePreview: View {
    let style: CandidateStyle
    let dark: Bool?
    @Binding var expanded: Bool
    @State private var tab = CandidateTab.frequency
    @State private var page = 0

    var body: some View {
        Sample(style: style, dark: dark, expanded: $expanded, tab: $tab, page: $page)
            .shadow(color: .black.opacity(style.shadow ? 0.17 : 0), radius: 6, y: 2)
            .onChange(of: expanded) { tab = .frequency; page = 0 }
            .onChange(of: style.mode) { page = 0 }
    }

    private struct Sample: NSViewRepresentable {
        let style: CandidateStyle
        let dark: Bool?
        @Binding var expanded: Bool
        @Binding var tab: CandidateTab
        @Binding var page: Int

        func makeNSView(context: Context) -> CandidateView { CandidateView(preview: true) }
        func makeCoordinator() -> Coordinator { Coordinator() }

        @MainActor final class Coordinator: NSObject {
            @objc func select(_ sender: CandidateButton) {
                for case let button as CandidateButton in sender.superview?.subviews ?? [] {
                    button.current = button === sender
                }
            }
        }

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

        func updateNSView(_ view: CandidateView, context: Context) {
            let code = expanded ? (tab == .components ? "ma ma ma" : "d d") : (style.mode == .paged ? "wo jue d" : "d")
            view.toggleExpanded = { expanded.toggle() }
            view.changeTab = { tab = $0 }
            view.pageAction = { page = min(1, max(0, page + $0)) }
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
                    button.target = context.coordinator
                    button.action = #selector(Coordinator.select(_:))
                    button.current = first
                    first = false
                }
            }
        }

        func sizeThatFits(_ proposal: ProposedViewSize, nsView: CandidateView, context: Context) -> CGSize? {
            let size = nsView.contentSize
            return CGSize(width: min(proposal.width ?? size.width, size.width),
                          height: min(proposal.height ?? size.height, size.height))
        }
    }
}
