// SPDX-License-Identifier: LGPL-2.1-or-later
import CryptoKit
import Foundation

extension Data {
    var transferDigest: String { SHA256.hash(data: self).map { String(format: "%02x", $0) }.joined() }
}

private func digest(_ text: String) -> String { String(Data(text.utf8).transferDigest.prefix(24)) }
private func timestamp() -> Int64 { Int64(Date.now.timeIntervalSince1970 * 1_000) }
private func dictionaryTerm(_ text: String) -> Bool {
    text.wholeMatch(of: /[㐀-鿿a-zA-Z]{2,32}/) != nil ||
    text.wholeMatch(of: /(?:[A-Z]{1,5}v?[0-9]{1,3}[A-Z]?|Android[0-9]{1,2})[㐀-鿿]{0,8}/) != nil
}

// Field names and default omission match Android's PersonalData and WordIndex.
// A stamp identifies a learning event across manual restores and forwarded sync.
struct LearningStamp: Codable, Comparable, Hashable, Sendable {
    var number: Int64?
    var source: String?
    var valid: Bool {
        self == Self() || (1...Int64.max / 2).contains(number ?? 0) &&
            source?.wholeMatch(of: /[0-9a-f]{32}/) != nil
    }
    static func < (left: Self, right: Self) -> Bool {
        (left.number ?? 0, left.source ?? "") < (right.number ?? 0, right.source ?? "")
    }
}

struct LearningPacket: Codable, Sendable {
    typealias Stamp = LearningStamp
    struct Decision: Codable, Equatable, Sendable {
        let stamp: Stamp
        let choice: String
    }
    struct Preferences: Codable, Sendable {
        var cleared: Stamp?
        var decisions: [String: Decision]?
        var removed: [String: Stamp]?
        var legacy: [String: Int]?
        var associationEpoch: Stamp?

        func blocked(_ id: String) -> Bool {
            decisions?[id]?.choice == "Delete" || decisions?[id]?.choice == "Ignore"
        }
    }
    struct Memory: Codable, Equatable, Sendable {
        var epoch: Stamp?
        var prefixes: [String]?
        var parent: Stamp?
        var cuts: [Int]?
        var actual: String?
        var spellings: [String: [String]]?
    }
    struct Receipt: Codable, Equatable, Sendable {
        let key: Stamp
        let time: Int64
        let word: String
        var context: String?
        var rival: String?
        var position: Int?
        var offered: Bool?
        var accepted: Bool?
        var pattern: String?
        var mixed: String?
        var code: String?
        var hit: Bool?
        var undo: Bool?
        var memory: Memory?
        var undoOf: Stamp?
        var prediction: Bool?
        var partial: Bool?
        var derived: Bool?
        var retained: Stamp?
        var personalOffered: Bool?
        var personalPicked: Bool?
    }
    struct Ledger: Codable, Sendable {
        var preferences: Preferences?
        var receipts: [Receipt]?
    }
    struct WordUse: Codable, Equatable, Sendable {
        let word: String
        let code: String
        let latest: Stamp
        let count: Int64
        let time: Int64
        var identity: String { word + "/" + code + "/" + (latest.source ?? "") }
    }

    var format = 2
    var ledger = Ledger()
    var terms = [String: String]()
    var versions = [IgnoredModel]()
    var language = "zh-Hans"
    var uses: [WordUse]?
    // Platform-specific adapter weights never enter the Apple model store.
    struct IgnoredModel: Codable, Sendable {}
    var prefs: Preferences { ledger.preferences ?? Preferences() }
    var rows: [Receipt] { ledger.receipts ?? [] }

