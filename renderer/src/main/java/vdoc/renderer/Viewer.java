package vdoc.renderer;

import java.util.concurrent.CountDownLatch;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.Group;
import javafx.scene.control.ScrollPane;
import javafx.scene.paint.Color;
import javafx.scene.transform.Scale;
import javafx.stage.Screen;
import javafx.stage.Stage;
import vdoc.core.VDocument;

/**
 * Interactive window for a document. Resizing the window re-lays out the document through its anchors;
 * click interactions declared in the document are live; text is selectable (drag, double-click,
 * Shortcut+A) and copyable (Shortcut+C).
 */
public final class Viewer {
    private Viewer() {}

    private static String css(VDocument doc) {
        return vdoc.core.Rgb.hex(doc.color(doc.background()).orElse(0xFFFFFF));
    }

    private static Color toFx(VDocument doc) {
        int rgb = doc.color(doc.background()).orElse(0xFFFFFF);
        return Color.rgb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
    }

    /** Opens a window and blocks until it is closed. */
    public static void show(VDocument doc, String title, String fontFamily) throws InterruptedException {
        CountDownLatch closed = new CountDownLatch(1);
        FxRuntime.startInteractive();
        FxRuntime.call(() -> {
            FxScene fx = new FxScene(doc, true, fontFamily);
            // documents are in image pixels; show them at their on-screen size (Retina captures are 2x)
            double scale = doc.source().scaleOrOne();
            fx.canvas().getTransforms().add(new Scale(1 / scale, 1 / scale, 0, 0));
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            vdoc.core.Log.debug("view", "document %dx%d px at scale %s, %d nodes, %d interactions; screen %.0fx%.0f",
                doc.source().width(), doc.source().height(), scale, doc.index().size(), doc.interactions().size(),
                screen.getWidth(), screen.getHeight());
            double w = Math.min(doc.source().pointWidth(), screen.getWidth() * 0.9);
            double h = Math.min(doc.source().pointHeight(), screen.getHeight() * 0.9);
            // long documents (whole web pages) scroll vertically; width always reflows to the window
            ScrollPane scroll = new ScrollPane(new Group(fx.canvas()));
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
            scroll.setStyle("-fx-background: " + css(doc) + "; -fx-background-color: " + css(doc) + ";");
            Scene scene = new Scene(scroll, w, h, toFx(doc));
            Runnable relayout = () -> {
                var vp = scroll.getViewportBounds();
                double vw = vp.getWidth() > 0 ? vp.getWidth() : w, vh = vp.getHeight() > 0 ? vp.getHeight() : h;
                fx.layout(vw * scale, Math.max(vh, doc.source().pointHeight()) * scale);
            };
            scroll.viewportBoundsProperty().addListener((o, a, b) -> relayout.run());
            var copy = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
            var all = new KeyCodeCombination(KeyCode.A, KeyCombination.SHORTCUT_DOWN);
            scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
                if (copy.match(e)) fx.selection().copy();
                else if (all.match(e)) fx.selection().selectAll();
                else if (e.getCode() == KeyCode.ESCAPE) fx.selection().clear();
            });
            Stage stage = new Stage();
            stage.setTitle(title);
            stage.setScene(scene);
            stage.setOnHidden(e -> closed.countDown());
            relayout.run();
            stage.show();
            return null;
        });
        closed.await();
        Platform.exit();
    }
}
