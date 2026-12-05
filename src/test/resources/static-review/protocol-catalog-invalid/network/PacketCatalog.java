package network;

class PacketCatalog {
    static final int NEXT_DISCRIMINATOR = 3;

    void register() {
        packet(0, Side.SERVER, PacketOne.class, PacketOne.Handler.class);
        packet(1, Side.CLIENT, PacketTwo.class, PacketTwo.Handler.class);
    }
}