    func validate() throws {
        func hash(_ value: String) -> Bool { value.wholeMatch(of: /[a-f0-9]{24}/) != nil }
        let tomorrow = timestamp() + 86_400_000
        guard format == 2, language == "zh-Hans", versions.count <= 5, rows.count <= 30_000,
              Set(rows.map(\.key)).count == rows.count,
              terms.allSatisfy({ dictionaryTerm($1) && digest($1) == $0 }),
              prefs.cleared?.valid != false, prefs.associationEpoch?.valid != false,
              (prefs.removed ?? [:]).count <= 100_000, (prefs.decisions ?? [:]).count <= 100_000,
              (prefs.removed ?? [:]).allSatisfy({ hash($0) && $1.valid }),
              (prefs.decisions ?? [:]).allSatisfy({ hash($0) && $1.stamp.valid &&
                  ["Delete", "Ignore", "Pin", "Normal"].contains($1.choice) }),
              (prefs.legacy ?? [:]).count <= 2048,
              (prefs.legacy ?? [:]).allSatisfy({ $0.wholeMatch(of: /(?:[0-9a-f]{24}){1,2}/) != nil && (1...100).contains($1) })
        else { throw TransferError.invalid }
        for row in rows {
            guard row.key.valid, row.key.number != nil, (1...tomorrow).contains(row.time), hash(row.word),
                  (0...1_000_000).contains(row.position ?? 0),
                  [row.context, row.rival, row.pattern, row.code, row.memory?.actual].compactMap({ $0 }).allSatisfy(hash),
                  row.mixed == nil || row.mixed?.wholeMatch(of: /[0-9a-f]{48}/) != nil,
                  row.memory?.epoch?.valid != false, (row.memory?.epoch ?? Stamp()) < row.key,
                  (row.memory?.prefixes ?? []).count <= 5, (row.memory?.prefixes ?? []).allSatisfy(hash),
                  (row.memory?.cuts ?? []).allSatisfy({ (2...30).contains($0) }),
                  (row.memory?.spellings ?? [:]).count <= 3,
                  (row.memory?.spellings ?? [:]).allSatisfy({ key, ids in
                      (key == "0" || row.memory?.cuts?.map(String.init).contains(key) == true)
                      && (1...2).contains(ids.count) && ids.allSatisfy(hash)
                  }),
                  [row.undoOf, row.memory?.parent, row.retained].compactMap({ $0 }).allSatisfy({
                      $0.valid && $0.source == row.key.source && $0 < row.key
                  }) else { throw TransferError.invalid }
        }
        var identities = Set<String>()
        for use in uses ?? [] {
            guard use.latest.valid, let revision = use.latest.number, (0...revision).contains(use.count),
                  (1...tomorrow).contains(use.time), terms[use.word] != nil, use.code.isEmpty || hash(use.code),
                  identities.insert(use.identity).inserted else { throw TransferError.invalid }
        }
    }

    mutating func merge(_ peer: Self) throws {
        try peer.validate()
        let newest = max(prefs.cleared ?? Stamp(), peer.prefs.cleared ?? Stamp())
        let sources = [self, peer].filter { ($0.prefs.cleared ?? Stamp()) == newest }
        var decisions = [String: Decision]()
        var barriers = [String: Stamp]()
        var legacy = [String: Int]()
        var epoch = Stamp()
        for packet in sources {
            let p = packet.prefs
            epoch = max(epoch, p.associationEpoch ?? Stamp())
            for (id, stamp) in p.removed ?? [:] { barriers[id] = max(barriers[id] ?? Stamp(), stamp) }
            for (id, decision) in p.decisions ?? [:] {
                if let prior = decisions[id], prior.stamp == decision.stamp, prior != decision { throw TransferError.conflict }
                if (decisions[id]?.stamp ?? Stamp()) < decision.stamp { decisions[id] = decision }
            }
            for (id, score) in p.legacy ?? [:] { legacy[id] = max(legacy[id] ?? 0, score) }
        }
        legacy = legacy.filter { barriers[String($0.key.prefix(24))] == nil }
        let rules = Preferences(cleared: newest == Stamp() ? nil : newest,
                                decisions: decisions.isEmpty ? nil : decisions, removed: barriers.isEmpty ? nil : barriers,
                                legacy: legacy.isEmpty ? nil : legacy, associationEpoch: epoch == Stamp() ? nil : epoch)
        var events = [Stamp: Receipt]()
        var words = [String: String]()
        var counts = [String: WordUse]()
        for packet in sources {
            func allowed(_ id: String) -> Bool {
                !rules.blocked(id) && packet.prefs.removed?[id] == barriers[id]
            }
            for (id, word) in packet.terms where allowed(id) { words[id] = word }
            for var row in packet.rows where allowed(row.word) && allowed(row.rival ?? "") {
                if (packet.prefs.associationEpoch ?? Stamp()) != epoch {
                    row.context = nil
                    row.mixed = nil
                    row.memory?.prefixes = nil
                    row.memory?.epoch = nil
                    row.memory?.parent = nil
                    if row.prediction != false && row.memory?.actual == nil { row.code = nil }
                }
                if let old = events[row.key], old != row { throw TransferError.conflict }
                events[row.key] = row
            }
            for count in packet.uses ?? [] where allowed(count.word) {
                if let old = counts[count.identity] {
                    if old.latest > count.latest { continue }
                    if old.latest == count.latest && old != count { throw TransferError.conflict }
                }
                counts[count.identity] = count
            }
        }
        let retained = events.values.sorted { $0.key < $1.key }.suffix(30_000)
        ledger = Ledger(preferences: rules.cleared == nil && rules.decisions == nil && rules.removed == nil &&
                        rules.legacy == nil && rules.associationEpoch == nil ? nil : rules,
                        receipts: retained.isEmpty ? nil : Array(retained))
        terms = words
        uses = counts.isEmpty ? nil : counts.values.sorted { $0.identity < $1.identity }
        versions = []
        try validate()
    }

