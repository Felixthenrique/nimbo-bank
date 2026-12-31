package com.nimbo.pix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.nimbo.pix.PixException.Code;

// All values are synthetic: emails in test domains, example CPFs, and invented mobile numbers.
class PixKeysTest {

    // Eleven digits that form both a valid CPF and a valid mobile number in area code 11.
    static final String AMBIGUOUS = "11900000083";

    @ParameterizedTest
    @CsvSource({
            "ana@nimbo.test, EMAIL",
            "'  Ana.Cirro@Nimbo.TEST ', EMAIL",
            "naoeemail@, EMAIL",
            "123.456.789-09, CPF",
            "12345678909, CPF",
            "98765432100, CPF",
            "+55 11 98765-4321, PHONE",
            "(11) 98765-4321, PHONE",
            "11987654321, PHONE",
            "5511987654321, PHONE",
            "56dbb96e-b8ce-4cf8-a540-88bef44d51de, RANDOM",
            "56DBB96E-B8CE-4CF8-A540-88BEF44D51DE, RANDOM"})
    void detectsSingleType(String raw, PixKeyType expected) {
        assertThat(PixKeys.detect(raw)).containsExactly(expected);
    }

    @Test
    void elevenDigitsValidAsCpfAndPhoneAreAmbiguous() {
        assertThat(PixKeys.detect(AMBIGUOUS)).containsExactly(PixKeyType.CPF, PixKeyType.PHONE);
        assertThatThrownBy(() -> PixKeys.parse(AMBIGUOUS, null))
                .isInstanceOf(PixException.class)
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.AMBIGUOUS_PIX_KEY);

        // Once the type is confirmed, each interpretation yields a different key.
        assertThat(PixKeys.parse(AMBIGUOUS, PixKeyType.CPF).value()).isEqualTo(AMBIGUOUS);
        assertThat(PixKeys.parse(AMBIGUOUS, PixKeyType.PHONE).value()).isEqualTo("+55" + AMBIGUOUS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "abc", "1234", "11111111111", "12345678900", "1199"})
    void unrecognizedInputHasNoType(String raw) {
        assertThat(PixKeys.detect(raw)).isEmpty();
        assertThatThrownBy(() -> PixKeys.parse(raw, null))
                .isInstanceOf(PixException.class)
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.INVALID_PIX_KEY);
    }

    @ParameterizedTest
    @CsvSource({
            "'  Ana.Cirro@Nimbo.TEST ', EMAIL, ana.cirro@nimbo.test",
            "teste@example.com, EMAIL, teste@example.com",
            "x@dev.localhost, EMAIL, x@dev.localhost",
            "123.456.789-09, CPF, 12345678909",
            "12345678909, CPF, 12345678909",
            "+55 (11) 98765-4321, PHONE, +5511987654321",
            "(11) 98765-4321, PHONE, +5511987654321",
            "11 98765-4321, PHONE, +5511987654321",
            "55 11 987654321, PHONE, +5511987654321",
            "56DBB96E-B8CE-4CF8-A540-88BEF44D51DE, RANDOM, 56dbb96e-b8ce-4cf8-a540-88bef44d51de"})
    void normalizes(String raw, PixKeyType type, String expected) {
        PixKeys.ParsedKey parsed = PixKeys.parse(raw, null);
        assertThat(parsed.type()).isEqualTo(type);
        assertThat(parsed.value()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "ana@gmail.com, EMAIL",            // Real domain: rejected to avoid personal data.
            "ana@empresa.com.br, EMAIL",
            "ana @nimbo.test, EMAIL",
            "@nimbo.test, EMAIL",
            "ana@nimbo, EMAIL",
            "123.456.789-00, CPF",             // Invalid check digit.
            "000.000.000-00, CPF",
            "123.456.78909, CPF",
            "+55 11 8765-4321, PHONE",         // Landline rather than mobile.
            "+55 01 98765-4321, PHONE",        // Invalid area code.
            "+1 11 98765-4321, PHONE",
            "+11987654321, PHONE",
            "11987654321, RANDOM"})
    void rejectsInvalidValueForType(String raw, PixKeyType type) {
        assertThatThrownBy(() -> PixKeys.parse(raw, type))
                .isInstanceOf(PixException.class)
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.INVALID_PIX_KEY);
    }

    @Test
    void rejectsEmailLongerThanLimit() {
        String local = "a".repeat(PixKeys.MAX_EMAIL_LENGTH - "@nimbo.test".length() + 1);
        assertThatThrownBy(() -> PixKeys.parse(local + "@nimbo.test", null)).isInstanceOf(PixException.class);
        assertThat(PixKeys.parse(local.substring(1) + "@nimbo.test", null).type()).isEqualTo(PixKeyType.EMAIL);
    }

    @Test
    void rejectsMissingKey() {
        assertThatThrownBy(() -> PixKeys.parse(null, PixKeyType.EMAIL)).isInstanceOf(PixException.class);
        assertThatThrownBy(() -> PixKeys.parse(" ", null)).isInstanceOf(PixException.class);
    }
}
