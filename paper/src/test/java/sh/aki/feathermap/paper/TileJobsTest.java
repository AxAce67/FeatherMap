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
}
