package com.nimbo.account;

import com.nimbo.pix.PixKeyType;

/** Dados opcionais de uma transferência: chave Pix usada e descrição informada por quem envia. */
public record TransferNote(PixKeyType pixKeyType, String pixKey, String description) {

    public static final TransferNote NONE = new TransferNote(null, null, null);
}
