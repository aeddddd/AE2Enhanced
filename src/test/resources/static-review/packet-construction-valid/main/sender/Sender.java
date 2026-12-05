package sender;

class Sender {
    Object first = new network.PacketPresent();
    java.util.function.Supplier<Object> second = network.PacketMissing::new;
}
