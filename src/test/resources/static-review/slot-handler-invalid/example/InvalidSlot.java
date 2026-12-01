package example;

class InvalidSlot {
    Object slot = new SlotItemHandler() {
        @Override
        public int getSlotStackLimit() {
            return 1;
        }
    };
}
