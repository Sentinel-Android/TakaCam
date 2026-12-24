package com.adityavarma.phonecam_link.experimental;

import org.junit.After;
import org.junit.Test;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ControlConnectionsTest {
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ControlConnections connections = new ControlConnections();

    @After public void cleanup() {
        connections.closeAll();
        workers.shutdownNow();
    }

    private static final class Pair implements AutoCloseable {
        final Socket peer;
        final Socket phone;
        Pair() throws Exception {
            try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                peer = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
                phone = listener.accept();
            }
        }
        @Override public void close() throws Exception {
            peer.close(); phone.close();
        }
    }

    private Future<?> readUntilClosed(Pair pair, CountDownLatch reading) {
        return workers.submit(() -> connections.serve(pair.phone, () -> true, socket -> {
            reading.countDown();
            while (socket.getInputStream().read() != -1) { }
        }));
    }

    @Test public void pcOrderlyDisconnectFinishesWithoutEscaping() throws Exception {
        connections.open();
        try (Pair pair = new Pair()) {
            CountDownLatch reading = new CountDownLatch(1);
            Future<?> result = readUntilClosed(pair, reading);
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            pair.peer.close();
            result.get(2, TimeUnit.SECONDS);
            assertTrue(pair.phone.isClosed());
        }
    }

    @Test public void pcResetDoesNotEscapeControlWorker() throws Exception {
        connections.open();
        try (Pair pair = new Pair()) {
            CountDownLatch reading = new CountDownLatch(1);
            Future<?> result = readUntilClosed(pair, reading);
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            pair.peer.setSoLinger(true, 0);
            pair.peer.close();
            result.get(2, TimeUnit.SECONDS);
            assertTrue(pair.phone.isClosed());
        }
    }

    @Test public void phoneDisconnectUnblocksItsWaitingReader() throws Exception {
        connections.open();
        try (Pair pair = new Pair()) {
            CountDownLatch reading = new CountDownLatch(1);
            Future<?> result = readUntilClosed(pair, reading);
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            pair.phone.close();
            result.get(2, TimeUnit.SECONDS);
        }
    }

    @Test public void stopClosesAllWaitingControlConnections() throws Exception {
        connections.open();
        List<Pair> pairs = new ArrayList<>();
        List<Future<?>> results = new ArrayList<>();
        CountDownLatch reading = new CountDownLatch(3);
        try {
            for (int i = 0; i < 3; i++) {
                Pair pair = new Pair(); pairs.add(pair);
                results.add(readUntilClosed(pair, reading));
            }
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            connections.closeAll();
            connections.closeAll(); // repeated Stop is harmless
            for (Future<?> result : results) result.get(2, TimeUnit.SECONDS);
            for (Pair pair : pairs) assertTrue(pair.phone.isClosed());
        } finally {
            for (Pair pair : pairs) pair.close();
        }
    }

    @Test public void disconnectingOneViewerPreservesAnotherConnection() throws Exception {
        connections.open();
        try (Pair first = new Pair(); Pair second = new Pair()) {
            CountDownLatch reading = new CountDownLatch(2);
            Future<?> firstResult = readUntilClosed(first, reading);
            AtomicInteger received = new AtomicInteger(-1);
            Future<?> secondResult = workers.submit(() -> connections.serve(second.phone, () -> true, socket -> {
                reading.countDown();
                received.set(socket.getInputStream().read());
            }));
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            first.phone.close();
            firstResult.get(2, TimeUnit.SECONDS);
            assertFalse(secondResult.isDone());
            second.peer.getOutputStream().write(37);
            second.peer.getOutputStream().flush();
            secondResult.get(2, TimeUnit.SECONDS);
            assertEquals(37, received.get());
        }
    }

    @Test public void lateAcceptAfterStopIsClosedWithoutStartingHandler() throws Exception {
        connections.open(); connections.closeAll();
        try (Pair pair = new Pair()) {
            AtomicBoolean called = new AtomicBoolean();
            connections.serve(pair.phone, () -> true, socket -> called.set(true));
            assertFalse(called.get());
            assertTrue(pair.phone.isClosed());
        }
    }

    @Test public void restartCanAcceptFreshConnections() throws Exception {
        connections.open(); connections.closeAll(); connections.open();
        try (Pair pair = new Pair()) {
            pair.peer.getOutputStream().write(44);
            AtomicInteger received = new AtomicInteger();
            connections.serve(pair.phone, () -> true, socket -> received.set(socket.getInputStream().read()));
            assertEquals(44, received.get());
        }
    }

    @Test public void unexpectedProgrammingErrorsRemainVisibleAndSocketStillCloses() throws Exception {
        connections.open();
        try (Pair pair = new Pair()) {
            assertThrows(IllegalStateException.class, () ->
                connections.serve(pair.phone, () -> true, socket -> { throw new IllegalStateException("test defect"); }));
            assertTrue(pair.phone.isClosed());
        }
    }
}
