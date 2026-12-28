package io.github.cnnceart.flymeears.core;

public enum ConnectionState {
    UNKNOWN,
    DISCONNECTED,
    AUDIO_CONNECTED,
    PROTOCOL_CONNECTING,
    READY,
    RECONNECTING,
    UNAVAILABLE
}
