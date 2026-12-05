package vdoc.renderer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.text.Text;

/**
 * Mouse selection and copy for rendered text. Drag inside a line to select part of it, double-click to
 * select the line, and use {@link #selectAll()} / {@link #copy()} for keyboard shortcuts.
 */
public final class TextSelection {

    private static final Color HIGHLIGHT = Color.rgb(66, 133, 244, 0.35);

    /** Selectable texts per document node, in document order; a paragraph's rewrapped lines are swapped in. */
    private final Map<String, List<Entry>> entries = new LinkedHashMap<>();
    private Entry active;
    private boolean all;

    TextSelection(Pane owner) {
        owner.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            if (!(e.getTarget() instanceof Text)) clear();
        });
    }

    private static final class Entry {
        final Text text;
        final Path highlight = new Path();
        int anchor, caret;

        Entry(Text text) {
            this.text = text;
            highlight.setFill(HIGHLIGHT);
            highlight.setStroke(null);
            highlight.setMouseTransparent(true);
            highlight.setManaged(false);
        }

        void show(int from, int to) {
            int a = Math.min(from, to), b = Math.max(from, to);
            highlight.getElements().setAll(a == b ? List.of() : List.of(text.rangeShape(a, b)));
        }

        void refresh() {
            show(anchor, caret);
        }

        String selected() {
            int a = Math.min(anchor, caret), b = Math.max(anchor, caret);
            return text.getText().substring(a, b);
        }
    }

    void register(String id, Text text, Group group) {
        entries.computeIfAbsent(id, k -> new ArrayList<>()).add(entry(text, group));
    }

    /** Holds a node's place in document order before it has any text (a paragraph, ahead of its lines). */
    void reserve(String id) {
        entries.putIfAbsent(id, new ArrayList<>());
    }

    /** Replaces the texts registered under {@code id}; each must already be a child of {@code group}. */
    void replace(String id, List<Text> texts, Group group) {
        List<Entry> old = entries.computeIfAbsent(id, k -> new ArrayList<>());
        for (Entry e : old) {
            if (e == active) active = null;
            if (e.highlight.getParent() instanceof Group g) g.getChildren().remove(e.highlight);
        }
        old.clear();
        for (Text t : texts) old.add(entry(t, group));
        if (all) selectAll();
    }

    private Entry entry(Text text, Group group) {
        Entry e = new Entry(text);
        group.getChildren().add(group.getChildren().indexOf(text), e.highlight);
        if (text.getCursor() == null) text.setCursor(Cursor.TEXT); // links keep their hand
        text.xProperty().addListener((o, a, b) -> e.refresh());
        text.yProperty().addListener((o, a, b) -> e.refresh());
        text.setOnMousePressed(ev -> {
            clear();
            active = e;
            e.anchor = e.caret = index(text, ev);
            if (ev.getClickCount() == 2) {
                e.anchor = 0;
                e.caret = text.getText().length();
            }
            e.refresh();
        });
        text.setOnMouseDragged(ev -> {
            if (active != e) return;
            e.caret = index(text, ev);
            e.refresh();
        });
        return e;
    }

    private Iterable<Entry> all() {
        return entries.values().stream().flatMap(List::stream).toList();
    }

    private static int index(Text text, MouseEvent ev) {
        return text.hitTest(new Point2D(ev.getX(), ev.getY())).getInsertionIndex();
    }

    public void selectAll() {
        clear();
        all = true;
        for (Entry e : all()) {
            e.anchor = 0;
            e.caret = e.text.getText().length();
            e.refresh();
        }
    }

    public void clear() {
        all = false;
        active = null;
        for (Entry e : all()) {
            e.anchor = e.caret = 0;
            e.refresh();
        }
    }

    /** Currently selected text; with select-all, visible lines joined by newlines in document order. */
    public String selectedText() {
        if (all) {
            List<String> lines = new ArrayList<>();
            for (Entry e : all()) if (e.text.isVisible() && visibleChain(e.text)) lines.add(e.text.getText());
            return String.join("\n", lines);
        }
        return active == null ? "" : active.selected();
    }

    /** Selects part of one line programmatically (used by tests). */
    public void select(String id, int from, int to) {
        clear();
        active = entries.get(id).getFirst();
        active.anchor = from;
        active.caret = to;
        active.refresh();
    }

    public void copy() {
        String s = selectedText();
        if (s.isEmpty()) return;
        ClipboardContent c = new ClipboardContent();
        c.putString(s);
        Clipboard.getSystemClipboard().setContent(c);
    }

    private static boolean visibleChain(javafx.scene.Node n) {
        for (javafx.scene.Node p = n; p != null; p = p.getParent()) if (!p.isVisible()) return false;
        return true;
    }
}
