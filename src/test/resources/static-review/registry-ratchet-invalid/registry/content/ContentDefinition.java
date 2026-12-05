package registry.content;

class ContentDefinition {
    static final Object BLOCKS = block("renamed", ExampleBlock::new,
            v -> BlockRegistry.EXAMPLE = v, () -> BlockRegistry.EXAMPLE);
    static final Object ITEMS = simple("example_item", ExampleItem::new,
            v -> ItemRegistry.EXAMPLE_ITEM = v, () -> ItemRegistry.EXAMPLE_ITEM);
    static final Object TILES = tile("example_tile", ExampleTile.class);
}
