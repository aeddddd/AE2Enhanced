package registry;

class GameRegistryManager {
    void register() {
        register(ContentDefinition.BLOCKS);
        register(ContentDefinition.TILES);
        register(ContentDefinition.ITEMS);
    }
}
