package vdoc.fixtures;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Draws simple synthetic interfaces with known ground truth. */
public final class FixtureGenerator {

    public record Rect(int x, int y, int w, int h, int fill, int stroke, int radius) {}
    public record Label(String text, int x, int baseline, int size, boolean bold, int color) {}
    public record Fixture(String name, BufferedImage image, int background, List<Rect> rects, List<Label> labels) {
        public void save(Path dir) throws IOException {
            Files.createDirectories(dir);
            ImageIO.write(image, "png", dir.resolve(name + ".png").toFile());
        }
    }

    private FixtureGenerator() {}

    public static List<Fixture> all() { return List.of(login(), navbar(), cards()); }

    /** A centered sign-in card with two inputs, a button, a divider and a link. */
    public static Fixture login() {
        var c = new Canvas("login", 640, 420, 0xF1F3F4);
        c.rect(170, 40, 300, 340, 0xFFFFFF, -1, 12);
        c.label("Sign in", 195, 88, 24, true, 0x202124);
        c.rect(195, 112, 250, 40, 0xFFFFFF, 0xDADCE0, 6);
        c.label("Email address", 209, 137, 15, false, 0x5F6368);
        c.rect(195, 168, 250, 40, 0xFFFFFF, 0xDADCE0, 6);
        c.label("Password", 209, 193, 15, false, 0x5F6368);
        c.rect(195, 232, 250, 42, 0x1A73E8, -1, 6);
        c.label("Continue", 288, 259, 16, true, 0xFFFFFF);
        c.rule(195, 298, 250, 0xDADCE0);
        c.label("Forgot password?", 195, 335, 15, false, 0x1A73E8);
        return c.done();
    }

    /** A dark top bar with a logo word, links and a call-to-action, over a hero panel. */
    public static Fixture navbar() {
        var c = new Canvas("navbar", 800, 360, 0xFFFFFF);
        c.rect(0, 0, 800, 64, 0x202124, -1, 0);
        c.label("Acme", 24, 41, 22, true, 0xFFFFFF);
        c.label("Products", 300, 39, 15, false, 0xE8EAED);
        c.label("Pricing", 400, 39, 15, false, 0xE8EAED);
        c.rect(668, 14, 108, 36, 0x34A853, -1, 18);
        c.label("Sign up", 693, 38, 15, true, 0xFFFFFF);
        c.rect(40, 104, 720, 216, 0xE8F0FE, -1, 16);
        c.label("Build faster", 80, 180, 36, true, 0x174EA6);
        c.label("Ship interfaces without writing markup.", 80, 222, 17, false, 0x3C4043);
        c.rect(80, 252, 140, 44, 0x1A73E8, -1, 8);
        c.label("Get started", 100, 280, 16, true, 0xFFFFFF);
        return c.done();
    }

    /** Three outlined cards in a row with titles and colored badges. */
    public static Fixture cards() {
        var c = new Canvas("cards", 720, 300, 0xFAFAFA);
        c.label("Projects", 24, 46, 26, true, 0x202124);
        int[] badge = {0xFCE8E6, 0xE6F4EA, 0xFEF7E0};
        int[] badgeText = {0xC5221F, 0x137333, 0xB06000};
        String[] titles = {"Alpha", "Beta", "Gamma"};
        String[] status = {"Blocked", "Done", "Review"};
        for (int i = 0; i < 3; i++) {
            int x = 24 + i * 232;
            c.rect(x, 76, 208, 196, 0xFFFFFF, 0xDADCE0, 10);
            c.label(titles[i], x + 20, 118, 20, true, 0x202124);
            c.label("Updated today", x + 20, 146, 14, false, 0x5F6368);
            c.rect(x + 20, 212, 96, 32, badge[i], -1, 16);
            c.label(status[i], x + 36, 233, 14, true, badgeText[i]);
        }
        return c.done();
    }

    /**
     * A dark article page drawn at {@code scale}x, like a Retina screenshot: a header with a bottom
     * rule and an outlined card that runs off the bottom edge (so its outline is open). Ground-truth
     * geometry is recorded in image pixels.
     */
    public static Fixture article(int scale) {
        var c = new Canvas("article@" + scale + "x", 640, 360, 0x0F0F0F, scale);
        c.label("Journal", 24, 34, 20, true, 0x8AB4F8);
        c.rule(0, 52, 640, 0x2A2F38);
        c.rect(80, 84, 480, 300, 0x1D242E, 0x394150, 12);
        c.label("A title that sets the scene", 112, 136, 24, true, 0xE8EAED);
        c.label("Body copy sits on the card in a muted tone.", 112, 176, 15, false, 0xBDC1C6);
        return c.done();
    }

    private static final class Canvas {
        final String name;
        final BufferedImage img;
        final Graphics2D g;
        final int bg;
        final List<Rect> rects = new ArrayList<>();
        final List<Label> labels = new ArrayList<>();
        final int scale;

        Canvas(String name, int w, int h, int bg) { this(name, w, h, bg, 1); }

        Canvas(String name, int w, int h, int bg, int scale) {
            this.name = name;
            this.bg = bg;
            this.scale = scale;
            img = new BufferedImage(w * scale, h * scale, BufferedImage.TYPE_INT_RGB);
            g = img.createGraphics();
            g.scale(scale, scale);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(new Color(bg));
            g.fillRect(0, 0, w, h);
        }

        void rect(int x, int y, int w, int h, int fill, int stroke, int radius) {
            var shape = new RoundRectangle2D.Float(x, y, w, h, radius * 2f, radius * 2f);
            g.setColor(new Color(fill));
            g.fill(shape);
            if (stroke >= 0) {
                g.setColor(new Color(stroke));
                g.setStroke(new BasicStroke(1f));
                g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, radius * 2f, radius * 2f));
            }
            rects.add(new Rect(x * scale, y * scale, w * scale, h * scale, fill, stroke, radius * scale));
        }

        void rule(int x, int y, int w, int color) {
            g.setColor(new Color(color));
            g.fillRect(x, y, w, 1);
        }

        void label(String text, int x, int baseline, int size, boolean bold, int color) {
            g.setColor(new Color(color));
            g.setFont(new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size));
            g.drawString(text, x, baseline);
            labels.add(new Label(text, x * scale, baseline * scale, size * scale, bold, color));
        }

        Fixture done() {
            g.dispose();
            return new Fixture(name, img, bg, List.copyOf(rects), List.copyOf(labels));
        }
    }

    /** Writes every fixture as PNG into the given directory. */
    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args.length > 0 ? args[0] : "examples");
        for (Fixture f : all()) f.save(dir);
    }
}
