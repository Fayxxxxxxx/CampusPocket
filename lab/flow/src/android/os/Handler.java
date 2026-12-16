package android.os;
import java.util.PriorityQueue;

public class Handler {
    private record Event(long when, long order, Runnable task) implements Comparable<Event> {
        public int compareTo(Event other) {
            int result = Long.compare(when, other.when);
            return result == 0 ? Long.compare(order, other.order) : result;
        }
    }
    private final PriorityQueue<Event> events = new PriorityQueue<>();
    private long order;
    public boolean post(Runnable task) { return postDelayed(task, 0); }
    public boolean postDelayed(Runnable task, long delay) {
        events.add(new Event(SystemClock.clock + delay, order++, task));
        return true;
    }
    public void removeCallbacks(Runnable task) { events.removeIf(event -> event.task == task); }
    public void until(long end) {
        int budget = 50_000;
        while (!events.isEmpty() && events.peek().when <= end) {
            if (--budget == 0) throw new AssertionError("Scheduler loop made no progress");
            Event event = events.remove();
            SystemClock.clock = event.when;
            event.task.run();
        }
        SystemClock.clock = end;
    }
}
