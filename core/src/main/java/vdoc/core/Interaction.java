package vdoc.core;


/**
 * An event binding. When {@code trigger} fires on node {@code on}, {@code action} is applied to node
 * {@code target} (defaults to {@code on}).
 *
 * <p>Actions: {@code toggle} / {@code show} / {@code hide} change visibility; {@code toggleStyle}
 * swaps the target between its base paint and its {@code alt} style; {@code open} follows a link, and
 * its target is the URL rather than a node. HTML conversion writes {@code open} for hyperlinks; the
 * others are authored by hand.
 */
public record Interaction(String trigger, String on, String action, String target) {

    public static final String CLICK = "click";
    public static final String OPEN = "open";

    public Interaction {
        if (OPEN.equals(action) && (target == null || target.isEmpty())) throw new IllegalArgumentException("open needs a URL");
    }

    /** A hyperlink to {@link #target}. */
    public static Interaction link(String on, String url) { return new Interaction(CLICK, on, OPEN, url); }

    public boolean isLink() { return OPEN.equals(action); }

    /** The node the action applies to; not meaningful for {@link #isLink() links}. */
    public String resolvedTarget() { return target == null ? on : target; }
}
