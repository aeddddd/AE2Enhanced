package example;

class UnusedPublicConstantValid {
    public static final int USED_PUBLIC_CONSTANT = 7;
    public static final int RESOURCE_PUBLIC_CONSTANT = 8;

    int value() {
        return USED_PUBLIC_CONSTANT;
    }
}
