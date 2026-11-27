package vdoc.core;


/**
 * A manually authored event binding. When {@code trigger} fires on node {@code on}, {@code action} is
 * applied to node {@code target} (defaults to {@code on}).
 *
 * <p>Actions: {@code toggle} / {@code show} / {@code hide} change visibility; {@code toggleStyle}
 * swaps the target between its base paint and its {@code alt} style.
 */
public record Interaction(String trigger, String on, String action, String target) {

    public static final String CLICK = "click";

    public String resolvedTarget() { return target == null ? on : target; }
}
