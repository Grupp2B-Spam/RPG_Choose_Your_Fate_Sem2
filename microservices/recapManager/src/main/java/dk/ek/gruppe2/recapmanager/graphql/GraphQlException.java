package dk.ek.gruppe2.recapmanager.graphql;

public class GraphQlException extends RuntimeException {
    public GraphQlException(String message) { super(message); }
    public GraphQlException(String message, Throwable cause) { super(message, cause); }
    public static final class TimedOut extends GraphQlException {
        public TimedOut(Throwable cause) { super("GraphQL request deadline exceeded", cause); }
    }
}
