package example;

class Good {
    private int used = 1;

    int read() {
        return used;
    }
}

class PanelOwnerValid {
    private static final int SLOT_SIZE = 18;

    int width() {
        return SLOT_SIZE;
    }
}

class PanelPeerValid {
    private static final int SLOT_SIZE = 18;

    int height() {
        return SLOT_SIZE;
    }

    private int reflected;
    void access() throws Exception { PanelPeerValid.class.getDeclaredField("reflected"); }
}
