import AppKit

/// Sits over the menu bar icon and accepts dropped files or text.
final class DropView: NSView {
    var onFiles: ([URL]) -> Void = { _ in }
    var onText: (String) -> Void = { _ in }

    override init(frame: NSRect) {
        super.init(frame: frame)
        registerForDraggedTypes([.fileURL, .URL, .string])
    }
    required init?(coder: NSCoder) { nil }

    // clicks must still reach the status button underneath
    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    override func draggingEntered(_ sender: NSDraggingInfo) -> NSDragOperation { .copy }

    override func performDragOperation(_ sender: NSDraggingInfo) -> Bool {
        let pb = sender.draggingPasteboard
        if let urls = pb.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL], !urls.isEmpty {
            onFiles(urls)
            return true
        }
        if let s = pb.string(forType: .string), !s.isEmpty {
            onText(s)
            return true
        }
        return false
    }
}
