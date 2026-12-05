package example;

class TestHygieneInvalidTest {
    @Test
    void tautology() {
        assertTrue(true);
    }

    void emptyCatch() {
        try {
            Integer.parseInt("x");
        } catch (NumberFormatException ignored) {
        }
    }

    void repoWrite() throws Exception {
        new java.io.FileOutputStream("research/out.bin");
        java.nio.file.Files.write(java.nio.file.Paths.get("research/out.txt"), new byte[0]);
    }

    @TestFactory
    java.util.List<Object> factory() {
        return java.util.Collections.emptyList();
    }
}
