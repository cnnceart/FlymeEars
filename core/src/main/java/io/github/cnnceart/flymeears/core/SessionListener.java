package io.github.cnnceart.flymeears.core;

/** Adapter-to-runtime output. Nothing here mutates host state directly. */
public interface SessionListener {
    void publish(Attribute attribute, Object value, Source source);
    void capabilitiesChanged(CapabilitySet capabilities);
    void commandAccepted(Command command);
    void commandConfirmed(Command command);
    void commandRejected(Command command, String reason);
    void commandFailed(Command command, String reason);
    void log(String message);
}
