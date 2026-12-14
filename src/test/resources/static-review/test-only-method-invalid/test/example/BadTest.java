package example;

class BadTest {
    int call() {
        return BadProd.onlyTests();
    }
    static { BadProd.mixed(1); }
}
