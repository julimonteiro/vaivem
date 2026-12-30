import AppKit
import UserNotifications

/// Clicking a notification copies text, opens a link or reveals the file.
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    private let center = UNUserNotificationCenter.current()

    func setUp() {
        center.delegate = self
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    func show(_ title: String, _ body: String, info: [String: String] = [:]) {
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = body
        c.userInfo = info
        c.sound = .default
        center.add(UNNotificationRequest(identifier: UUID().uuidString, content: c, trigger: nil))
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        let path = info["path"] as? String ?? ""
        let text = info["text"] as? String ?? ""
        await MainActor.run { act(path: path, text: text) }
    }
}

/// Reveals a received file; a link opens, other text is copied. Files are never opened.
@MainActor func act(path: String, text: String) {
    if !path.isEmpty {
        NSWorkspace.shared.activateFileViewerSelecting([URL(fileURLWithPath: path)])
    } else if !text.isEmpty {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        if let u = webLink(text) { NSWorkspace.shared.open(u) }
    }
}

func webLink(_ s: String) -> URL? {
    let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !t.contains(where: \.isWhitespace), let u = URL(string: t),
          ["http", "https"].contains(u.scheme?.lowercased() ?? ""), u.host != nil else { return nil }
    return u
}
