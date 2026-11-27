package vdoc.interpreter;

import vdoc.core.Bounds;

/** Classification of a segmented region. */
sealed interface Shape {
    Bounds bounds();

    /** Solid (possibly rounded) rectangle; may have holes where children sit. */
    record FilledRect(Bounds bounds, int color, int radius) implements Shape {}

    /** Rectangle outline of the given thickness. */
    record Ring(Bounds bounds, int color, int thickness, int radius) implements Shape {}

    /** Thin horizontal or vertical rule. */
    record Rule(Bounds bounds, int color) implements Shape {}
}
