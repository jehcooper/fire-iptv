package app.sideline.tv.data;

/** Monotonic timestamps, one meter per media item. Ignore startup and explicit seeks. */
final class PlaybackMeter {
    private final long start;
    private long first = -1, waiting = -1, total;
    private int count;
    PlaybackMeter(long start) { this.start = start; }
    void frame(long now) { if (first < 0) first = now - start; }
    void state(boolean buffering, long now) {
        if (buffering && first >= 0 && waiting < 0) {
            count++;
            waiting = now;
        } else if (!buffering && waiting >= 0) {
            total += now - waiting;
            waiting = -1;
        }
    }
    long firstMs() { return first; }
    int stalls() { return count; }
    long stalledMs(long now) { return total + (waiting < 0 ? 0 : now - waiting); }
}
