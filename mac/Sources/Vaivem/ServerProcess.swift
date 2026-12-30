import Foundation

/// Runs the bundled server. Its stdin stays open while we live, so it exits with us.
final class ServerProcess {
    let token: String = (0..<32).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
    private var process: Process?
    private var stdin: Pipe?
    private var stopping = false

    func start() {
        guard let url = Bundle.main.url(forResource: "vaivem-server", withExtension: nil) else { return }
        let p = Process()
        p.executableURL = url
        var env = ProcessInfo.processInfo.environment
        env["VAIVEM_ADMIN_TOKEN"] = token
        p.environment = env
        // a new pipe each time: the previous one is closed once its process has run
        stdin = Pipe()
        p.standardInput = stdin
        p.terminationHandler = { [weak self] _ in
            self?.restartLater()
        }
        do { try p.run(); process = p } catch {
            NSLog("server failed to start: \(error)")
            restartLater()
        }
    }

    private func restartLater() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in
            if self?.stopping == false { self?.start() }
        }
    }

    func stop() {
        stopping = true
        process?.terminate()
    }
}
