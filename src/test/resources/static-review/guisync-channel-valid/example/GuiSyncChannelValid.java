package example;

class GuiSyncBaseValid {
    static final int CHANNEL = 5;

    @GuiSync(CHANNEL)
    public int first;
}

class GuiSyncChildValid extends GuiSyncBaseValid {
    @GuiSync(6)
    public int second;
}
