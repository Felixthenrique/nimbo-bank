package com.nimbo.account;

import java.util.UUID;

/** Dados de identificação que podem sair do módulo sem expor a entidade persistida. */
public record AccountReference(UUID accountId, String holderName) {
}
