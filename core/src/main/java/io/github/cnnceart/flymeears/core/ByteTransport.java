package io.github.cnnceart.flymeears.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** The connection-scoped byte channel owned by the runtime. Implementations close only their own link. */
public interface ByteTransport {
    InputStream input() throws IOException;
    OutputStream output() throws IOException;
    boolean isOpen();
    void close();
}