    // kotlinx.serialization fingerprints compact JSON in declaration order and
    // omits defaults. Map keys are sorted for a stable Android sync checkpoint.
    func checkpoint() throws -> Data {
        let fields = [
            "format ledger terms versions language uses",
            "preferences receipts", "cleared decisions removed legacy associationEpoch",
            "stamp choice", "number source",
            "key time word context rival position offered accepted pattern mixed code hit undo memory undoOf prediction partial derived retained personalOffered personalPicked",
            "epoch prefixes parent cuts actual spellings", "word code latest count time"
        ].map { $0.components(separatedBy: " ") }
        func emit(_ value: Any) throws -> String {
            if let object = value as? [String: Any] {
                let keys = fields.first { order in object.keys.allSatisfy(order.contains) }?
                    .filter { object[$0] != nil } ?? object.keys.sorted()
                return "{" + (try keys.map { key in
                    guard key.wholeMatch(of: /[A-Za-z0-9]+/) != nil, let item = object[key] else { throw TransferError.invalid }
                    return "\"\(key)\":" + (try emit(item))
                }).joined(separator: ",") + "}"
            }
            if let array = value as? [Any] { return "[" + (try array.map(emit)).joined(separator: ",") + "]" }
            let data = try JSONSerialization.data(withJSONObject: value, options: [.fragmentsAllowed, .withoutEscapingSlashes])
            return String(decoding: data, as: UTF8.self)
        }
        guard versions.isEmpty else { throw TransferError.unsupported }
        let raw = try JSONEncoder().encode(self)
        let data = try Data(emit(JSONSerialization.jsonObject(with: raw)).utf8)
        guard data.count <= 128 << 20 else { throw TransferError.tooLarge }
        return data
    }
}

struct LexiconState: Codable {
    static let name = "vocabulary"
    var source = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
    var clock: Int64 = 0
    var packet = LearningPacket()

    mutating func tick() throws -> LearningStamp {
        guard clock < Int64.max / 2 else { throw TransferError.invalid }
        clock += 1
        return LearningStamp(number: clock, source: source)
    }

    mutating func merge(_ packet: LearningPacket) throws {
        try self.packet.merge(packet)
        let p = packet.prefs
        var revisions = [p.cleared, p.associationEpoch].compactMap { $0?.number }
        revisions += (p.removed ?? [:]).values.compactMap(\.number)
        revisions += (p.decisions ?? [:]).values.compactMap(\.stamp.number)
        revisions += packet.rows.compactMap(\.key.number)
        revisions += (packet.uses ?? []).compactMap(\.latest.number)
        clock = max(clock, revisions.max() ?? 0)
    }
}

