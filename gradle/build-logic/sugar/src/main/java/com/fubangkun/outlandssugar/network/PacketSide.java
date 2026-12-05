package com.fubangkun.outlandssugar.network;

/**
 * Receiving side(s) for an {@link AutoPacket} record.
 */
public enum PacketSide {
    /**
     * Received on the client side (sent from server to client).
     */
    CLIENT,
    /**
     * Received on the server side (sent from client to server).
     */
    SERVER,
    /**
     * Registered for both client and server sides.
     */
    BOTH
}
