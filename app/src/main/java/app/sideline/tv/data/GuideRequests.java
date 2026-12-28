package app.sideline.tv.data;

/** Serialize cache writes. The latest explicit choice wins, even during a slow download. */
final class GuideRequests {
    private long revision;
    private boolean busy, pending, force, recheck;

    boolean deferCheck() {
        if (busy) recheck = true;
        return busy;
    }

    static boolean unchanged(java.util.Set<String> before, java.util.Set<String> after, String oldFiles, String files) {
        return before.equals(after) && oldFiles.equals(files);
    }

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
        pending = force = recheck = false;
    }

    enum Next { NONE, CHECK, RELOAD, REFRESH }

    Next finish() {
        Next next = force ? Next.REFRESH : pending ? Next.RELOAD : recheck ? Next.CHECK : Next.NONE;
        busy = pending = force = recheck = false;
        return next;
    }
}
