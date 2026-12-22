package app.sideline.tv.data;

/** Times are monotonic. A rendered frame can precede actual playback by seconds. */
final class PlaybackMeter {
    private final long start;
    // Network callbacks can arrive on concurrent loader threads (HLS).
    private volatile long request = -1, opened = -1, data = -1;
    private long decoder = -1;
    synchronized void request(long now) { if (request < 0) request = now - start; }
    synchronized void opened(long now) { if (opened < 0) opened = now - start; }
    void data(long now) {
        if (data >= 0) return;
        synchronized (this) { if (data < 0) data = now - start; }
    }
    void decoder(long now) { if (decoder < 0 && now >= start) decoder = now - start; }
    long requestMs() { return request; }
    long openedMs() { return opened; }
    long dataMs() { return data; }
    long decoderMs() { return decoder; }
    private long first = -1, playingAt = -1, activeSince = -1, activeTotal;
    private long waiting = -1, total, seekStart = -1, seekTotal;
    private int count, seeks;
    private boolean running;
    PlaybackMeter(long start) { this.start = start; }
    void frame(long now) { if (first < 0) first = now - start; }
    private void closeStall(long now) {
        if (waiting >= 0) { total += now - waiting; waiting = -1; }
    }
    private void closeActive(long now) {
        if (activeSince >= 0) { activeTotal += now - activeSince; activeSince = -1; }
    }
    private void closeSeek(long now) {
        if (seekStart >= 0) { seekTotal += now - seekStart; seekStart = -1; }
    }
    void seek(long now) {
        if (playingAt < 0) return;
        closeStall(now);
        closeActive(now);
        if (seekStart < 0) { seekStart = now; seeks++; }
        running = false;
    }
    void state(boolean playing, boolean buffering, long now) {
        if (playing) {
            closeSeek(now);
            closeStall(now);
            if (playingAt < 0) playingAt = now - start;
            if (activeSince < 0) activeSince = now;
            running = true;
        } else {
            closeActive(now);
            if (buffering) {
                if (running && first >= 0 && seekStart < 0 && waiting < 0) {
                    count++;
                    waiting = now;
                }
            } else {
                closeStall(now);
                closeSeek(now);
            }
            running = false;
        }
    }
    long firstMs() { return first; }
    long playMs() { return playingAt; }
    long activeMs(long now) { return activeTotal + (activeSince < 0 ? 0 : now - activeSince); }
    int stalls() { return count; }
    long stalledMs(long now) { return total + (waiting < 0 ? 0 : now - waiting); }
    int seeks() { return seeks; }
    long seekMs(long now) { return seekTotal + (seekStart < 0 ? 0 : now - seekStart); }
}
