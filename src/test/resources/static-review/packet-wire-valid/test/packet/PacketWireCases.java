package packet;

class PacketWireCases {
    static java.util.Map<Integer, Object> createAll() {
        java.util.Map<Integer, Object> cases = new java.util.LinkedHashMap<>();
        cases.put(1, new PacketOne());
        cases.put(2, new PacketTwo());
        cases.put(3, new PacketThree());
        return cases;
    }
}
