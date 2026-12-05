package example;

class GuiSyncBaseInvalid {
    static final int CHANNEL = 5;

    @GuiSync(5)
    public int first;
}

class GuiSyncChildInvalid extends GuiSyncBaseInvalid {
    @GuiSync(CHANNEL)
    public int second;
}
