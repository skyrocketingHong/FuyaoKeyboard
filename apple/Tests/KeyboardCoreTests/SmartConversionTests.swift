import Foundation
import Testing
@testable import KeyboardCore

@MainActor struct SmartConversionTests {
    @Test func sameCasesAsFuyaoRime() throws {
        let source = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent().appending(path: "shared/ConversionCases.tsv")
        let data = try String(contentsOf: source, encoding: .utf8)
        for line in data.split(separator: "\n") {
            let fields = line.split(separator: "\t").map(String.init)
            try #require(fields.count >= 2)
            let results = SmartConversion.results(fields[1], manual: fields[0] == "manual", pinyin: fields[0] == "pinyin")
            #expect(results.count == Set(results).count)
            if fields.count == 2 { #expect(results.isEmpty, "Unexpected conversion for \(fields[1])") }
            for expected in fields.dropFirst(2) {
                #expect(results.contains(expected), "Missing \(expected) for \(fields[1])")
            }
        }
    }

    @Test func localProvidersAndBounds() {
        let id = SmartConversion.results("唯一标识符").first
        #expect(id.flatMap(UUID.init(uuidString:)) != nil)
        let holiday = SmartConversion.results("二零二六年二月十七日")
        #expect(holiday.contains { $0.contains("正月") })
        #expect(!holiday.contains { $0.contains("\t") })
        for input in ["", "\t2026-12-01", "1\n2", "U+0000", "U+D800", String(repeating: "元", count: 600)] {
            #expect(SmartConversion.results(input, manual: true).isEmpty)
        }
    }
}
