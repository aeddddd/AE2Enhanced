package proxy;

class ClientProxy {
    void models() {
        register(ContentDefinition.BLOCKS);
        register(ContentDefinition.ITEMS);
        partModels().registerModels(definition.partModels.get());
    }
}
