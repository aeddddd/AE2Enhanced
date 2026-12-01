package example;

class TileGood {
    Object getUpdateTag() {
        return writeToNBT(new Object());
    }

    void handleUpdateTag(Object tag) {
        readFromNBT(tag);
    }

    Object writeToNBT(Object tag) {
        return tag;
    }

    void readFromNBT(Object tag) {
    }
}
