// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

@Test func pathsJoinPhrasesAndResolveMixedInitials() throws {
    let graph = try PinyinGraph(data: Data("""
    今晚\tjin wan\t2900
    一起\tyi qi\t2500
    吃饭\tchi fan\t1400
    出发\tchu fa\t1600
    扶摇键盘\tfu yao jian pan\t4200
    西安\txi an\t1200
    方案\tfang an\t1350
    中国\tzhong guo\t5500
    长沙\tchang sha\t3600
    阿姨\ta yi\t850
    行业\thang ye\t4000
    行业\txing ye\t20
    西\txi\t100
    \n
    """.dropLast().utf8))
    for code in ["jwyqcf", "jinwyiqichf", "jinwanyiqichf", "jwyqchf"] {
        let phrases = try graph.lookup(code)
        #expect(Set(phrases.map(\.text)) == ["今晚一起出发", "今晚一起吃饭"])
        #expect(phrases.allSatisfy { $0.frequency == nil && $0.abbreviated })
    }
    for (input, word) in [("fyjp", "扶摇键盘"), ("fuyaojp", "扶摇键盘"), ("xa", "西安"),
                          ("fa", "方案"), ("zhg", "中国"), ("chsh", "长沙"), ("ay", "阿姨"),
                          ("hy", "行业"), ("xy", "行业")] {
        #expect(try graph.lookup(input).first?.text == word)
    }
    let whole = try #require(graph.lookup("fuyaojianpan").first)
    #expect(whole.text == "扶摇键盘" && whole.frequency == 4200 && !whole.abbreviated)
    #expect(try graph.lookup("jwyq").first?.text == "今晚一起")
    for bad in ["", "x", "fYjp", "fyjp1", "fuy", "fyjpx", String(repeating: "a", count: 129)] {
        #expect(try graph.lookup(bad).isEmpty)
    }
}

@Test func malformedOrDuplicateGraphEntriesAreRejected() throws {
    for invalid in ["", "\n", "甲\tjia\t1", "甲\tJia\t10\n", "甲\tjia  \t10\n",
                    "甲\tjia\t0\n", "甲\tjia\t10000001\n", "甲\tjia\t-1\n",
                    "甲\tjia jia\t1\n", "甲\tabcdefg\t1\n", "甲\tjia\t1\n甲\tjia\t2\n",
                    "甲2\tjia er\t1\n", "甲\tjia\t1\n\n", "甲\tjia\t1\r\n"] {
        #expect(throws: ModelFailure.invalidPackage) { try PinyinGraph(data: Data(invalid.utf8)) }
    }
    #expect(throws: ModelFailure.invalidPackage) { try PinyinGraph(data: Data([0xff, 10])) }
    #expect(throws: ModelFailure.invalidPackage) { try PinyinGraph(data: Data(repeating: 10, count: PinyinGraph.limit + 1)) }
}

@Test func contextReservationDoesNotTruncateCandidates() {
    let full = [2] + Array(384..<447)
    for length in [1, 3, 15, 32, 64] {
        let kept = KeyboardModel.scoringPrefix(full, longest: length)
        #expect(kept.count + length - 1 == 64)
        #expect(kept.first == 2)
        #expect(kept.dropFirst() == full.suffix(64 - length))
    }
}

