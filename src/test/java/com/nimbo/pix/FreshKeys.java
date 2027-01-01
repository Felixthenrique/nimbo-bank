package com.nimbo.pix;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Fresh synthetic values for each test. Because the database persists records between runs, fixed
 * values such as CPFs or emails would collide on the second run.
 */
final class FreshKeys {

    private FreshKeys() {}

    static String email(String prefix) {
        return prefix + "." + UUID.randomUUID().toString().substring(0, 8) + "@nimbo.test";
    }

    static String cpf() {
        while (true) {
            String base = String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
            String ten = base + checkDigit(base);
            String cpf = ten + checkDigit(ten);
            if (PixKeys.detect(cpf).equals(List.of(PixKeyType.CPF))) {
                return cpf;
            }
        }
    }

    /** Canonical mobile phone number in +55DDD9XXXXXXXX format. */
    static String phone() {
        while (true) {
            String phone =
                    "119" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
            if (PixKeys.detect(phone).equals(List.of(PixKeyType.PHONE))) {
                return "+55" + phone;
            }
        }
    }

    private static int checkDigit(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            sum += (digits.charAt(i) - '0') * (digits.length() + 1 - i);
        }
        int rest = (sum * 10) % 11;
        return rest == 10 ? 0 : rest;
    }
}
