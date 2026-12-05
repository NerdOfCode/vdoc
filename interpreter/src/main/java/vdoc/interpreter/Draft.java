package vdoc.interpreter;

import java.util.ArrayList;
import java.util.List;
import vdoc.core.Bounds;

/** Mutable node used while the tree is being assembled. */
final class Draft {
    enum Kind { BOX, PARA, TEXT, LINE, IMAGE }

    final Kind kind;
    Bounds bounds;
    Integer fill, stroke;
    int strokeWidth, radius;
    int color;
    String text, imageData;
    int size;
    boolean bold;
    /** Paragraph alignment; only for {@link Kind#PARA}. */
    vdoc.core.Node.Para.Align align;
    final List<Draft> children = new ArrayList<>();
    /** Insertion order; used to break ties deterministically. */
    final int seq;

    Draft(Kind kind, Bounds bounds, int seq) {
        this.kind = kind;
        this.bounds = bounds;
        this.seq = seq;
    }

    boolean isBox() { return kind == Kind.BOX; }
}
