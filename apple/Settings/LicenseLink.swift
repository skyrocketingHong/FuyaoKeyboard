// SPDX-License-Identifier: LGPL-2.1-or-later
import SwiftUI

struct LicenseLink: View {
    let title: LocalizedStringResource
    let file: String

    init(_ title: LocalizedStringResource, file: String) {
        self.title = title
        self.file = file
    }

    var body: some View {
        NavigationLink {
            ScrollView {
                if let url = Bundle.main.url(forResource: file, withExtension: "txt"),
                   let license = try? String(contentsOf: url, encoding: .utf8) {
                    Text(verbatim: license)
                        #if os(macOS)
                        .font(.callout.monospaced()).lineSpacing(3)
                        #endif
                        .textSelection(.enabled).padding()
                        .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    ContentUnavailableView("无法读取许可文件。", systemImage: "doc.badge.ellipsis")
                }
            }
            .navigationTitle(Text(title))
        } label: {
            #if os(macOS)
            Label { Text(title) } icon: { Image(systemName: "doc.text") }
            #else
            Text(title)
            #endif
        }
    }
}
