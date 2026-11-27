package vdoc.interpreter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.opencv.core.CvType;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint;
import org.opencv.core.Scalar;
import org.opencv.imgproc.Imgproc;
import vdoc.core.Bounds;

/** Decides whether a region is a rectangle, an outline, a rule, or none of these. */
final class ShapeClassifier {

    private final int[] labels;
    private final int imgW;

    ShapeClassifier(int[] labels, int imgW) {
        this.labels = labels;
        this.imgW = imgW;
    }

    Optional<Shape> classify(Segmenter.Region r, int minSide) {
        Bounds b = r.bounds();
        int w = b.w(), h = b.h();
        long bboxArea = b.area();

        // Rules: very thin, long and dense
        int thin = Math.min(w, h), longSide = Math.max(w, h);
        if (thin <= 3 && longSide >= 12 && longSide >= 6 * thin && r.count() >= 0.85 * bboxArea) {
            return Optional.of(new Shape.Rule(b, r.color()));
        }
        if (w < minSide || h < minSide) return Optional.empty();

        Mat mask = regionMask(r);
        try {
            Mat filled = fillOuterContour(mask);
            int filledArea = Core.countNonZero(filled);
            if (filledArea == 0) return Optional.empty();
            int radius = estimateRadius(w, h, filledArea);
            long[] fit = roundedRectFit(filled, w, h, radius);
            filled.release();
            long inter = fit[0], union = fit[1];
            // area agreement alone is too lenient for big regions (a notch can pass as a huge radius),
            // so also bound the mismatch to about one pixel of error along the perimeter
            if ((double) inter / union < 0.92 || union - inter > 2L * (w + h)) return Optional.empty();

            // Outline if nearly all pixels hug the bounding-box edges
            int perimeter = 2 * (w + h);
            int t = Math.max(1, Math.round((float) r.count() / perimeter));
            if (t <= 4 && w > 2 * (t + 2) && h > 2 * (t + 2)) {
                int nearEdge = countNearEdge(r, t + 1 + radius / 3);
                if (nearEdge >= 0.92 * r.count() && r.count() < 0.6 * filledArea) {
                    return Optional.of(new Shape.Ring(b, r.color(), t, radius));
                }
            }
            return Optional.of(new Shape.FilledRect(b, r.color(), radius));
        } finally {
            mask.release();
        }
    }

    /** Corner radius of a rounded rectangle with the given box size and area. */
    static int estimateRadius(int w, int h, int area) {
        double deficit = (double) w * h - area;
        if (deficit <= 2) return 0;
        double r = Math.sqrt(deficit / (4 - Math.PI));
        int ri = (int) Math.round(r);
        return ri <= 1 ? 0 : Math.min(ri, Math.min(w, h) / 2);
    }

    private Mat regionMask(Segmenter.Region r) {
        Bounds b = r.bounds();
        // 1px padding so contours never touch the mat border
        Mat m = Mat.zeros(b.h() + 2, b.w() + 2, CvType.CV_8UC1);
        byte[] row = new byte[b.w() + 2];
        for (int y = 0; y < b.h(); y++) {
            java.util.Arrays.fill(row, (byte) 0);
            int base = (b.y() + y) * imgW + b.x();
            for (int x = 0; x < b.w(); x++) if (labels[base + x] == r.label()) row[x + 1] = (byte) 255;
            m.put(y + 1, 0, row);
        }
        return m;
    }

    private static Mat fillOuterContour(Mat mask) {
        List<MatOfPoint> contours = new ArrayList<>();
        Mat hierarchy = new Mat();
        Imgproc.findContours(mask.clone(), contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_NONE);
        hierarchy.release();
        Mat filled = Mat.zeros(mask.size(), CvType.CV_8UC1);
        Imgproc.drawContours(filled, contours, -1, new Scalar(255), Imgproc.FILLED);
        // drawContours fills the interior but holes in the region would otherwise count as missing
        Core.bitwise_or(filled, mask, filled);
        contours.forEach(Mat::release);
        return filled;
    }

    /** {intersection, union} pixel counts between the filled region and an ideal rounded rectangle. */
    private static long[] roundedRectFit(Mat filled, int w, int h, int radius) {
        byte[] data = new byte[(w + 2) * (h + 2)];
        filled.get(0, 0, data);
        long inter = 0, union = 0;
        for (int y = 0; y < h + 2; y++) {
            for (int x = 0; x < w + 2; x++) {
                boolean a = data[y * (w + 2) + x] != 0;
                boolean b = x >= 1 && y >= 1 && x <= w && y <= h && insideRounded(x - 1, y - 1, w, h, radius);
                if (a && b) inter++;
                if (a || b) union++;
            }
        }
        return new long[]{inter, Math.max(1, union)};
    }

    static boolean insideRounded(int x, int y, int w, int h, int r) {
        if (r <= 0) return true;
        double cx = x + 0.5, cy = y + 0.5;
        double dx = cx < r ? r - cx : cx > w - r ? cx - (w - r) : 0;
        double dy = cy < r ? r - cy : cy > h - r ? cy - (h - r) : 0;
        return dx * dx + dy * dy <= (double) r * r;
    }

    private int countNearEdge(Segmenter.Region r, int d) {
        Bounds b = r.bounds();
        int n = 0;
        for (int y = b.y(); y < b.bottom(); y++) {
            boolean rowEdge = y - b.y() < d || b.bottom() - 1 - y < d;
            int base = y * imgW;
            for (int x = b.x(); x < b.right(); x++) {
                if (labels[base + x] != r.label()) continue;
                if (rowEdge || x - b.x() < d || b.right() - 1 - x < d) n++;
            }
        }
        return n;
    }
}
