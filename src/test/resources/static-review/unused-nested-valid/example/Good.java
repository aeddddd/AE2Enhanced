package example;

class Good {
    private static class UsedNested {
    }

    Object create() {
        return new UsedNested();
    }
}
