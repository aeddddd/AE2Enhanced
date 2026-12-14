package example;

class Bad {
    private static class Unused {
    }

    // CommentOnly appears here but has no type references.
    private static class CommentOnly { CommentOnly() {} }
}
