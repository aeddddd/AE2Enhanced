package ae2e.staticreview;

import java.util.List;

public final class Result {

    public final String detail;
    public final List<Issue> issues;

    public Result(String detail, List<Issue> issues) {
        this.detail = detail;
        this.issues = List.copyOf(issues);
    }

    public static Result of(String detail, List<Issue> issues) {
        return new Result(detail, issues);
    }

    public boolean hasErrors() {
        for (Issue issue : issues) {
            if (issue.error()) {
                return true;
            }
        }
        return false;
    }
}
