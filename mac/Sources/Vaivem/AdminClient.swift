import Foundation

struct Item: Decodable {
    let seq: Int
    let id, dir, kind, name, text, path, state: String
    var title: String { kind == "file" ? name : String(text.prefix(60)).replacingOccurrences(of: "\n", with: " ") }
}
struct Status: Decodable { let paired, publicUp: Bool; let pending: Int }
struct Code: Decodable { let code: String }

struct AdminClient {
    let token: String
    let base = URL(string: "http://127.0.0.1:8789")!

    private func data(_ method: String, _ path: String, _ body: [String: String]? = nil) async throws -> Data {
        var req = URLRequest(url: URL(string: path, relativeTo: base)!)
        req.httpMethod = method
        req.timeoutInterval = 70
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        if let body { req.httpBody = try JSONEncoder().encode(body) }
        let (data, res) = try await URLSession.shared.data(for: req)
        guard let http = res as? HTTPURLResponse, http.statusCode < 300 else { throw URLError(.badServerResponse) }
        return data
    }

    func status() async throws -> Status { try JSONDecoder().decode(Status.self, from: try await data("GET", "/admin/status")) }
    func history(after: Int, wait: Int) async throws -> [Item] {
        try JSONDecoder().decode([Item].self, from: try await data("GET", "/admin/history?after=\(after)&wait=\(wait)"))
    }
    func pairCode() async throws -> String { try JSONDecoder().decode(Code.self, from: try await data("POST", "/admin/pair")).code }
    func disconnect() async throws { _ = try await data("DELETE", "/admin/device") }
    func send(file: URL) async throws { _ = try await data("POST", "/admin/send/file", ["path": file.path]) }
    func send(text: String) async throws { _ = try await data("POST", "/admin/send/text", ["text": text]) }
}
