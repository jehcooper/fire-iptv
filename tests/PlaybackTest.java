package app.sideline.tv.data;
class PlaybackTest {
    public static void main(String[] args) {
        PlaybackMeter m = new PlaybackMeter(100);
        assert m.dataMs() == -1 && m.decoderMs() == -1;
        m.request(110); m.opened(350); m.data(400); m.decoder(90); m.decoder(750);
        m.request(1050); m.opened(1200); m.data(1400); m.decoder(1800);
        assert m.requestMs() == 10 && m.openedMs() == 250;
        assert m.dataMs() == 300 && m.decoderMs() == 650;
        m.state(false,true,120);
        m.frame(800);
        m.frame(990);
        m.state(false,true,1200);
        assert m.firstMs() == 700 && m.playMs() == -1 && m.stalls() == 0;
        m.state(true,false,1400);
        assert m.playMs() == 1300;
        m.state(false,true,1700);
        m.state(false,true,1800);
        assert m.stalls() == 1 && m.stalledMs(1850) == 150;
        m.state(true,false,2000);
        m.seek(2100);
        m.seek(2170);
        m.state(false,true,2200);
        m.state(true,false,2400);
        assert m.seeks() == 1 && m.seekMs(2400) == 300;
        m.state(false,false,2500);
        m.state(false,true,4000);
        m.state(true,false,4700);
        assert m.activeMs(4700) == 500 && m.stalls() == 1;
        m.state(false,true,5000);
        m.state(false,false,5020);
        assert m.stalls() == 2 && m.stalledMs(6000) == 320;
        assert m.activeMs(6500) == 800;
        System.out.println("Startup, playback, pause, seek and stall timing passed");
    }
}
