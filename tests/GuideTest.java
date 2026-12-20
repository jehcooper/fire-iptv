package app.sideline.tv.data;

class GuideTest {
    public static void main(String[] args) {
        GuideRequests queue = new GuideRequests();
        long first = queue.begin(false,false);
        assert queue.current(first);
        assert queue.begin(false,false) == 0 && queue.current(first);
        assert queue.begin(true,false) == 0 && !queue.current(first);
        assert queue.begin(false,true) == 0;
        assert queue.finish() == GuideRequests.Next.REFRESH;
        long second = queue.begin(true,false);
        assert queue.current(second) && !queue.current(first);
        queue.begin(true,false);
        queue.clear();
        assert !queue.current(second);
        assert queue.finish() == GuideRequests.Next.NONE;
        long third = queue.begin(false,false);
        queue.begin(false,true);
        assert !queue.current(third);
        assert queue.finish() == GuideRequests.Next.RELOAD;
        System.out.println("Guide request ordering passed");
    }
}
