package example;

class WriteOnlyFieldValid {
    int counter;
    private int reflected;

    void initializeReflection() {
        reflected = 1;
        getDeclaredField("reflected");
    }

    void bump() {
        counter++;
    }

    int value() {
        return counter;
    }
}
