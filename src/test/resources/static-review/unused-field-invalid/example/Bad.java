package example;

class PanelOwnerInvalid {
    private static final int SLOT_SIZE = 18;

    int width() {
        return SLOT_SIZE;
    }
}

class PanelTargetInvalid {
    private static final int SLOT_SIZE = 18;

    private int unrelated;
}
class AnotherOwner {
    private int unrelated;
    int use() { this.unrelated = 2; return this.unrelated; }
}
