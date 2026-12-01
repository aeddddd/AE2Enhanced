package bad;

class Bad {
    Object packet = new PacketDescriptor();
    void run() {
        registerMessage(1, null);
        GameRegistry.register("x");
    }
}
