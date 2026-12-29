// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

/// Show the same controls and sizing as the input method without opening
/// an input session or reading the user's vocabulary.
struct CandidatePreview: NSViewRepresentable, Equatable {
    enum Style { case system, light, dark }

    let vertical: Bool
    let comments: Bool
    let spelling: Bool
    let style: Style

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeNSView(context: Context) -> CandidateView { CandidateView(preview: true) }

    func updateNSView(_ view: CandidateView, context: Context) {
        let coordinator = context.coordinator
        guard self != coordinator.last else { return }
        view.appearance = switch style {
        case .system: nil
        case .light: NSAppearance(named: .aqua)
        case .dark: NSAppearance(named: .darkAqua)
        }
        let words = [
            Candidate(index: 0, text: String(localized: "候选示例一"), comment: String(localized: "候选注释一")),
            Candidate(index: 1, text: String(localized: "候选示例二"), comment: String(localized: "候选注释二")),
            Candidate(index: 2, text: String(localized: "候选示例三"), comment: String(localized: "候选注释三"))
        ]
        view.clear()
        view.configure(vertical: vertical, preedit: spelling ? String(localized: "候选示例编码") : "")
        for word in words {
            let button = CandidateButton(word: word, number: word.index + 1, showComment: comments)
            button.target = coordinator
            button.action = #selector(Coordinator.select(_:))
            button.current = coordinator.selection == word.index
            view.stack.addArrangedSubview(button)
        }
        view.transition(animated: coordinator.last?.style == style)
        coordinator.last = self
    }

    func sizeThatFits(_ proposal: ProposedViewSize, nsView: CandidateView, context: Context) -> CGSize? {
        let size = nsView.contentSize
        return CGSize(width: min(proposal.width ?? size.width, size.width), height: size.height)
    }

    @MainActor final class Coordinator: NSObject {
        var last: CandidatePreview?
        var selection = 0

        @objc func select(_ sender: CandidateButton) {
            selection = sender.word.index
            for case let button as CandidateButton in sender.superview?.subviews ?? [] {
                button.current = button === sender
            }
        }
    }
}
