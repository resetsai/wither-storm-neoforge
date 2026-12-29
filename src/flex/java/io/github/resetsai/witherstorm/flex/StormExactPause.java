package io.github.resetsai.witherstorm.flex;

import java.lang.ref.SoftReference;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Render-thread, one-shot hand-off after a heartbeat gap, never an LRU of worlds.
 * Only CPU geometry outlives the renderer. A pending bake may finish on its worker;
 * its continuation holds neither the mesh nor a level, player, packet or GL object.
 */
final class StormExactPause {
    static final long LIFETIME=30_000_000_000L;
    private UUID id;
    private long start;
    private CompletableFuture<SoftReference<StormExactData>> waiting;

    void offer(UUID stage,long now,CompletableFuture<StormExactData> source) {
        clear();
        id=stage;
        start=now;
        waiting=source.thenApply(SoftReference::new);
    }

    boolean expire(long now) {
        if (waiting==null || now-start<LIFETIME) return false;
        clear();
        return true;
    }

    CompletableFuture<StormExactData> take(UUID stage,long now) {
        if (expire(now) || waiting==null) return null;
        if (!id.equals(stage)) {
            clear();
            return null;
        }
        var handoff=waiting;
        waiting=null;
        id=null;
        return handoff.handle((ref,error)->ref==null ? null : ref.get());
    }

    void clear() {
        var old=waiting;
        id=null;
        waiting=null;
        if (old!=null) old.thenAccept(SoftReference::clear);
    }
}
