// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreText
import SwiftUI

struct CandidateFontSettings: View {
    @Binding var names: [String]
    @State private var choosing = false

    var body: some View {
        Section {
            ForEach(Array(names.enumerated()), id: \.offset) { index, name in
                HStack {
                    Text(index + 1, format: .number).monospacedDigit().foregroundStyle(.secondary)
                    if let font = NSFont(name: name, size: NSFont.systemFontSize) {
                        Text(verbatim: font.displayName ?? name).help(name)
                    } else {
                        Text(verbatim: name).foregroundStyle(.secondary)
                        Image(systemName: "exclamationmark.triangle")
                            .accessibilityLabel("此字体不可用，已跳过")
                            .help("此字体不可用，已跳过")
                    }
                    Spacer()
                    Button("上移", systemImage: "chevron.up") { names.swapAt(index, index - 1) }
                        .disabled(index == 0).help("上移")
                    Button("下移", systemImage: "chevron.down") { names.swapAt(index, index + 1) }
                        .disabled(index + 1 == names.count).help("下移")
                    Button("移除", systemImage: "minus.circle") { names.remove(at: index) }
                        .help("移除")
                }
                .buttonStyle(.borderless)
                .labelStyle(.iconOnly)
            }
            LabeledContent {
                Button("添加字体…", systemImage: "plus") { choosing = true }
                    .sheet(isPresented: $choosing) { CandidateFontPicker(names: $names) }
            } label: {
                Text("系统字体")
                    .foregroundStyle(names.isEmpty ? .primary : .secondary)
            }
        } header: {
            Text("字体回退顺序")
        } footer: {
            Text("优先使用排在前面的字体，缺字时依次尝试后续字体，最后使用系统字体。移除只影响此列表。")
        }
    }
}

private struct CandidateFontPicker: View {
    private struct Face: Identifiable, Sendable {
        let id: String
        let title: String

        @concurrent static func installed() async -> [Face] {
            let names = CTFontManagerCopyAvailablePostScriptNames() as? [String] ?? []
            var faces = [Face]()
            for name in names where !name.hasPrefix(".") {
                if Task.isCancelled { return [] }
                let descriptor = CTFontDescriptorCreateWithNameAndSize(name as CFString, 0)
                let title = CTFontDescriptorCopyLocalizedAttribute(descriptor, kCTFontDisplayNameAttribute, nil)
                faces.append(Face(id: name, title: title as? String ?? name))
            }
            return faces.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
        }
    }

    @Binding var names: [String]
    @Environment(\.dismiss) private var dismiss
    @State private var faces: [Face]?
    @State private var query = ""
    @State private var selection: String?

    var body: some View {
        let chosen = Set(names)
        let matches = faces?.filter {
            !chosen.contains($0.id) && (query.isEmpty || $0.title.localizedStandardContains(query)
                                      || $0.id.localizedStandardContains(query))
        }
        let selected = matches?.first { $0.id == selection }
        NavigationStack {
            List(matches ?? [], selection: $selection) { face in
                HStack {
                    Text(verbatim: face.title)
                    Spacer()
                    if face.title != face.id {
                        Text(verbatim: face.id).font(.caption.monospaced()).foregroundStyle(.secondary)
                    }
                }
            }
            .overlay {
                if matches == nil {
                    ProgressView("正在读取字体")
                } else if matches?.isEmpty == true {
                    ContentUnavailableView.search(text: query)
                }
            }
            .searchable(text: $query, prompt: "搜索字体名称或 PostScript 名称")
            .navigationTitle("添加字体")
            .safeAreaInset(edge: .bottom, spacing: 0) {
                Text(verbatim: "汉字  Aa  123  😊")
                    .font(selected.map { .custom($0.id, size: 24) } ?? .system(size: 24))
                    .padding()
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("添加") {
                        guard let selected, !names.contains(selected.id) else { return }
                        names.append(selected.id)
                        dismiss()
                    }
                    .disabled(selected == nil)
                }
            }
        }
        .frame(minWidth: 460, idealWidth: 520, minHeight: 340, idealHeight: 440)
        .task { faces = await Face.installed() }
    }
}
