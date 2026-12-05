package demo.handler;

import java.util.List;

class Handler {
    List<Object> batch(Object[] outputs, long count) {
        RecipeBinding binding = null;
        return scaleOutputsByCount(binding.getOutputs(), count);
    }
}
