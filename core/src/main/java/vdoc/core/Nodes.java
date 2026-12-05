package vdoc.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** Copy-with helpers for the immutable node records. */
public final class Nodes {
    private Nodes() {}

    public static Node withAnchor(Node n, Anchor a) {
        return switch (n) {
            case Node.Box b -> new Node.Box(b.id(), b.bounds(), a, b.hidden(), b.fill(), b.stroke(), b.strokeWidth(), b.radius(), b.alt(), b.children());
            case Node.Para p -> new Node.Para(p.id(), p.bounds(), a, p.hidden(), p.align(), p.children());
            case Node.Text t -> new Node.Text(t.id(), t.bounds(), a, t.hidden(), t.text(), t.size(), t.bold(), t.color(), t.alt());
            case Node.Line l -> new Node.Line(l.id(), l.bounds(), a, l.hidden(), l.color());
            case Node.Image i -> new Node.Image(i.id(), i.bounds(), a, i.hidden(), i.data());
        };
    }

    public static Node.Box withChildren(Node.Box b, List<Node> children) {
        return new Node.Box(b.id(), b.bounds(), b.anchor(), b.hidden(), b.fill(), b.stroke(), b.strokeWidth(), b.radius(), b.alt(), children);
    }

    /** Rewrites every color reference in the subtree (null stays null). */
    public static Node mapColors(Node n, UnaryOperator<String> f) {
        UnaryOperator<String> g = c -> c == null ? null : f.apply(c);
        return switch (n) {
            case Node.Box b -> {
                List<Node> kids = new ArrayList<>();
                for (Node c : b.children()) kids.add(mapColors(c, f));
                Style alt = b.alt() == null ? null : new Style(g.apply(b.alt().fill()), g.apply(b.alt().stroke()), g.apply(b.alt().color()));
                yield new Node.Box(b.id(), b.bounds(), b.anchor(), b.hidden(), g.apply(b.fill()), g.apply(b.stroke()), b.strokeWidth(), b.radius(), alt, kids);
            }
            case Node.Para p -> {
                List<Node> kids = new ArrayList<>();
                for (Node c : p.children()) kids.add(mapColors(c, f));
                yield new Node.Para(p.id(), p.bounds(), p.anchor(), p.hidden(), p.align(), kids);
            }
            case Node.Text t -> new Node.Text(t.id(), t.bounds(), t.anchor(), t.hidden(), t.text(), t.size(), t.bold(), g.apply(t.color()),
                t.alt() == null ? null : new Style(null, null, g.apply(t.alt().color())));
            case Node.Line l -> new Node.Line(l.id(), l.bounds(), l.anchor(), l.hidden(), g.apply(l.color()));
            case Node.Image i -> i;
        };
    }
}
