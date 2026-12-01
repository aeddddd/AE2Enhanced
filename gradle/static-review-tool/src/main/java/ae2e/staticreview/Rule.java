package ae2e.staticreview;

public abstract class Rule {

    public final String id;
    public final String name;

    protected Rule(String id, String name) {
        this.id = id;
        this.name = name;
    }

    public String label() {
        return id + " " + name;
    }

    public abstract Result run(Context context);
}
