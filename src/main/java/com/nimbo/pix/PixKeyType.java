package com.nimbo.pix;

/** Pix key types accepted by the simulator. The server always generates {@code RANDOM} keys. */
public enum PixKeyType {
    EMAIL,
    CPF,
    PHONE,
    RANDOM
}
