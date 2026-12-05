package network;

class PacketCatalog {
    Object descriptors() {
        Object[] result = new Object[2];
        result[0] = packet(1, Side.SERVER, PacketPresent.class, null);
        result[1] = packet(2, Side.SERVER, PacketMissing.class, null);
        return result;
    }
}
