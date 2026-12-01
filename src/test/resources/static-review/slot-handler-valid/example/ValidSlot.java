package example;

class ValidSlot {
    Object slot = new SlotItemHandler() {
        @Override
        public int getSlotStackLimit() {
            return 1;
        }

        @Override
        public int getItemStackLimit(Object stack) {
            return 1;
        }
    };
}
