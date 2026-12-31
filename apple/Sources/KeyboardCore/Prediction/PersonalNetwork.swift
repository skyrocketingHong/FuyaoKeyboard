// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Local residual on the same 24 + 24 hex-digest features as PersonalNetwork.kt.
/// Neither text nor embedding IDs from the public model are stored here.
struct PersonalNetwork: Codable {
    struct Sample {
        let selected: String
        let rival: String
        let context: String
        let spelling: String
        let recency: Double
    }

    private static let inputs = 48
    private static let width = 8
    private var hidden: [Double]
    private var output: [String: [Double]]

    var validForSync: Bool {
        hidden.count == Self.width * Self.inputs && hidden.allSatisfy { (-1...1).contains($0) } &&
        output.count <= 2048 && output.allSatisfy { id, values in
            id.wholeMatch(of: /[0-9a-f]{24}/) != nil && values.count == Self.width &&
            values.allSatisfy { (-0.5...0.5).contains($0) }
        }
    }

    static func decay(_ date: Date?, now: Date) -> Double {
        exp(-max(0, now.timeIntervalSince(date ?? now)) / (45 * 86_400))
    }

    private static func features(_ context: String, _ spelling: String) -> [Double] {
        var x = [Double](repeating: 0, count: inputs)
        for (offset, digest) in [(0, context), (24, spelling)] where digest.utf8.count == 24 {
            for (i, byte) in digest.utf8.enumerated() {
                let nibble: UInt8
                switch byte {
                case 48...57: nibble = byte - 48
                case 97...102: nibble = byte - 87
                default: continue
                }
                x[offset + i] = (Double(nibble) - 7.5) / 7.5
            }
        }
        return x
    }

    private func encode(_ input: [Double]) -> [Double] {
        var result = [Double](repeating: 0, count: Self.width)
        guard hidden.count == Self.width * Self.inputs else { return result }
        for j in result.indices {
            var sum = 0.0
            for i in input.indices { sum += input[i] * hidden[j * Self.inputs + i] }
            result[j] = tanh(sum)
        }
        return result
    }

    private static func dot(_ head: [Double], _ encoded: [Double]) -> Double {
        zip(head, encoded).reduce(0) { $0 + $1.0 * $1.1 }
    }

    func score(_ id: String, context: String, spelling: String) -> Double {
        guard let head = output[id], head.count == Self.width else { return 0 }
        let value = Self.dot(head, encode(Self.features(context, spelling)))
        return max(-0.6, min(0.6, value))
    }

    /// Rebuild only from retained training pairs. Held-out rows never enter the
    /// word shortlist, the hidden layer or the output heads.
    static func fit(_ samples: [Sample], weights: [String: Double], allowed: () -> Bool) throws -> Self {
        var counts = [String: Int]()
        for row in samples {
            counts[row.selected, default: 0] += 1
            counts[row.rival, default: 0] += 1
        }
        let words = counts.filter { $0.value >= 2 }.sorted {
            $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value
        }.prefix(2048)
        var seed: UInt64 = 273
        let initial = (0..<(inputs * width)).map { _ -> Double in
            seed = seed &* 6364136223846793005 &+ 1
            return Double(seed >> 32) / Double(UInt32.max) * 0.30 - 0.15
        }
        var network = Self(hidden: initial, output: Dictionary(uniqueKeysWithValues:
            words.map { ($0.key, [Double](repeating: 0, count: width)) }))
        for epoch in 1...3 {
            for (index, row) in samples.enumerated() {
                if index.isMultiple(of: 64) {
                    try Task.checkCancellation()
                    guard allowed() else { throw TransferError.access }
                }
                guard var chosen = network.output[row.selected], var rival = network.output[row.rival] else { continue }
                let x = features(row.context, row.spelling)
                let h = network.encode(x)
                let margin = (weights[row.selected] ?? 0) - (weights[row.rival] ?? 0) + dot(chosen, h) - dot(rival, h)
                let step = 0.035 * row.recency / (Double(epoch) * (1 + exp(margin)))
                for j in h.indices {
                    let gradient = step * (chosen[j] - rival[j]) * (1 - h[j] * h[j])
                    for i in x.indices {
                        let k = j * inputs + i
                        network.hidden[k] = max(-1, min(1, network.hidden[k] + gradient * x[i]))
                    }
                    chosen[j] = max(-0.5, min(0.5, chosen[j] + step * h[j]))
                    rival[j] = max(-0.5, min(0.5, rival[j] - step * h[j]))
                }
                network.output[row.selected] = chosen
                network.output[row.rival] = rival
            }
        }
        return network
    }
}