public struct PersonalLexicon: Sendable {
    let vault: DataVault
    public init(root: URL) { self.init(vault: DataVault(root: root)) }
    init(vault: DataVault) { self.vault = vault }

    private func change(_ edit: (inout LexiconState) throws -> Void) throws {
        try vault.locked {
            var state = try vault.read(LexiconState.name, default: LexiconState())
            try edit(&state)
            try vault.save(state, name: LexiconState.name)
        }
    }

    public func learn(_ word: String, context: String = "", code: String = "") throws {
        guard dictionaryTerm(word), !ClipEntry.isSensitive(word),
              word.firstMatch(of: /(?i)otp|pin|pass(?:word|code)?|token|secret|auth|key|账号|[a-z]{21}/) == nil else { return }
        let id = digest(word)
        try change { state in
            let stamp = try state.tick()
            var packet = state.packet
            var rules = packet.prefs
            if rules.decisions?[id]?.choice == "Ignore" { return }
            if rules.blocked(id) {
                rules.decisions?[id] = .init(stamp: stamp, choice: "Normal")
                packet.ledger.preferences = rules
            }
            let spelling = code.isEmpty ? nil : digest("pinyin:" + code.lowercased())
            let suffix = context.suffix(2)
            let prefix = suffix.count == 2 ? digest("prefix:" + suffix) : nil
            let evidence = LearningPacket.Memory(epoch: rules.associationEpoch ?? .init(), prefixes: prefix.map { [$0] },
                                                 spellings: spelling.map { ["0": [$0]] })
            let row = LearningPacket.Receipt(key: stamp, time: timestamp(), word: id,
                                             context: suffix.isEmpty ? nil : digest(String(suffix)),
                                             position: 1, memory: evidence, prediction: false)
            packet.terms[id] = word
            var rows = packet.rows
            rows.append(row)
            packet.ledger.receipts = Array(rows.suffix(30_000))
            state.packet = packet
        }
    }

    public func forget(_ word: String) throws {
        let id = digest(word)
        try change { state in
            let stamp = try state.tick()
            var tombstone = LearningPacket()
            tombstone.ledger.preferences = .init(cleared: state.packet.prefs.cleared,
                decisions: [id: .init(stamp: stamp, choice: "Delete")], removed: [id: stamp])
            try state.merge(tombstone)
        }
    }

    public func clear() throws {
        try change { state in
            let stamp = try state.tick()
            state.packet = LearningPacket()
            state.packet.ledger.preferences = .init(cleared: stamp)
        }
    }

    public func words() throws -> [String: Int] { try scores(code: "", context: "") }

    public func matches(code: String, context: String) throws -> [String] {
        guard !code.isEmpty || !context.isEmpty else { return [] }
        return try scores(code: code, context: context).sorted {
            $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value
        }.prefix(16).map(\.key)
    }

    private func scores(code: String, context: String) throws -> [String: Int] {
        let packet = try vault.locked(write: false) {
            try vault.read(LexiconState.name, default: LexiconState()).packet
        }
        let key = digest("pinyin:" + code.lowercased())
        let prefix = digest(String(context.suffix(2)))
        let all = code.isEmpty && context.isEmpty
        var counts = [String: Int]()
        if all { for text in packet.terms.values { counts[text] = 1 } }
        var scores = [String: Int]()
        for row in packet.rows {
            guard let word = packet.terms[row.word] else { continue }
            let match = code.isEmpty ? row.context == prefix : row.memory?.spellings?["0"]?.contains(key) == true
            guard all || match else { continue }
            scores[word, default: 0] += row.undo == true ? -1 : 1
        }
        for use in packet.uses ?? [] where use.code == (all ? "" : key) && (all || !code.isEmpty) {
            if let text = packet.terms[use.word] { counts[text] = max(counts[text] ?? 0, Int(min(use.count, 1_000_000))) }
        }
        for (text, value) in scores { counts[text] = max(counts[text] ?? 0, value) }
        return counts.filter { $0.value > 0 }
    }
}
