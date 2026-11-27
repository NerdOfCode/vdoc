package vdoc.interpreter;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import nu.pattern.OpenCV;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

/** Loads the bundled OpenCV native library once and converts between images and mats. */
final class OpenCvSupport {
    private static volatile boolean loaded;

    private OpenCvSupport() {}

    static synchronized void load() {
        if (loaded) return;
        OpenCV.loadLocally();
        loaded = true;
    }

    static Mat toBgr(Raster r) {
        byte[] data = new byte[r.w * r.h * 3];
        for (int i = 0, j = 0; i < r.px.length; i++) {
            int c = r.px[i];
            data[j++] = (byte) c;
            data[j++] = (byte) (c >> 8);
            data[j++] = (byte) (c >> 16);
        }
        Mat m = new Mat(r.h, r.w, CvType.CV_8UC3);
        m.put(0, 0, data);
        return m;
    }

    /** Grayscale, optionally upscaled copy suitable for OCR. */
    static BufferedImage grayForOcr(Raster r, int scale) {
        Mat bgr = toBgr(r);
        Mat gray = new Mat();
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY);
        bgr.release();
        if (scale != 1) {
            Mat big = new Mat();
            Imgproc.resize(gray, big, new Size(r.w * scale, r.h * scale), 0, 0, Imgproc.INTER_CUBIC);
            gray.release();
            gray = big;
        }
        BufferedImage out = new BufferedImage(gray.cols(), gray.rows(), BufferedImage.TYPE_BYTE_GRAY);
        gray.get(0, 0, ((DataBufferByte) out.getRaster().getDataBuffer()).getData());
        gray.release();
        return out;
    }
}
