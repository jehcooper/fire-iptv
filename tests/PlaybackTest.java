package app.sideline.tv.data;
class PlaybackTest {
    public static void main(String[] args) {
        PlaybackMeter m = new PlaybackMeter(100);
        m.state(true, 120);
        assert m.firstMs() == -1 && m.stalls() == 0;
        m.frame(800);
        m.frame(990);
        assert m.firstMs() == 700;
        m.state(true, 1200);
        m.state(true, 1300);
        assert m.stalls() == 1 && m.stalledMs(1350) == 150;
        m.state(false, 1500);
        m.state(false, 1800);
        m.state(true, 2000);
        m.state(false, 2020);
        assert m.stalls() == 2 && m.stalledMs(3000) == 320;
        System.out.println("Playback timing and repeated state tests passed");
    }
}
