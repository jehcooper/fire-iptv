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
        var early = java.util.Set.of("one");
        var refreshed = java.util.Set.of("one", "two");
        long cache = queue.begin(false,false);
        assert queue.deferCheck() && queue.current(cache);
        assert queue.begin(false,false) == 0;
        assert queue.finish() == GuideRequests.Next.CHECK;
        assert !GuideRequests.unchanged(early, refreshed, "file1", "file1");
        assert !GuideRequests.unchanged(early, early, "file1", "file2");
        assert GuideRequests.unchanged(refreshed, refreshed, "file2", "file2");
        assert !queue.deferCheck();
        System.out.println("Guide request ordering passed");
    }
}
