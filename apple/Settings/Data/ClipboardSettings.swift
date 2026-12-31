// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct ClipboardSettings: View {
    let root: URL
    @State private var phrases = false
    @State private var rows: [ClipEntry] = []
    @State private var selection = Set<String>()
    @State private var editing: ClipEntry?
    @State private var draft = ""
    @State private var adding = false
    @State private var deletion: [ClipEntry]?
    @State private var error: LocalizedStringKey?
    @Environment(\.scenePhase) private var phase

    #if os(macOS)
    @State private var query = ""
    #endif
    private var store: ClipStore { ClipStore(root: root) }

    var body: some View {
        Group {
            #if os(macOS)
            desktopList
            #else
            mobileForm
            #endif
        }
        .navigationTitle("剪贴板与常用语")
        .onAppear { perform {} }
        .onChange(of: phrases) {
            #if os(macOS)
            query = ""
            rows.removeAll()
            selection.removeAll()
            #endif
            perform {}
        }
        .onChange(of: phase) { if phase == .active { perform {} } }
        .sheet(item: $editing) { item in editor(item) }
        .sheet(isPresented: $adding) { editor(nil) }
        .confirmationDialog("删除后无法恢复", item: $deletion, titleVisibility: .visible) { entries in
            Button("删除", role: .destructive) { perform { try store.remove(entries) } }
        }
    }

    private var sectionPicker: some View {
        Picker("内容", selection: $phrases) {
            Text("剪贴板").tag(false)
            Text("常用语").tag(true)
        }
        .pickerStyle(.segmented)
    }

    private func edit(_ item: ClipEntry) {
        guard !item.sensitive else { return }
        draft = item.text
        editing = item
    }

    @ViewBuilder private func actions(for item: ClipEntry) -> some View {
        if !item.sensitive {
            Button("编辑", systemImage: "pencil") { edit(item) }
            if !phrases {
                Button("保存为常用语", systemImage: "text.quote") { perform { try store.savePhrase(item) } }
            }
        }
        Button(item.pinned ? LocalizedStringKey("取消置顶") : "置顶", systemImage: item.pinned ? "pin.slash" : "pin") {
            perform { try store.setPinned(!item.pinned, for: item) }
        }
        Button("删除", systemImage: "trash", role: .destructive) { deletion = [item] }
    }

    #if os(macOS)
    private var desktopList: some View {
        // Filtering must not disclose a match against masked clipboard content.
        let visible = query.isEmpty ? rows : rows.filter { !$0.sensitive && $0.masked.localizedStandardContains(query) }
        let selected = visible.filter { selection.contains($0.id) }
        return VStack(spacing: 0) {
            HStack {
                sectionPicker.labelsHidden().fixedSize()
                Spacer(minLength: 4)
                if phrases {
                    Button("添加常用语", systemImage: "plus") { draft = ""; adding = true }
                        .keyboardShortcut("n")
                } else {
                    PasteButton(payloadType: String.self) { strings in
                        perform { for text in strings { try store.add(text) } }
                    }
                }
            }
            .padding(.horizontal, 18).padding(.vertical, 12)
            if !rows.isEmpty {
                TextField("筛选条目", text: $query)
                    .textFieldStyle(.roundedBorder)
                    .onExitCommand { query = "" }
                    .padding(.horizontal, 18).padding(.bottom, 12)
            }
            Divider()
            List(visible, selection: $selection) { item in
                HStack(spacing: 8) {
                    if item.sensitive {
                        Image(systemName: "lock.fill").accessibilityLabel("敏感条目")
                    }
                    Text(verbatim: item.masked).lineLimit(2).privacySensitive()
                    Spacer(minLength: 4)
                    if item.pinned { Image(systemName: "pin.fill").accessibilityLabel("已置顶") }
                    Menu("更多", systemImage: "ellipsis.circle") { actions(for: item) }
                        .menuStyle(.borderlessButton).menuIndicator(.hidden)
                        .labelStyle(.iconOnly).fixedSize().help("更多")
                }
                .padding(.vertical, 4)
                .contentShape(Rectangle())
            }
            .listStyle(.inset)
            .contextMenu(forSelectionType: String.self) { ids in
                let chosen = visible.filter { ids.contains($0.id) }
                if chosen.count == 1, let item = chosen.first { actions(for: item) }
                else if !chosen.isEmpty {
                    Button("删除所选条目", systemImage: "trash", role: .destructive) { deletion = chosen }
                }
            } primaryAction: { ids in
                if ids.count == 1, let item = visible.first(where: { ids.contains($0.id) }) { edit(item) }
            }
            .onDeleteCommand { if !selected.isEmpty { deletion = selected } }
            .onChange(of: query) { selection.formIntersection(visible.map(\.id)) }
            .overlay {
                if visible.isEmpty, error == nil {
                    if !query.isEmpty { ContentUnavailableView.search(text: query) }
                    else if phrases {
                        ContentUnavailableView("暂无常用语", systemImage: "text.quote",
                                               description: Text("点按“添加常用语”或按 ⌘N 新建。"))
                    } else {
                        ContentUnavailableView("暂无剪贴板记录", systemImage: "doc.on.clipboard",
                                               description: Text("点按“粘贴”保存需要的文字。"))
                    }
                }
            }
            if let error {
                VStack(alignment: .leading, spacing: 8) {
                    Label { Text(error) } icon: { Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange) }
                    KeychainAccessButton(item: .personal) { perform {} }
                }
                .frame(maxWidth: .infinity, alignment: .leading).padding()
            }
            Divider()
            HStack {
                if phrases {
                    Text("共 \(rows.count) 条常用语").monospacedDigit()
                } else {
                    Text("只保存主动粘贴的文字。敏感条目会遮罩，不能分词或转存为常用语。")
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer()
                Button("删除所选条目", systemImage: "trash", role: .destructive) { deletion = selected }
                    .labelStyle(.iconOnly).help("删除所选条目").disabled(selected.isEmpty)
            }
            .font(.callout).foregroundStyle(.secondary)
            .padding(.horizontal, 18).padding(.vertical, 10)
        }
    }
    #else
    private var mobileForm: some View {
        Form {
            sectionPicker
            if phrases {
                Button("添加常用语", systemImage: "plus") { draft = ""; adding = true }
            } else {
                Section {
                    PasteButton(payloadType: String.self) { strings in
                        perform { for text in strings { try store.add(text) } }
                    }
                } footer: {
                    Text("只保存主动粘贴的文字。敏感条目会遮罩，不能分词或转存为常用语。")
                }
            }
            if let error {
                Text(error).foregroundStyle(.red)
            }
            if rows.isEmpty {
                if error == nil { ContentUnavailableView("暂无内容", systemImage: "doc.on.clipboard") }
            } else {
                Section {
                    ForEach(rows) { item in
                        HStack {
                            Button {
                                if !selection.insert(item.id).inserted { selection.remove(item.id) }
                            } label: {
                                Image(systemName: selection.contains(item.id) ? "checkmark.circle.fill" : "circle")
                                    .frame(minWidth: 44, minHeight: 44)
                            }
                            .buttonStyle(.borderless)
                            .accessibilityLabel(selection.contains(item.id) ? Text("取消选择") : Text("选择"))
                            Text(verbatim: item.masked).lineLimit(3).privacySensitive()
                            Spacer()
                            if item.pinned { Image(systemName: "pin.fill").accessibilityLabel("已置顶") }
                            Menu("更多", systemImage: "ellipsis.circle") {
                                actions(for: item)
                            }
                            .labelStyle(.iconOnly)
                            .frame(minWidth: 44, minHeight: 44)
                        }
                    }
                }
                Button("删除所选条目", role: .destructive) {
                    deletion = rows.filter { selection.contains($0.id) }
                }.disabled(selection.isEmpty)
            }
        }
        .formStyle(.grouped)
    }
    #endif

    private func editor(_ item: ClipEntry?) -> some View {
        NavigationStack {
            Form {
                TextField("内容", text: $draft, axis: .vertical)
                    .lineLimit(3...10).privacySensitive()
                if let error {
                    Text(error).foregroundStyle(.red)
                    #if os(macOS)
                    KeychainAccessButton(item: .personal) { self.error = nil }
                    #endif
                }
            }
            .formStyle(.grouped)
            .navigationTitle(phrases ? Text("常用语") : Text("剪贴板"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { editing = nil; adding = false; draft = ""; error = nil }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        perform {
                            if let item { try store.edit(item, text: draft) }
                            else { try store.addPhrase(draft) }
                            editing = nil; adding = false; draft = ""
                        }
                    }
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    #if os(macOS)
                    .keyboardShortcut("s")
                    #endif
                }
                .visibilityPriority(.high)
            }
        }
        #if os(macOS)
        .frame(minWidth: 360, idealWidth: 460, minHeight: 240, idealHeight: 300)
        #endif
    }

    private func perform(_ action: () throws -> Void) {
        error = nil
        do {
            try action()
            rows = try store.entries(phrases: phrases)
            #if os(macOS)
            selection.formIntersection(rows.map(\.id))
            if rows.isEmpty { query = "" }
            #else
            selection.removeAll()
            #endif
        } catch TransferError.sensitive {
            error = "敏感内容不能保存为常用语。"
        } catch {
            #if os(macOS)
            if DeviceKeychain.personal.needsAuthorization {
                rows.removeAll()
                selection.removeAll()
                self.error = "无法读取加密数据。请授权当前应用访问钥匙串。"
                return
            }
            #endif
            self.error = "无法读写条目。请解锁设备后重试。"
        }
    }
}
