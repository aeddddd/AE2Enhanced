package ae2e.staticreview;

public record Issue(boolean error, String code, String subject, String message) {
    public static Issue error(String code, String subject, String message) {
        return new Issue(true, code, subject, message);
    }

    public static Issue error(String code, String message) {
        return error(code, "", message);
    }

    public static Issue warn(String code, String subject, String message) {
        return new Issue(false, code, subject, message);
    }

    public String key() {
        return (error ? "" : "WARN:") + code + (subject.isEmpty() ? "" : ":" + subject);
    }
}
