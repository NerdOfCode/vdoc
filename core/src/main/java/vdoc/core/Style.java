package vdoc.core;


/** Alternate paint for a node, applied by a {@code toggleStyle} interaction. Null fields keep the base value. */
public record Style(String fill, String stroke, String color) {}
