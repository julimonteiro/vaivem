import AppKit

@MainActor final class AppDelegate: NSObject, NSApplicationDelegate {
    private let server = ServerProcess()
    private let notifier = Notifier()
    private var menu: MenuController?

    func applicationDidFinishLaunching(_ notification: Notification) {
        notifier.setUp()
        server.start()
        menu = MenuController(client: AdminClient(token: server.token), notifier: notifier)
    }

    func applicationWillTerminate(_ notification: Notification) { server.stop() }
}

MainActor.assumeIsolated {
    let app = NSApplication.shared
    let delegate = AppDelegate()
    app.delegate = delegate
    app.setActivationPolicy(.accessory)
    // run() never returns, so the delegate stays alive
    withExtendedLifetime(delegate) { app.run() }
}
