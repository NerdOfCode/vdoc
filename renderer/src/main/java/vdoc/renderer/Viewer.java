package vdoc.renderer;

import java.util.concurrent.CountDownLatch;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.Group;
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

    private static Color toFx(VDocument doc) {
        int rgb = doc.color(doc.background()).orElse(0xFFFFFF);
        return Color.rgb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
    }

    /** Opens a window and blocks until it is closed. */
    public static void show(VDocument doc, String title, String fontFamily) throws InterruptedException {
        CountDownLatch closed = new CountDownLatch(1);
        FxRuntime.call(() -> {
            FxScene fx = new FxScene(doc, true, fontFamily);
            // documents are in image pixels; show them at their on-screen size (Retina captures are 2x)
            double scale = doc.source().scaleOrOne();
            fx.canvas().getTransforms().add(new Scale(1 / scale, 1 / scale, 0, 0));
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            double w = Math.min(doc.source().pointWidth(), screen.getWidth() * 0.9);
            double h = Math.min(doc.source().pointHeight(), screen.getHeight() * 0.9);
            Scene scene = new Scene(new Group(fx.canvas()), w, h, toFx(doc));
            Runnable relayout = () -> fx.layout(scene.getWidth() * scale, scene.getHeight() * scale);
            scene.widthProperty().addListener((o, a, b) -> relayout.run());
            scene.heightProperty().addListener((o, a, b) -> relayout.run());
            var copy = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
            var all = new KeyCodeCombination(KeyCode.A, KeyCombination.SHORTCUT_DOWN);
            scene.setOnKeyPressed(e -> {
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
