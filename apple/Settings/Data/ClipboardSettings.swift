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

    private var store: ClipStore { ClipStore(root: root) }

    var body: some View {
        Form {
            Picker("内容", selection: $phrases) {
                Text("剪贴板").tag(false)
                Text("常用语").tag(true)
            }
            .pickerStyle(.segmented)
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
                #if os(macOS)
                KeychainAccessButton(item: .personal) { perform {} }
                #endif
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
                                if !item.sensitive {
                                    Button("编辑") { draft = item.text; editing = item }
                                    if !phrases {
                                        Button("保存为常用语") { perform { try store.savePhrase(item) } }
                                    }
                                }
                                Button(item.pinned ? LocalizedStringKey("取消置顶") : "置顶") {
                                    perform { try store.setPinned(!item.pinned, for: item) }
                                }
                                Button("删除", role: .destructive) { deletion = [item] }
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
        .navigationTitle("剪贴板与常用语")
        .onAppear { perform {} }
        .onChange(of: phrases) { perform {} }
        .onChange(of: phase) { if phase == .active { perform {} } }
        .sheet(item: $editing) { item in editor(item) }
        .sheet(isPresented: $adding) { editor(nil) }
        .confirmationDialog("删除后无法恢复", item: $deletion, titleVisibility: .visible) { entries in
            Button("删除", role: .destructive) { perform { try store.remove(entries) } }
        }
    }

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
                    }.disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                .visibilityPriority(.high)
            }
        }
        #if os(macOS)
        .frame(minWidth: 360, minHeight: 240)
        #endif
    }

    private func perform(_ action: () throws -> Void) {
        error = nil
        do {
            try action()
            rows = try store.entries(phrases: phrases)
            selection.removeAll()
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
