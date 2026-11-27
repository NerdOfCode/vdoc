package vdoc.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** Alternate paint for a node, applied by a {@code toggleStyle} interaction. Null fields keep the base value. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"fill", "stroke", "color"})
public record Style(String fill, String stroke, String color) {}
