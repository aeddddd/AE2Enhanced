package example;

class WriteOnlyFieldReader {
    int read(WriteOnlyFieldValid value) {
        return value.counter;
    }
}
