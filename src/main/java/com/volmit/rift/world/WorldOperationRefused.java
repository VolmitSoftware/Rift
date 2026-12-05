package com.volmit.rift.world;

import java.io.IOException;

/**
 * A lifecycle request Rift turned down because of the world's current state or the request itself,
 * such as loading a world that is already loaded. Logged as one line, without a stack trace.
 */
final class WorldOperationRefused extends IOException {
    WorldOperationRefused(String message) {
        super(message);
    }
}
