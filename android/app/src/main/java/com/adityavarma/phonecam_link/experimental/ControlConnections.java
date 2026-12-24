package com.adityavarma.phonecam_link.experimental;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Owns camera control sockets for both connection modes through disconnect, stop and restart. */
public final class ControlConnections {
    public interface Session {
        void run(Socket socket) throws IOException;
    }

    private final Set<Socket> clients = new HashSet<>();
    private boolean accepting;

    public synchronized void open() {
        accepting = true;
    }

    public void serve(Socket socket, BooleanSupplier active, Session session) {
        synchronized (this) {
            if (!accepting || !active.getAsBoolean()) {
                closeQuietly(socket);
                return;
            }
            clients.add(socket);
        }
        try {
            if (active.getAsBoolean()) session.run(socket);
        } catch (IOException disconnected) {
            // EOF/reset, a peer disconnect and our own stop/close are normal
            // connection termination. Never let these escape an Android thread.
        } finally {
            synchronized (this) {
                clients.remove(socket);
            }
            closeQuietly(socket);
        }
    }

    public void closeAll() {
        final List<Socket> closing;
        synchronized (this) {
            accepting = false;
            closing = new ArrayList<>(clients);
            clients.clear();
        }
        for (Socket socket : closing) closeQuietly(socket);
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Socket closure is idempotent, including simultaneous peer/local close.
        }
    }
}
