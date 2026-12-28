package dev.paulo.assistant_service.assistant.exception;

public class ToolLoopLimitExceededException extends RuntimeException {

    public ToolLoopLimitExceededException(int maxIterations) {
        super("Tool loop exceeded " + maxIterations + " iterations");
    }
}
