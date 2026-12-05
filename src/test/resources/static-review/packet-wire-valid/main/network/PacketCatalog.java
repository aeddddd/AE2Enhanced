package network;

class PacketCatalog {
    Object descriptors() {
        Object[] result = new Object[3];
        result[0] = packet(1, Side.SERVER, PacketOne.class, null);
        result[1] = packet(2, Side.SERVER, PacketTwo.class, null);
        result[2] = packet(3, Side.SERVER, PacketThree.class, null);
        return result;
    }
}
