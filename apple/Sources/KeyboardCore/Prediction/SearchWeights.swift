// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Format 6. Two 4096 × 16 little-endian embedding tables. A transition
/// crosses the boundary between the last accepted scalar and a new word.
struct SearchWeights {
    static let file = "search.bin"
    static let bytes = 2 * 4096 * 16 * MemoryLayout<Float>.size
    private let values: [Float]

    init(_ data: Data) throws {
        guard data.count == Self.bytes else { throw ModelFailure.invalidPackage }
        values = try data.withUnsafeBytes { bytes in
            try stride(from: 0, to: bytes.count, by: 4).map { offset in
                let bits = bytes.loadUnaligned(fromByteOffset: offset, as: UInt32.self)
                let value = Float(bitPattern: UInt32(littleEndian: bits))
                guard value.isFinite, abs(value) <= 8 else { throw ModelFailure.invalidPackage }
                return value
            }
        }
    }

    /// Use the previous decoder distribution exactly once, outside the beam.
    func contextQuery(tokens: [String], logits: [Float]) -> [Float] {
        let high = logits.max() ?? 0
        var mass = [UInt32: Double]()
        for id in 384..<tokens.count {
            guard let first = tokens[id].unicodeScalars.first?.value, (0x4e00...0x9fff).contains(first) else { continue }
            mass[first, default: 0] += exp(Double(logits[id] - high))
        }
        let cutoff = (mass.values.max() ?? 0) * exp(-12.0)
        let heads = mass.filter { $0.value > cutoff }.sorted {
            $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value
        }.prefix(64)
        var query = [Double](repeating: 0, count: 16)
        let total = heads.reduce(0.0) { $0 + $1.value }
        for (id, weight) in heads where total > 0 {
            let offset = (4096 + Int(id % 4096)) * 16
            for i in query.indices { query[i] += (weight / total) * Double(values[offset + i]) }
        }
        return query.map(Float.init)
    }

    func transition(_ left: UInt32, _ right: UInt32, query: [Float]? = nil) -> Double {
        let lhs = Int(left % 4096) * 16
        let rhs = (4096 + Int(right % 4096)) * 16
        var score = 0.0
        for i in 0..<16 { score += (Double(values[lhs + i]) + Double(query?[i] ?? 0)) * Double(values[rhs + i]) }
        return min(3, max(-3, score))
    }
}
