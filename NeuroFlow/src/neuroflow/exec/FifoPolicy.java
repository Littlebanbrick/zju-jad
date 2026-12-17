package neuroflow.exec;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class FifoPolicy implements SchedulingPolicy {

    @Override
    public String name() {
        return "none";
    }

    @Override
    public BlockingQueue<String> createReadyQueue() {
        return new LinkedBlockingQueue<>();
    }
}
