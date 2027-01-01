package sh.aki.feathermap.paper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TileJobsTest {
    @Test
    void duplicateSharesWorkAndLaterInvalidationSurvivesCompletion() {
        var stale = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        var jobs = new TileJobs<Integer>(stale, 1, java.util.logging.Logger.getAnonymousLogger(), "test");
        var work = new java.util.concurrent.CompletableFuture<Integer>();
        var result = jobs.start("a", () -> work);
        assertSame(result, jobs.start("a", () -> fail()));
        assertTrue(jobs.start("b", () -> fail()).isCompletedExceptionally());
        stale.add("a");
        work.complete(42);
        assertEquals(42, result.join());
        assertTrue(stale.contains("a"));
        assertEquals(0, jobs.size());
    }

    @Test
    void failedStartupFreesSlotForRetry() {
        var stale = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        var jobs = new TileJobs<Integer>(stale, 1, java.util.logging.Logger.getAnonymousLogger(), "test");
        assertTrue(jobs.start("a", () -> { throw new Tiles.Busy(); }).isCompletedExceptionally());
        assertTrue(stale.contains("a"));
        assertEquals(7, jobs.start("a", () -> java.util.concurrent.CompletableFuture.completedFuture(7)).join());
        assertTrue(stale.isEmpty());
    }

    @Test
    void oldCacheIsNotServedWhileJobRuns() {
        var dirty = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        var jobs = new TileJobs<Integer>(dirty, 1, java.util.logging.Logger.getAnonymousLogger(), "test");
        dirty.add("a");
        var work = new java.util.concurrent.CompletableFuture<Integer>();
        assertFalse(jobs.cacheable("a"));
        jobs.start("a", () -> work);
        assertFalse(jobs.cacheable("a"));
        work.complete(42);
        assertTrue(jobs.cacheable("a"));
        assertTrue(Tiles.inWindow(101, 101));
        assertFalse(Tiles.inWindow(100, 101));
    }
}
