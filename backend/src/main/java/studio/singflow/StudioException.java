package studio.singflow;

public class StudioException extends RuntimeException {
    public final int status;
    public StudioException(int status, String message) { super(message); this.status = status; }
    public static StudioException bad(String message) { return new StudioException(400, message); }
    public static StudioException missing(String message) { return new StudioException(404, message); }
}
