package example;

class WriteOnlyFieldInvalid {
    private int counter;

    private int mentioned;

    void bump() {
        counter = 1;
        mentioned = 1;
        System.out.println("mentioned");
    }

    int external;
}
class External {
    private int counter;
    void lookup() throws Exception { (External.class).getDeclaredField("counter"); }
    void write(WriteOnlyFieldInvalid value) { value.external = 1; }
}
