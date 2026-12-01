package ae2e.staticreview;

public record Issue(boolean error, String message) {

    public static Issue error(String message) {
        return new Issue(true, message);
    }

    public static Issue warn(String message) {
        return new Issue(false, message);
    }
}
