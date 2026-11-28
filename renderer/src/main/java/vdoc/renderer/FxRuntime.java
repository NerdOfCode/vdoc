package vdoc.renderer;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import javafx.application.Platform;

/** Starts the JavaFX toolkit once and runs work on its thread. */
public final class FxRuntime {
    private static boolean started;
    private static boolean interactive;
    /** Held strongly so the level setting survives garbage collection. */
    private static final java.util.logging.Logger FX_LOG =
        java.util.logging.Logger.getLogger("javafx");

    private FxRuntime() {}

    /**
     * Starts the toolkit as a foreground app (Dock icon, takes focus), for windows people use. Must be
     * called before anything else starts the toolkit.
     */
    public static synchronized void startInteractive() {
        if (started && !interactive) throw new IllegalStateException("JavaFX already started in background mode");
        interactive = true;
        start();
    }

    /**
     * Starts the toolkit. Unless {@link #startInteractive()} came first, it runs as a background app:
     * on macOS no Dock icon and no focus stealing, which suits batch work such as rendering and HTML
     * conversion.
     */
    public static synchronized void start() {
        if (started) return;
        if (!interactive && System.getProperty("glass.taskbarApplication") == null) {
            System.setProperty("glass.taskbarApplication", "false");
        }
        System.setProperty("prism.lcdtext", "false");
        vdoc.core.Log.debug("javafx", "starting toolkit (%s)", interactive ? "interactive" : "background: no Dock icon, no focus");
        // classpath (non-modular) launch is fine for this app; silence the startup warning about it
        FX_LOG.setLevel(java.util.logging.Level.SEVERE);
        try {
            CompletableFuture<Void> ready = new CompletableFuture<>();
            Platform.startup(() -> ready.complete(null));
            ready.join();
        } catch (IllegalStateException alreadyRunning) {
            // toolkit was started elsewhere
        }
        Platform.setImplicitExit(false);
        started = true;
    }

    /** True if a JavaFX toolkit can be started in this environment. */
    public static boolean available() {
        try {
            start();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static <T> T call(Supplier<T> work) {
        start();
        if (Platform.isFxApplicationThread()) return work.get();
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                f.complete(work.get());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        try {
            return f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new IllegalStateException(e.getCause());
        }
    }
}