@Test func modelCompatibilityValidatesABIAndCapabilitiesInsteadOfWeightVersion() throws {
    let operations = ["ranking", "prediction", "generation", "correction", "abbreviation"]
    let tensors = ["vocab_size": 16384, "context_length": 256, "width": 512, "ffn_width": 1408,
                   "layers": 6, "heads": 8, "kv_heads": 4]
    let fields: [String: Any] = [
        "format": 5, "modelVersion": "6.0.0-smoke.1", "language": "zh-Hans", "window": 64,
        "files": ["paths.tsv": String(repeating: "a", count: 64)], "ranker": "v6",
        "runtime": "fuyao-gqa-v1", "architecture": tensors, "maxCandidates": 16,
        "capabilities": operations, "parameters": 28_978_160
    ]
    func read(_ changes: [String: Any]) throws -> KeyboardModelManifest.Runtime {
        let data = try JSONSerialization.data(withJSONObject: fields.merging(changes) { _, value in value })
        return try JSONDecoder().decode(KeyboardModelManifest.self, from: data).implementation()
    }
    #expect(try read([:]) == .v6)
    let wider = tensors.merging(["ffn_width": 2048, "context_length": 512]) { _, value in value }
    #expect(try read(["modelVersion": "7.2.19+release.1", "parameters": 33_000_000, "architecture": wider]) == .v6)
    let invalid: [[String: Any]] = [
        ["capabilities": operations + ["prediction"]], ["capabilities": Array(operations.dropLast())],
        ["capabilities": ["unknown"] + operations.dropFirst()], ["capabilities": NSNull()],
        ["architecture": tensors.merging(["layers": 5]) { _, value in value }],
        ["runtime": "unknown"], ["format": 7], ["window": 128], ["ranker": "v5"], ["maxCandidates": 17],
        ["files": [:] as [String: String]], ["modelVersion": "06.0.0"], ["modelVersion": "6.0"],
        ["modelVersion": "6.0.0-rc.02"], ["modelVersion": "6.0.0-"], ["modelVersion": "6.0.0+"]
    ]
    for changes in invalid { #expect(throws: ModelFailure.unsupported) { try read(changes) } }
    #expect(throws: ModelFailure.invalidPackage) { try read(["format": 4]) }
}

@Test func candidateFeaturesKeepOriginalRanksAndPronunciationMetadata() throws {
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
    defer { try? FileManager.default.removeItem(at: root) }
    var vocabulary = ["<pad>", "<unk>", "<bos>", "<eos>"]
    vocabulary += (4..<128).map { "<\($0)>" }
    vocabulary += (0..<256).map { String(format: "<0x%02X>", $0) }
    vocabulary += (384..<16384).map { String(UnicodeScalar(0x4e00 + $0)!) }
    for (i, value) in ["西", "安", "先", "惜"].enumerated() { vocabulary[384 + i] = value }
    try JSONEncoder().encode(vocabulary).write(to: root.appending(path: "vocabulary.json"))
    try JSONEncoder().encode(Array(repeating: 100, count: 16384)).write(to: root.appending(path: "costs.json"))
    try JSONEncoder().encode(["xi", "an"]).write(to: root.appending(path: "syllables.json"))
    let codec = try HybridCodec(folder: root)
    let base = [Candidate(index: 7, text: "先"), Candidate(index: 9, text: "惜")]
    let synthetic = Candidate(index: -1000, text: "西安")
    let repaired = Candidate(index: -55, text: "想", comment: "↺ i>u")
    let paths = try PinyinGraph(data: Data("西安\txi an\t1500\n".utf8)).lookup("xian")
    let data = codec.pack([2], "xian", [base[0], synthetic, repaired, base[1]], [-1, -2, -3, -4],
                          native: base, paths: paths)
    #expect(data.count == 1120)
    #expect(Array(data[64..<68]) == [24, 9, 1, 14])
    #expect(Array(data[192..<194]) == [2, 3])
    #expect(Array(data[224..<228]) == [1, 1, 2, 2])
    #expect(Array(data[432..<448]) == [-200, 0, 731, 1, 0, 0, 2, 2, 0, 1, 0, 0, 0, 0, 2, 0])
    #expect(Array(data[480..<486]) == [-300, 0, 0, 0, 3, 2])
    #expect(data[529] == 2)
}

@Test func directAbbreviationSurvivesBothLimitsWithoutChangingNativeOrLeadingSlots() {
    let paths = ["甲乙", "甲丙", "乙丙", "甲丁", "乙丁", "丙丁", "丁戊", "丙戊"].enumerated().map { i, text in
        PinyinGraph.Match(text: text, frequency: i == 4 ? nil : i + 1, cost: 1, abbreviated: i != 5)
    }
    // The native menu already contains the most frequent abbreviation.
    let native = Candidate(index: 0, text: "丙戊")
    var generated = paths.dropLast().enumerated().map { Candidate(index: -1000 - $0, text: $1.text) }
    let original = generated
    KeyboardModel.reserveAbbreviation(in: &generated, paths: paths, slots: 6)
    #expect(generated.prefix(5) == original.prefix(5))
    #expect(generated[5] == original[6])
    var ranked = Array(generated.prefix(6))
    KeyboardModel.reserveAbbreviation(in: &ranked, paths: paths, slots: 3)
    #expect(Array(ranked.prefix(3)) == [original[0], original[1], original[6]])
    #expect(!ranked.contains { $0.text == native.text })
    let kept = ranked
    KeyboardModel.reserveAbbreviation(in: &ranked, paths: paths, slots: 3)
    #expect(ranked == kept)
    var noMatch = original
    KeyboardModel.reserveAbbreviation(in: &noMatch, paths: [paths[4], paths[5], paths[7]], slots: 3)
    #expect(noMatch == original)
}

@Test func latticeUsesThePreviousScalarBeforePruningAndReusesOnlyValidCuts() throws {
    let paths = Data("""
    今晚\tjin wan\t2900
    一起\tyi qi\t2500
    吃饭\tchi fan\t1400
    出发\tchu fa\t1600
    西安\txi an\t1200
    \n
    """.dropLast().utf8)
    var data = Data(repeating: 0, count: SearchWeights.bytes)
    func put(_ scalar: Unicode.Scalar, in table: Int, value: Float) {
        let start = (table * 4096 + Int(scalar.value % 4096)) * 64
        withUnsafeBytes(of: value.bitPattern.littleEndian) {
            data.replaceSubrange(start..<(start + 4), with: $0)
        }
    }
    put("起", in: 0, value: 2)
    put("吃", in: 1, value: 3)
    let weights = try SearchWeights(data)
    #expect(weights.transition(0x8d77, 0x5403) == 3)
    let graph = try PinyinGraph(data: paths, weights: weights)
    #expect(try graph.lookup("cf").first?.text == "出发")
    #expect(try graph.lookup("cf", context: "一起").first?.text == "吃饭")
    #expect(try graph.lookup("jwyqcf").first?.text == "今晚一起吃饭")
    for code in ["jw", "jwyq", "jwyqchf", "jwyqcf", "jwyqcf", "jinwanyiqicf", "xa", "cf"] {
        for reduced in [true, false] {
            let cold = try PinyinGraph(data: paths, weights: weights).lookup(code, reduced: reduced)
            #expect(try graph.lookup(code, reduced: reduced) == cold)
        }
    }
    graph.reset()
    #expect(try graph.lookup("cf").first?.text == "出发")
    #expect(throws: ModelFailure.invalidPackage) { try SearchWeights(data.dropLast()) }
    for invalid: Float in [.nan, .infinity, -.infinity, 8.1, -8.1] {
        put("起", in: 0, value: invalid)
        #expect(throws: ModelFailure.invalidPackage) { try SearchWeights(data) }
    }
}

@Test func formatSixBindsEachProfileToItsDecoderCacheAndSearchTable() throws {
    let digest = String(repeating: "0", count: 64)
    let caps = ["ranking", "prediction", "generation", "correction", "abbreviation", "lattice"]
    func read(_ layers: Int, _ width: Int, _ parameters: Int,
              changes: [String: Any] = [:]) throws -> KeyboardModelManifest {
        let fields: [String: Any] = [
            "format": 6, "modelVersion": "6.1.0", "language": "zh-Hans", "window": 64,
            "files": ["paths.tsv": digest, "search.bin": digest], "ranker": "v61",
            "runtime": "fuyao-gqa-v2", "maxCandidates": 16, "capabilities": caps, "parameters": parameters,
            "architecture": ["layers": layers, "width": 512, "ffn_width": width, "heads": 8, "kv_heads": 4,
                             "context_length": 256, "vocab_size": 16_384]
        ]
        let data = try JSONSerialization.data(withJSONObject: fields.merging(changes) { _, value in value })
        return try JSONDecoder().decode(KeyboardModelManifest.self, from: data)
    }
    for (layers, width, count) in [(6, 1408, 29_109_232), (12, 1344, 45_630_448), (16, 1472, 60_183_536)] {
        let manifest = try read(layers, width, count)
        #expect(try manifest.implementation() == .v61)
        #expect(manifest.cacheShape == [layers * 2, 4, 64, 64])
        #expect(throws: ModelFailure.unsupported) { try read(layers, width, count - 1).implementation() }
        #expect(throws: ModelFailure.unsupported) { try read(layers, width + 1, count).implementation() }
    }
    for changes: [String: Any] in [["files": ["paths.tsv": digest]], ["runtime": "fuyao-gqa-v1"],
                                  ["ranker": "v6"], ["capabilities": Array(caps.dropLast())]] {
        #expect(throws: ModelFailure.unsupported) { try read(6, 1408, 29_109_232, changes: changes).implementation() }
    }
}

@Test func onlyVerifiedFlypyAndT9ReadingsReachTheLattice() throws {
    let adapter = SpellingAdapter(syllables: ["ni", "mi", "hao", "zhong", "guo", "a", "ang", "ou", "da"])
    let graph = try PinyinGraph(data: Data("你好\tni hao\t1000\n米好\tmi hao\t600\n中国\tzhong guo\t500\n".utf8))
    let native = [Candidate(index: 3, text: "你好")]
    func resolve(_ code: String, schema: String = "double_pinyin_flypy") -> String? {
        adapter.resolve(code, schema: schema, native: native, graph: graph)
    }
    #expect(resolve("nihc") == "nihao")
    #expect(resolve("vsgo") == "zhongguo")
    #expect(resolve("aaahou") == "aangou")
    #expect(resolve("64426", schema: "t9") == "nihao")
    #expect(adapter.resolve("64426", schema: "t9", native: [], graph: graph) == nil)
    #expect(resolve("nih") == nil)
    #expect(resolve("nihc", schema: "double_pinyin") == nil)
    #expect(resolve("64426", schema: "other_t9") == nil)
    #expect(resolve("644261", schema: "t9") == nil)
}
