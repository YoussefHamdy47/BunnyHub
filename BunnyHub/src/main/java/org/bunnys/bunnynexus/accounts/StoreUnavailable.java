package org.bunnys.bunnynexus.accounts;

/**
 * MongoDB didn't answer within the Bot API's short timeout (audit finding 2). The pipeline answers 503
 * {@code unavailable} at once instead of holding a request slot while the driver waits.
 */
public final class StoreUnavailable extends RuntimeException {
    public StoreUnavailable(Throwable cause) { super("MongoDB unavailable", cause, false, false); }
}
