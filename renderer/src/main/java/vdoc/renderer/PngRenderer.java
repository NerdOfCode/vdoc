package vdoc.renderer;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javax.imageio.ImageIO;
import vdoc.core.Limits;
import vdoc.core.VDocument;

/** Renders a document offscreen to an image. */
public final class PngRenderer {
    private PngRenderer() {}

    /**
     * Renders at {@code width} by {@code height}; a {@code height} of 0 or less fits the content, which
     * differs from the source height when paragraphs rewrap at a new width.
     */
    public static BufferedImage render(VDocument doc, int width, int fitHeight, String fontFamily) {
        Limits.checkCanvas("render size", width, Math.max(1, fitHeight));
        return FxRuntime.call(() -> {
            FxScene s = new FxScene(doc, false, fontFamily);
            int height = fitHeight;
            if (height <= 0) {
                s.layout(width, doc.source().height());
                height = Math.max(1, s.contentHeight());
                Limits.checkCanvas("render size", width, height); // narrow widths make tall pages
            }
            vdoc.core.Log.debug("render", "%dx%d, %d nodes, font %s", width, height, doc.index().size(), fontFamily);
            s.layout(width, height);
            new Scene(s.canvas(), width, height); // gives the canvas a scene for CSS and layout
            SnapshotParameters p = new SnapshotParameters();
            p.setViewport(new Rectangle2D(0, 0, width, height));
            int bg = doc.color(doc.background()).orElse(0xFFFFFF);
            p.setFill(Color.rgb((bg >> 16) & 0xFF, (bg >> 8) & 0xFF, bg & 0xFF));
            WritableImage img = s.canvas().snapshot(p, new WritableImage(width, height));
            BufferedImage argb = SwingFXUtils.fromFXImage(img, null);
            BufferedImage rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            rgb.getGraphics().drawImage(argb, 0, 0, null);
            return rgb;
        });
    }

    public static BufferedImage render(VDocument doc) {
        return render(doc, doc.source().width(), doc.source().height(), FxScene.DEFAULT_FONT);
    }

    public static void write(BufferedImage img, Path out) throws IOException {
        if (!ImageIO.write(img, "png", out.toFile())) throw new IOException("no PNG writer");
    }
}
