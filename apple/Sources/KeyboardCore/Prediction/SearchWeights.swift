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

    func transition(_ left: UInt32, _ right: UInt32) -> Double {
        let lhs = Int(left % 4096) * 16
        let rhs = (4096 + Int(right % 4096)) * 16
        var score = 0.0
        for i in 0..<16 { score += Double(values[lhs + i]) * Double(values[rhs + i]) }
        return min(3, max(-3, score))
    }
}
