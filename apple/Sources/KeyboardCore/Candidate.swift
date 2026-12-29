public struct Candidate: Equatable, Identifiable, Sendable {
    public let index: Int
    public let text: String
    public let comment: String
    public var id: Int { index }
    // Rime uses non-negative indices, suggestions and corrections use small negatives.
    public var isConversion: Bool { index < Int.min / 2 }

    public init(index: Int, text: String, comment: String = "") {
        self.index = index
        self.text = text
        self.comment = comment
    }
}
