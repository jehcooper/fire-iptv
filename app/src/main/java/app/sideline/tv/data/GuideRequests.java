package app.sideline.tv.data;

/** Serialize cache writes. The latest explicit choice wins, even during a slow download. */
final class GuideRequests {
    private long revision;
    private boolean busy, pending, force;

    // All calls come from FullGuide's synchronized sections.
    long begin(boolean refresh, boolean remap) {
        if (busy) {
            if (refresh || remap) {
                revision++;
                pending = true;
                force |= refresh;
            }
            return 0;
        }
        busy = true;
        return ++revision;
    }

    boolean current(long token) { return busy && revision == token; }

    void clear() {
        revision++;
        pending = force = false;
    }

    enum Next { NONE, RELOAD, REFRESH }

    Next finish() {
        Next next = force ? Next.REFRESH : pending ? Next.RELOAD : Next.NONE;
        busy = pending = force = false;
        return next;
    }
}
