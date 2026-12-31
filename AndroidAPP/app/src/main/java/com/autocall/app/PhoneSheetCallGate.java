package com.autocall.app;

final class PhoneSheetCallGate {
    private String handledPhone;

    PhoneSheetCallGate(String handledPhone) {
        this.handledPhone = handledPhone;
    }

    boolean shouldHandle(String phone) {
        if (phone == null || phone.equals(handledPhone)) {
            return false;
        }
        handledPhone = phone;
        return true;
    }

    String handledPhone() {
        return handledPhone;
    }

    void clear() {
        handledPhone = null;
    }
}
