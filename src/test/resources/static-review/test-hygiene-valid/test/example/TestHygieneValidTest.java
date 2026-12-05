package example;

import java.io.InputStream;

class TestHygieneValidTest {
    @Test
    void realAssertion() {
        assertTrue(1 + 1 == 2);
    }

    void handledCatch() {
        try {
            Integer.parseInt("x");
        } catch (NumberFormatException exception) {
            System.err.println(exception.getMessage());
        }
    }

    void buildWrite() throws Exception {
        new java.io.FileOutputStream("build/tmp/out.bin");
        java.nio.file.Files.write(java.nio.file.Paths.get("build/tmp/out.txt"), new byte[0]);
    }

    InputStream resource() {
        return TestHygieneValidTest.class.getResourceAsStream("/data.txt");
    }

    @TestFactory
    java.util.List<Object> factory() {
        verify();
        return java.util.Collections.emptyList();
    }

    private void verify() {
        assertTrue(1 + 1 == 2);
    }
}
