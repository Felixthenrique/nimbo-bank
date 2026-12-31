package com.nimbo.account;

import com.nimbo.pix.PixKeyType;

/** Optional transfer metadata: the Pix key used and the sender-provided description. */
public record TransferNote(PixKeyType pixKeyType, String pixKey, String description) {

    public static final TransferNote NONE = new TransferNote(null, null, null);
}
