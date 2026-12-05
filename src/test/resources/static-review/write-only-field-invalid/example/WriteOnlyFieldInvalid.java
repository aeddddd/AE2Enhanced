package example;

class WriteOnlyFieldInvalid {
    private int counter;

    private int mentioned;

    void bump() {
        counter = 1;
        mentioned = 1;
        System.out.println("mentioned");
    }
}
