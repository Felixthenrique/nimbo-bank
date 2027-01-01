package com.nimbo.account;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Generates clearly fictitious holder names with cloud-inspired surnames. */
public final class FictitiousNames {

    private static final List<String> FIRST =
            List.of(
                    "Lia", "Davi", "Nina", "Caio", "Iara", "Tomás", "Bia", "Joaquim", "Luna",
                    "Ravi", "Íris", "Otávio");
    private static final List<String> LAST =
            List.of(
                    "Cirro", "Estrato", "Cúmulo", "Nimbo", "Garoa", "Neblina", "Orvalho", "Brisa",
                    "Aragem");

    private FictitiousNames() {}

    public static String next() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return FIRST.get(random.nextInt(FIRST.size()))
                + " "
                + LAST.get(random.nextInt(LAST.size()));
    }

    /** Converts "Tomás Cúmulo" to "tomas.cumulo" when building test email addresses. */
    public static String slug(String name) {
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9]+", ".");
    }
}
