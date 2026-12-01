package example;

class TileBad {
    Object getUpdateTag() {
        return new Object();
    }

    void handleUpdateTag(Object tag) {
        readFromNBT(tag);
    }

    void readFromNBT(Object tag) {
    }
}
