// SPDX-License-Identifier: LGPL-2.1-or-later
import SwiftUI

struct MacPersonalDictionary: View {
    let terms: [String: Int]
    let working: Bool
    let status: LocalizedStringKey?
    let forget: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var selection: String?
    @State private var pending: String?

    var body: some View {
        let words = terms.keys.filter { query.isEmpty || $0.localizedStandardContains(query) }
            .sorted { $0.localizedStandardCompare($1) == .orderedAscending }
        let selected = selection.flatMap { words.contains($0) ? $0 : nil }
        NavigationStack {
            List(words, id: \.self, selection: $selection) { word in
                HStack {
                    Text(verbatim: word).privacySensitive().lineLimit(2)
                    Spacer()
                    Text(terms[word] ?? 0, format: .number).monospacedDigit().foregroundStyle(.secondary)
                }
                .contextMenu {
                    Button("忘记", systemImage: "trash", role: .destructive) { pending = word }
                }
            }
            .disabled(working)
            .onDeleteCommand { pending = selected }
            .overlay {
                if working { ProgressView().controlSize(.small) }
                else if terms.isEmpty { ContentUnavailableView("暂无内容", systemImage: "book") }
                else if words.isEmpty { ContentUnavailableView.search(text: query) }
            }
            .searchable(text: $query, prompt: "搜索词条")
            .navigationTitle("个人词库")
            .safeAreaInset(edge: .bottom, spacing: 0) {
                HStack {
                    Button("忘记", systemImage: "trash", role: .destructive) { pending = selected }
                        .disabled(selected == nil || working)
                    if let status { Text(status).font(.callout).foregroundStyle(.secondary) }
                    Spacer()
                    Button("完成") { dismiss() }.keyboardShortcut(.defaultAction).disabled(working)
                }
                .padding()
            }
        }
        .frame(minWidth: 380, idealWidth: 480, minHeight: 320, idealHeight: 470)
        .interactiveDismissDisabled(working)
        .confirmationDialog("忘记这个词？", isPresented: Binding(
            get: { pending != nil }, set: { if !$0 { pending = nil } }
        ), titleVisibility: .visible, presenting: pending) { word in
            Button("忘记", role: .destructive) {
                guard !working, terms[word] != nil else { return }
                forget(word)
            }
        } message: { word in
            Text(verbatim: word).privacySensitive()
        }
    }
}
