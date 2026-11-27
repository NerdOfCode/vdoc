package vdoc.core;

import java.awt.image.BufferedImage;

/** Similarity metrics between an original screenshot and a reconstruction. */
public final class ImageDiff {
    private ImageDiff() {}

    /** @param mae mean absolute RGB error in [0,1]; @param ssim mean structural similarity in [-1,1] */
    public record Result(double mae, double ssim, int width, int height) {
        public double score() { return ssim; }
    }

    public static Result compare(BufferedImage a, BufferedImage b) {
        int w = a.getWidth(), h = a.getHeight();
        if (b.getWidth() != w || b.getHeight() != h) {
            throw new IllegalArgumentException(
                "size mismatch: %dx%d vs %dx%d".formatted(w, h, b.getWidth(), b.getHeight()));
        }
        int[] pa = a.getRGB(0, 0, w, h, null, 0, w);
        int[] pb = b.getRGB(0, 0, w, h, null, 0, w);
        return compare(pa, pb, w, h);
    }

    /** Compares packed (A)RGB pixel arrays of identical dimensions. */
    public static Result compare(int[] pa, int[] pb, int w, int h) {
        long absSum = 0;
        double[] ga = new double[w * h], gb = new double[w * h];
        for (int i = 0; i < pa.length; i++) {
            int x = pa[i], y = pb[i];
            absSum += Math.abs(Rgb.r(x) - Rgb.r(y)) + Math.abs(Rgb.g(x) - Rgb.g(y)) + Math.abs(Rgb.b(x) - Rgb.b(y));
            ga[i] = Rgb.luma(x);
            gb[i] = Rgb.luma(y);
        }
        double mae = pa.length == 0 ? 0 : absSum / (3.0 * 255.0 * pa.length);
        return new Result(mae, ssim(ga, gb, w, h), w, h);
    }

    /** Block SSIM on 8x8 non-overlapping windows over luma. */
    static double ssim(double[] a, double[] b, int w, int h) {
        final int win = 8;
        final double c1 = Math.pow(0.01 * 255, 2), c2 = Math.pow(0.03 * 255, 2);
        double total = 0;
        int blocks = 0;
        for (int by = 0; by + win <= h; by += win) {
            for (int bx = 0; bx + win <= w; bx += win) {
                double ma = 0, mb = 0;
                for (int y = by; y < by + win; y++)
                    for (int x = bx; x < bx + win; x++) { ma += a[y * w + x]; mb += b[y * w + x]; }
                int n = win * win;
                ma /= n; mb /= n;
                double va = 0, vb = 0, cov = 0;
                for (int y = by; y < by + win; y++)
                    for (int x = bx; x < bx + win; x++) {
                        double da = a[y * w + x] - ma, db = b[y * w + x] - mb;
                        va += da * da; vb += db * db; cov += da * db;
                    }
                va /= n - 1; vb /= n - 1; cov /= n - 1;
                total += ((2 * ma * mb + c1) * (2 * cov + c2)) / ((ma * ma + mb * mb + c1) * (va + vb + c2));
                blocks++;
            }
        }
        return blocks == 0 ? 1.0 : total / blocks;
    }
}
