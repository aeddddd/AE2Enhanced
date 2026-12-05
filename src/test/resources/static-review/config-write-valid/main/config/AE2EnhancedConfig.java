package config;

class AE2EnhancedConfig {
    static Server server = new Server();

    static class Server {
        Crafting crafting = new Crafting();
    }

    static class Crafting {
        boolean specialCrafting;
        int count;
    }
}
