package vdoc.core;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;

/** A visual primitive. Bounds are absolute, in source-image pixels. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = Node.Box.class, name = "box"),
    @JsonSubTypes.Type(value = Node.Text.class, name = "text"),
    @JsonSubTypes.Type(value = Node.Line.class, name = "line"),
    @JsonSubTypes.Type(value = Node.Image.class, name = "image"),
})
public sealed interface Node {

    String id();
    Bounds bounds();
    /** Null means {@link Anchor#DEFAULT}. */
    Anchor anchor();
    boolean hidden();

    default List<Node> children() { return List.of(); }

    /** Filled / stroked rectangle that may contain other nodes. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder(
        {"id", "bounds", "anchor", "hidden", "fill", "stroke", "strokeWidth", "radius", "alt", "children"})
    record Box(String id, Bounds bounds, Anchor anchor, boolean hidden,
               String fill, String stroke, int strokeWidth, int radius, Style alt,
               List<Node> children) implements Node {
        public Box {
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    /** A single line of text. {@code size} is the font size in pixels. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder(
        {"id", "bounds", "anchor", "hidden", "text", "size", "bold", "color", "align", "alt"})
    record Text(String id, Bounds bounds, Anchor anchor, boolean hidden,
                String text, int size, boolean bold, String color, String align, Style alt) implements Node {}

    /** A horizontal or vertical rule; orientation follows from the bounds' aspect ratio. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder({"id", "bounds", "anchor", "hidden", "color"})
    record Line(String id, Bounds bounds, Anchor anchor, boolean hidden, String color) implements Node {}

    /** Raster fallback for regions that could not be vectorized. {@code data} is base64 PNG. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    @com.fasterxml.jackson.annotation.JsonPropertyOrder({"id", "bounds", "anchor", "hidden", "data"})
    record Image(String id, Bounds bounds, Anchor anchor, boolean hidden, String data) implements Node {}
}
