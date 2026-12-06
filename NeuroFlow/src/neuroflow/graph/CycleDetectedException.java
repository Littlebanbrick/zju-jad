package neuroflow.graph;

public class CycleDetectedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public CycleDetectedException(String message) {
        super(message);
    }
}