public struct Candidate: Equatable, Identifiable, Sendable {
    public let index: Int
    public let text: String
    public let comment: String
    public var id: Int { index }

    public init(index: Int, text: String, comment: String = "") {
        self.index = index
        self.text = text
        self.comment = comment
    }
}
