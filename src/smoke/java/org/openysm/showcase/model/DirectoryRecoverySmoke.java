package org.openysm.showcase.model;

import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CCatalogPart;

import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.openysm.showcase.network.message.S2CCatalogPart.WINDOW_BYTES;

public final class DirectoryRecoverySmoke {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("showcase-directory-recovery-");
        var body = root.resolve("00000000000000000000000000000001");
        var hash = new UUID(0, 1);
        var initial = new C2SCatalogRequest(1, 1, hash, 0);
        var next = new C2SCatalogRequest(1, 1, hash, WINDOW_BYTES);
        var replies = new ArrayList<S2CCatalogPart>();
        try {
            Files.write(body, new byte[WINDOW_BYTES + 1]);
            var rejecting = new ServerDirectoryCatalog(1, Set.of(hash), root, job -> { throw new RejectedExecutionException(); });
            rejecting.request(initial, () -> true, part -> { throw new AssertionError("Rejected job ran"); }, replies::add);
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Queue rejection reports unavailable");

            replies.clear();
            var jobs = new ArrayDeque<Runnable>();
            var failed = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add);
            failed.request(initial, () -> true, part -> part.offset() + part.bytes().length != WINDOW_BYTES, replies::add);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Last-part failure reports unavailable");
            failed.request(next, () -> true, part -> true, replies::add);
            require(jobs.isEmpty(), "Failed window cannot advance the cursor");

            replies.clear();
            var fast = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add);
            fast.request(initial, () -> true, part -> {
                if (part.offset() + part.bytes().length == WINDOW_BYTES) {
                    fast.request(next, () -> true, tail -> { replies.add(tail); return true; }, replies::add);
                }
                return true;
            }, replies::add);
            jobs.removeFirst().run();
            require(jobs.size() == 1, "Fast continuation is accepted before previous send returns");
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().offset() == WINDOW_BYTES && replies.getFirst().bytes().length == 1,
                    "Continuation delivers the tail without a failure status");
            replies.clear();
            var overtaken = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add);
            overtaken.request(initial, () -> true, part -> {
                if (part.offset() + part.bytes().length != WINDOW_BYTES) return true;
                overtaken.request(next, () -> true, tail -> { replies.add(tail); return true; }, replies::add);
                return false;
            }, replies::add);
            jobs.removeFirst().run();
            require(jobs.size() == 1 && replies.isEmpty(), "A superseded send cannot cancel its accepted successor");
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().offset() == WINDOW_BYTES, "Successor still sends its tail");
            System.out.println("Directory recovery passed: queue rejection, last-part failure, fast continuation and stale completion");
        } finally {
            Files.deleteIfExists(body);
            Files.delete(root);
        }
    }

    private static void require(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
