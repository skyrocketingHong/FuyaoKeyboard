import Foundation

/// Stores only aggregate feedback in the local encrypted vault. Never migrates device calibration.
public struct PersonalRanking: Sendable {
    private struct State: Codable {
        var counts = [String: Int]()
        var corrections = [String: Int]()
        var history = [String: [String]]()
        var versions = [[String: Double]]()
        var trained = 0
    }
    private let vault: DataVault
    private let name = "ranking.v1"
    public init(root: URL) { vault = DataVault(root: root) }
    private func read() throws -> State { try vault.read(name, default: State()) }
    private func update(_ edit: (inout State) throws -> Void) throws {
        try vault.locked {
            var state = try read()
            try edit(&state)
            try vault.save(state, name: name)
        }
    }

    func selected(word: String, rival: String?, corrected: String?) throws {
        guard word.wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { return }
        try update { data in
            if let rival, word != rival {
                data.counts[word, default: 0] += 1
            }
            if let corrected { data.corrections[corrected, default: 0] += 1 }
        }
    }

    public func train() throws {
        try update { data in
            let total = data.counts.values.reduce(0, +)
            guard total > data.trained else { throw TransferError.empty }
            var weights = [String: Double]()
            for (term, count) in data.counts {
                weights[term] = log1p(Double(count)) / log1p(Double(total))
            }
            data.versions = Array((data.versions + [weights]).suffix(5))
            data.trained = total
        }
    }

    public func rollBack() throws {
        try update {
            guard !$0.versions.isEmpty else { throw TransferError.empty }
            $0.versions.removeLast()
            $0.trained = 0
        }
    }

    public func clear() throws { try update { $0 = State() } }

    public func indexHistory() throws {
        let root = vault.root.appending(path: "RimeUser/sync")
        guard let entries = FileManager.default.enumerator(at: root, includingPropertiesForKeys: [.isRegularFileKey]) else {
            throw TransferError.empty
        }
        var index = [String: [String]]()
        for case let url as URL in entries where url.lastPathComponent.hasSuffix(".userdb.txt") {
            let info = try url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey, .isSymbolicLinkKey])
            guard info.isRegularFile == true, info.isSymbolicLink != true,
                  (info.fileSize ?? 0) <= 32 << 20 else { continue }
            let contents = try String(contentsOf: url, encoding: .utf8)
            for line in contents.split(whereSeparator: \.isNewline) where !line.hasPrefix("#") {
                let parts = line.split(separator: "\t")
                guard parts.count >= 3, !parts[2].hasPrefix("c=-"),
                      parts[0].wholeMatch(of: /[㐀-鿿]{1,32}/) != nil else { continue }
                let code = parts[1].replacingOccurrences(of: " ", with: "")
                guard code.wholeMatch(of: /[a-z]{1,128}/) != nil else { continue }
                if index[code, default: []].count < 16 { index[code, default: []].append(String(parts[0])) }
            }
        }
        guard !index.isEmpty else { throw TransferError.empty }
        try update { $0.history = index }
    }

    func apply(to words: [Candidate], code: String, context: String, includeHistory: Bool) throws -> [Candidate] {
        let extra = try PersonalLexicon(root: vault.root).matches(code: code, context: context)
        let data = try vault.locked(write: false) { try read() }
        var result = words
        var known = Set(words.map(\.text))
        let history = includeHistory ? (data.history[code] ?? []) : []
        for word in (extra + history).prefix(16) where known.insert(word).inserted {
            result.append(Candidate(index: -100 - result.count, text: word, comment: "★"))
        }
        guard let weights = data.versions.last else { return result }
        return result.enumerated().sorted {
            Double($0.offset) - (weights[$0.element.text] ?? 0) * 3 <
            Double($1.offset) - (weights[$1.element.text] ?? 0) * 3
        }.map(\.element)
    }
}
