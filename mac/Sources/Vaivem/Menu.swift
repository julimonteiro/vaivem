import AppKit

@MainActor final class MenuController: NSObject, NSMenuDelegate {
    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
    private let client: AdminClient
    private let notifier: Notifier
    private var status: Status?
    private var recent: [Item] = []

    init(client: AdminClient, notifier: Notifier) {
        self.client = client
        self.notifier = notifier
        super.init()
        if let button = item.button {
            button.image = NSImage(systemSymbolName: "arrow.up.arrow.down.circle", accessibilityDescription: "Vaivém")
            let drop = DropView(frame: button.bounds)
            drop.autoresizingMask = [.width, .height]
            drop.onFiles = { [weak self] in self?.send(files: $0) }
            drop.onText = { [weak self] in self?.send(text: $0) }
            button.addSubview(drop)
        }
        let menu = NSMenu()
        menu.delegate = self
        item.menu = menu
        Task { await watch() }
    }

    /// Follows the history; what was there at launch is listed but not announced.
    private func watch() async {
        var last = 0
        var first = true
        while true {
            do {
                status = try await client.status()
                let items = try await client.history(after: last, wait: first ? 0 : 25)
                for i in items {
                    last = max(last, i.seq)
                    recent.removeAll { $0.id == i.id } // a later state of the same item
                    recent.insert(i, at: 0)
                    if !first && i.dir == "out" && i.state == "failed" {
                        notifier.show("Não chegou no celular", "\(i.title) mudou ou foi apagado antes de ser baixado")
                    }
                    if !first && i.dir == "in" {
                        notifier.show(i.kind == "file" ? "Arquivo recebido" : "Texto recebido", i.title,
                                      info: i.kind == "file" ? ["path": i.path] : ["text": i.text])
                    }
                }
                recent = Array(recent.prefix(10))
                first = false
            } catch {
                status = nil
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        let line: String
        if let s = status {
            if !s.publicUp { line = "Sem acesso externo (Docker parado?)" }
            else if !s.paired { line = "Nenhum celular pareado" }
            else if s.pending > 0 { line = "\(s.pending) aguardando o celular" }
            else { line = "Pronto" }
        } else { line = "Servidor parado" }
        menu.addItem(NSMenuItem(title: line, action: nil, keyEquivalent: ""))
        menu.addItem(.separator())
        add(menu, "Enviar arquivo…", #selector(pickFile))
        add(menu, "Enviar o que está copiado", #selector(sendClipboard))
        if !recent.isEmpty {
            menu.addItem(.separator())
            for i in recent {
                let m = add(menu, (i.state == "failed" ? "✕ " : i.dir == "in" ? "↓ " : "↑ ") + i.title, #selector(openRecent(_:)))
                m.representedObject = [i.kind == "file" ? i.path : "", i.text]
            }
        }
        menu.addItem(.separator())
        add(menu, "Parear celular…", #selector(pair))
        if status?.paired == true { add(menu, "Desconectar celular", #selector(disconnect)) }
        add(menu, "Sair", #selector(quit))
    }

    @discardableResult private func add(_ menu: NSMenu, _ title: String, _ action: Selector) -> NSMenuItem {
        let m = NSMenuItem(title: title, action: action, keyEquivalent: "")
        m.target = self
        menu.addItem(m)
        return m
    }

    private func send(files: [URL]) {
        Task {
            for f in files {
                do { try await client.send(file: f) }
                catch { notifier.show("Não foi possível enviar", "\(f.lastPathComponent) (pastas não são aceitas)") }
            }
        }
    }

    private func send(text: String) {
        Task {
            do { try await client.send(text: text) }
            catch { notifier.show("Não foi possível enviar", "Texto grande demais ou servidor parado") }
        }
    }

    @objc private func pickFile() {
        NSApp.activate(ignoringOtherApps: true)
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        if panel.runModal() == .OK { send(files: panel.urls) }
    }

    @objc private func sendClipboard() {
        let pb = NSPasteboard.general
        if let urls = pb.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !urls.isEmpty {
            send(files: urls)
        } else if let s = pb.string(forType: .string), !s.isEmpty {
            send(text: s)
        }
    }

    @objc private func openRecent(_ sender: NSMenuItem) {
        guard let v = sender.representedObject as? [String] else { return }
        act(path: v[0], text: v[0].isEmpty ? v[1] : "")
    }

    @objc private func pair() {
        Task {
            guard let code = try? await client.pairCode() else { return }
            NSApp.activate(ignoringOtherApps: true)
            let a = NSAlert()
            a.messageText = code
            a.informativeText = "Digite este código no app do celular. Vale por 5 minutos e uma única vez."
            a.addButton(withTitle: "OK")
            a.runModal()
        }
    }

    @objc private func disconnect() {
        Task { try? await client.disconnect(); status = try? await client.status() }
    }

    @objc private func quit() { NSApp.terminate(nil) }
}
