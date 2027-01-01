package sh.aki.feathermap.paper;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Shares one render per key. Work and user callbacks always run outside the registry lock. */
final class TileJobs<T> {
    private final Map<String, CompletableFuture<T>> running = new HashMap<>();
    private final Set<String> stale;
    private final int limit;
    private final Logger logger;
    private final String kind;

    TileJobs(Set<String> stale, int limit, Logger logger, String kind) {
        this.stale = stale;
        this.limit = limit;
        this.logger = logger;
        this.kind = kind;
    }

    /** Clearing stale and installing the in-flight job are a single state change. */
    synchronized boolean cacheable(String key) {
        return !running.containsKey(key) && !stale.contains(key);
    }

    synchronized int size() {
        return running.size();
    }

    synchronized Set<String> keys() {
        return Set.copyOf(running.keySet());
    }

    CompletableFuture<T> start(String key, Supplier<CompletableFuture<T>> render) {
        CompletableFuture<T> result;
        synchronized (this) {
            var existing = running.get(key);
            if (existing != null) return existing;
            if (running.size() >= limit) return CompletableFuture.failedFuture(new Tiles.Busy());
            result = new CompletableFuture<>();
            running.put(key, result);
            stale.remove(key);
        }
        try {
            render.get().whenComplete((value, error) -> finish(key, result, value, error));
        } catch (RuntimeException error) {
            finish(key, result, null, error);
        }
        return result;
    }

    private void finish(String key, CompletableFuture<T> result, T value, Throwable error) {
        synchronized (this) {
            if (error != null) stale.add(key);
            running.remove(key);
        }
        if (error == null) {
            result.complete(value);
        } else {
            result.completeExceptionally(error);
            if (error instanceof Tiles.Busy || error.getCause() instanceof Tiles.Busy) return;
            logger.log(Level.WARNING, "Could not make " + kind + " " + key, error);
        }
    }
}
