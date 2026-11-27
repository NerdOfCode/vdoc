package vdoc.interpreter;

import java.awt.image.BufferedImage;
import java.util.List;

/** Finds lines of text in an image. */
@FunctionalInterface
public interface TextDetector {
    List<TextLine> detect(BufferedImage image);

    TextDetector NONE = img -> List.of();
}
