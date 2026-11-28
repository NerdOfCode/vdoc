package vdoc.core;


/** Axis-aligned integer rectangle in pixels. */
public record Bounds(int x, int y, int w, int h) {

    public Bounds {
        if (w < 0 || h < 0) throw new IllegalArgumentException("negative size: " + w + "x" + h);
    }

    public int right() { return x + w; }
    public int bottom() { return y + h; }
    public long area() { return (long) w * h; }

    public boolean contains(Bounds o) {
        return o.x >= x && o.y >= y && o.right() <= right() && o.bottom() <= bottom();
    }

    public boolean intersects(Bounds o) {
        return o.x < right() && o.right() > x && o.y < bottom() && o.bottom() > y;
    }

    public Bounds union(Bounds o) {
        int nx = Math.min(x, o.x), ny = Math.min(y, o.y);
        return new Bounds(nx, ny, Math.max(right(), o.right()) - nx, Math.max(bottom(), o.bottom()) - ny);
    }

    public Bounds inset(int d) {
        return new Bounds(x + d, y + d, Math.max(0, w - 2 * d), Math.max(0, h - 2 * d));
    }

    public Bounds translate(int dx, int dy) { return new Bounds(x + dx, y + dy, w, h); }

    /** Same form as in a {@code .vdoc} file: {@code x,y wxh}. */
    @Override
    public String toString() { return x + "," + y + " " + w + "x" + h; }
}
