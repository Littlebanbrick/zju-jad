package neuroflow.exec;

import java.util.concurrent.BlockingQueue;

public interface SchedulingPolicy {

    String name();

    BlockingQueue<String> createReadyQueue();
}
