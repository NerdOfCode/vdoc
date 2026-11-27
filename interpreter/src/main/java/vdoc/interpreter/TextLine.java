package vdoc.interpreter;

import vdoc.core.Bounds;

/** A line of recognized text with its tight ink bounds in source pixels. */
public record TextLine(Bounds bounds, String text, float confidence) {}
