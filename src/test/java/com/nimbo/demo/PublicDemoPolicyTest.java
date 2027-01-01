package com.nimbo.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbo.auth.AuthProperties;
import com.nimbo.security.SecurityProperties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

class PublicDemoPolicyTest {
    private static final AuthProperties AUTH =
            new AuthProperties(null, null, null, null, null, null, null, null);

    private static SecurityProperties settings(String rp, Set<String> origins) {
        return new SecurityProperties(
                null,
                null,
                null,
                null,
                null,
                new SecurityProperties.WebAuthn(true, rp, null, origins));
    }

    @Test
    void exactHttpsOriginAllowed() {
        assertThat(
                        PublicDemoPolicy.validOrigin(
                                settings("nimbo.example.test", Set.of("https://nimbo.example.test"))
                                        .webauthn()))
                .isTrue();
        new PublicDemoPolicy(
                true,
                true,
                true,
                "strict",
                "",
                "cookie",
                false,
                AUTH,
                settings("nimbo.example.test", Set.of("https://nimbo.example.test")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://nimbo.example.test",
                "https://evil.example.test",
                "https://nimbo.example.test:8080",
                "https://nimbo.example.test/",
                "https://nimbo.example.test/path",
                "https://user@nimbo.example.test"
            })
    void rejectsAlternateOrigins(String origin) {
        assertThat(
                        PublicDemoPolicy.validOrigin(
                                settings("nimbo.example.test", Set.of(origin)).webauthn()))
                .isFalse();
    }

    @Test
    void insecureCookieOrFixturesFailClosed() {
        SecurityProperties security =
                settings("nimbo.example.test", Set.of("https://nimbo.example.test"));
        assertThatThrownBy(
                        () ->
                                new PublicDemoPolicy(
                                        true, false, true, "strict", "", "cookie", false, AUTH,
                                        security))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(
                        () ->
                                new PublicDemoPolicy(
                                        true, true, true, "strict", "", "cookie", true, AUTH,
                                        security))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(
                        () ->
                                new PublicDemoPolicy(
                                        true,
                                        true,
                                        true,
                                        "strict",
                                        "example.test",
                                        "cookie",
                                        false,
                                        AUTH,
                                        security))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(
                        () ->
                                new PublicDemoPolicy(
                                        true,
                                        true,
                                        true,
                                        "strict",
                                        "",
                                        "cookie",
                                        false,
                                        AUTH,
                                        settings("localhost", Set.of("http://localhost:8088"))))
                .isInstanceOf(IllegalStateException.class);
    }
}
