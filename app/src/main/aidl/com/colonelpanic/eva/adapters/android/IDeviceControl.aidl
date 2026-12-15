package com.colonelpanic.eva.adapters.android;
import android.graphics.Bitmap;

/**
 * Screen state and fixed input primitives, executed by a Shizuku user service running as shell.
 * Payloads are bounded JSON; commands are a fixed set of named operations, never shell text.
 */
interface IDeviceControl {
    void destroy() = 16777114;
    // Transactions 1 and 2 carried the retired element observe/act protocol, and 3 returned state
    // inline, which could exceed Binder's reply limit; do not reuse them.
    /** One Portal-shaped primitive command; returns {"ok":…, "detail":…}. */
    String command(String method, String params, long timeoutMillis) = 4;
    /** PNG bytes, streamed because a screen capture can exceed the Binder transaction limit. */
    ParcelFileDescriptor screenshot(long timeoutMillis) = 5;
    /** Portal-shaped screen state as UTF-8 JSON, streamed because a full tree can exceed Binder's limit. */
    ParcelFileDescriptor state(long timeoutMillis) = 6;
    /** Turns one accessibility service on, or off and on again when [restart] and it is already on. */
    void enableAccessibilityService(String component, boolean restart) = 7;
    /** Scaled screen pixels plus the unscaled dimensions of that same capture. */
    Bitmap videoFrame(out int[] screenSize, long timeoutMillis) = 8;
}
