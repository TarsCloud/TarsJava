package com.qq.tars.android;

import com.qq.tars.client.push.PushCallback;
import com.qq.tars.client.rpc.PendingRequests;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.rpc.protocol.tars.TarsBodyReader;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsPacketHeader;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Direct TARS v1 client. One writer preserves frame boundaries and a separate
 * reader matches out-of-order replies by request id. Deadlines include queue
 * time. Calls are never replayed after a disconnect.
 */
public final class TarsClient implements Closeable {
    private final String host;
    private final int port;
    private final String servant;
    private final int timeoutMillis;
    public static final int DEFAULT_MAX_IN_FLIGHT = 32;
    private final int maxInFlight;
    private final PendingRequests<Connection, Call<?>> pending;
    private volatile PushCallback pushCallback;
    private final ThreadPoolExecutor pushes;

    /** Register before the first call. Pass null to unsubscribe. Delivery is serialized
     * off the socket reader. On overload the newest notification is dropped. */
    public void setPushCallback(PushCallback callback) {
        pushCallback = callback;
    }

    private final ThreadPoolExecutor writer;
    private final ScheduledThreadPoolExecutor deadlines;
    private Connection current;
    private boolean closed;
    private int sequence;

    public TarsClient(String host, int port, String servant, int timeoutMillis) {
        this(host, port, servant, timeoutMillis, DEFAULT_MAX_IN_FLIGHT);
    }

    /** The limit counts both queued calls and requests awaiting a response. */
    public TarsClient(String host, int port, String servant, int timeoutMillis, int maxInFlight) {
        if (maxInFlight <= 0) throw new IllegalArgumentException("Expected a positive in-flight limit");
        if (host == null || host.isEmpty() || servant == null || servant.isEmpty()
                || port < 1 || port > 65535 || timeoutMillis <= 0) {
            throw new IllegalArgumentException("Expected host, TCP port, servant and positive timeout");
        }
        this.host = host;
        this.port = port;
        this.servant = servant;
        this.timeoutMillis = timeoutMillis;
        this.maxInFlight = maxInFlight;
        pending = new PendingRequests<>(maxInFlight);
        writer = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(maxInFlight),
                r -> new Thread(r, "tars-android-writer"));
        writer.allowCoreThreadTimeOut(true);
        pushes = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(maxInFlight),
                r -> new Thread(r, "tars-android-push"), new ThreadPoolExecutor.DiscardPolicy());
        deadlines = new ScheduledThreadPoolExecutor(1, r -> new Thread(r, "tars-android-deadline"));
        deadlines.setRemoveOnCancelPolicy(true);
    }

    /** Blocking. On Android call this from a background thread. */
    public <R> R invokeSync(String function, TarsBodyWriter writer, TarsBodyReader<R> reader,
                            Map<String, String> context) {
        return await(invokeAsync(function, writer, reader, context));
    }

    public <R> Future<R> invokeAsync(String function, TarsBodyWriter writer, TarsBodyReader<R> reader,
                                     Map<String, String> context) {
        return submit(function, writer, reader, context, TarsPacketHeader.NORMAL);
    }

    /** Completes after the frame is sent. No server acknowledgement is expected. */
    public Future<Void> invokeOneway(String function, TarsBodyWriter writer, Map<String, String> context) {
        return submit(function, writer, null, context, TarsPacketHeader.ONEWAY);
    }

    public void ping() { invokeSync("tars_ping", null, null, null); }

    public <R> R await(Future<R> result) {
        try {
            return result.get();
        } catch (InterruptedException e) {
            result.cancel(true);
            Thread.currentThread().interrupt();
            throw new TarsRpcException("Interrupted waiting for " + servant, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new TarsRpcException("Call to " + servant + " failed", cause);
        }
    }

    private synchronized <R> Future<R> submit(String function, TarsBodyWriter writer,
                                               TarsBodyReader<R> reader, Map<String, String> context,
                                               byte packetType) {
        if (closed) throw new IllegalStateException("Client closed");
        if (function == null || function.isEmpty()) throw new IllegalArgumentException("Missing method name");
        if (pending.size() >= maxInFlight) {
            throw new RejectedExecutionException("TARS in-flight limit reached: " + maxInFlight);
        }
        // Never reuse an id on a connection that could still receive its old response.
        if (sequence == Integer.MAX_VALUE) {
            if (pending.size() != 0) throw new RejectedExecutionException("Waiting for request ids to drain");
            if (current != null) disconnect(current, new IOException("Request id rollover"));
            sequence = 0;
        }
        Map<String, String> metadata = context == null ? null : new HashMap<>(context);
        Call<R> call = new Call<>(++sequence, reader, packetType);
        call.send = () -> send(call, function, writer, metadata);
        pending.register(call.id, call);
        try {
            call.timer = deadlines.schedule(call::expire, timeoutMillis, TimeUnit.MILLISECONDS);
            this.writer.execute(call.send);
        } catch (RuntimeException e) {
            call.cancel(false);
            throw e;
        }
        return call;
    }

    // This is a completion handle, never an executor task. Only the reader,
    // one-way write completion, cancellation or a failure resolves it.
    private final class Call<R> extends FutureTask<R> implements PendingRequests.Entry<Connection> {
        final int id;
        final byte packetType;
        final TarsBodyReader<R> decoder;
        ScheduledFuture<?> timer;
        Runnable send;
        Connection channel;

        Call(int id, TarsBodyReader<R> decoder, byte packetType) {
            super(() -> null);
            this.id = id;
            this.decoder = decoder;
            this.packetType = packetType;
        }

        @Override public Connection getChannel() { return channel; }

        @Override public void fail(Throwable error) {
            synchronized (TarsClient.this) { setException(error); }
        }

        void expire() {
            synchronized (TarsClient.this) {
                if (isDone()) return;
                SocketTimeoutException error = new SocketTimeoutException("Deadline exceeded calling " + servant);
                setException(error);
                discardIfIdle(error);
            }
        }

        @Override public boolean cancel(boolean interrupt) {
            synchronized (TarsClient.this) {
                if (!super.cancel(false)) return false;
                discardIfIdle(new IOException("Call cancelled"));
                return true;
            }
        }

        private void discardIfIdle(IOException cause) {
            if (channel != null && pending.size() == 0) disconnect(channel, cause);
        }

        void complete(R value) {
            synchronized (TarsClient.this) { set(value); }
        }

        void receive(Header header, TarsInputStream response) {
            try {
                if (header.ret != 0) {
                    fail(new TarsRpcException(header.ret, response.readString(8, false)));
                } else {
                    complete(decoder == null ? null :
                            decoder.readFrom(new TarsInputStream(response.read((byte[]) null, 6, true))));
                }
            } catch (RuntimeException e) {
                // The whole frame has already been read. A bad body affects only this request.
                fail(e);
            }
        }

        @Override protected void done() {
            synchronized (TarsClient.this) {
                pending.remove(id, this);
                if (timer != null) timer.cancel(false);
                if (send != null) writer.remove(send);
                send = null;
            }
        }
    }

    // All registry and connection transitions are guarded by the client.
    // Encoding, decoding, connect, write and read never hold that monitor.
    private void send(Call<?> call, String function, TarsBodyWriter bodyWriter, Map<String, String> context) {
        if (call.isDone()) return;
        byte[] frame;
        try {
            TarsOutputStream body = new TarsOutputStream();
            if (bodyWriter != null) bodyWriter.writeTo(body);
            TarsOutputStream packet = new TarsOutputStream();
            TarsPacketHeader.writeRequest(packet, TarsPacketHeader.VERSION, call.packetType, 0, call.id, servant, function);
            packet.write(body.toByteArray(), 7);
            TarsPacketHeader.writeTrailer(packet, timeoutMillis, context, null);
            frame = packet.toByteArray();
            if (frame.length > TarsPacketHeader.MAX_LENGTH - TarsPacketHeader.LENGTH_BYTES) {
                throw new IOException("TARS request too large");
            }
        } catch (IOException | RuntimeException e) {
            call.fail(e);
            return;
        }

        Connection channel;
        synchronized (this) {
            if (closed || call.isDone()) return;
            if (current == null) current = new Connection();
            channel = current;
            call.channel = channel;
        }
        try {
            if (channel.out == null) channel.connect();
            ScheduledFuture<?> watchdog;
            synchronized (this) {
                if (call.isDone() || current != channel) return;
                channel.lastSent = call.id;
                channel.writing = call;
                // Socket has no write timeout. A stalled partial frame cannot be
                // skipped, even if the caller cancels its own future.
                watchdog = deadlines.schedule(() -> writeTimeout(channel, call), timeoutMillis, TimeUnit.MILLISECONDS);
            }
            try {
                channel.out.writeInt(frame.length + TarsPacketHeader.LENGTH_BYTES);
                channel.out.write(frame);
                channel.out.flush();
                if (call.packetType == TarsPacketHeader.ONEWAY) call.complete(null);
            } finally {
                synchronized (this) { channel.writing = null; }
                watchdog.cancel(false);
            }
        } catch (IOException | RuntimeException e) {
            disconnect(channel, e);
        }
    }

    private synchronized void writeTimeout(Connection channel, Call<?> call) {
        if (channel.writing == call) disconnect(channel, new SocketTimeoutException("TARS write timeout"));
    }

    private final class Connection {
        final Socket socket = new Socket();
        DataOutputStream out;
        Call<?> writing;
        int lastSent;

        void connect() throws IOException {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            socket.setTcpNoDelay(true);
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            new Thread(this::readFrames, "tars-android-reader").start();
        }

        void readFrames() {
            try {
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                while (true) {
                    // Idle connections may wait indefinitely. Bound partial frames only.
                    int first = in.read();
                    if (first < 0) throw new IOException("TARS peer disconnected");
                    socket.setSoTimeout(timeoutMillis);
                    int length = (first << 24) | (in.readUnsignedByte() << 16) | in.readUnsignedShort();
                    if (length <= TarsPacketHeader.LENGTH_BYTES || length > TarsPacketHeader.MAX_LENGTH) {
                        throw new IOException("Invalid TARS response length " + length);
                    }
                    byte[] bytes = new byte[length - TarsPacketHeader.LENGTH_BYTES];
                    in.readFully(bytes);
                    socket.setSoTimeout(0);
                    dispatch(new TarsInputStream(bytes));
                }
            } catch (IOException | RuntimeException e) {
                disconnect(this, e);
            }
        }

        void dispatch(TarsInputStream response) throws IOException {
            Header header = new Header();
            TarsPacketHeader.readResponse(response, header);
            Call<?> call;
            synchronized (TarsClient.this) {
                if (current != this) return;
                if (header.version != TarsPacketHeader.VERSION || header.type != TarsPacketHeader.NORMAL
                        || header.id < 0 || header.id > lastSent) {
                    throw new IOException("Unexpected TARS response id " + header.id);
                }
                if (header.id == 0) {
                    byte[] data = response.read((byte[]) null, 6, false);
                    if ("_reconnect_".equals(response.readString(8, false))) {
                        notifyPush(true);
                        throw new IOException("Server requested reconnect");
                    }
                    PushCallback callback = pushCallback;
                    if (header.ret == 0 && callback != null && data != null) {
                        pushes.execute(() -> {
                            if (callback != pushCallback) return;
                            try {
                                callback.onPush(data);
                            } catch (RuntimeException ignored) {
                                // A user callback must not affect ordinary RPCs.
                            }
                        });
                    }
                    return;
                }
                call = pending.get(header.id);
                // Late, duplicate and one-way replies must not complete a different call.
                if (call == null || call.channel != this || call.packetType == TarsPacketHeader.ONEWAY) return;
            }
            call.receive(header, response);
        }
    }

    private static final class Header implements TarsPacketHeader.Response {
        short version;
        byte type;
        int id;
        int ret;
        public void setVersion(short value) { version = value; }
        public void setPacketType(byte value) { type = value; }
        public void setRequestId(int value) { id = value; }
        public void setMessageType(int value) { /* No routing flags needed for a direct client. */ }
        public void setRet(int value) { ret = value; }
    }

    private void notifyPush(boolean reconnect) {
        PushCallback callback = pushCallback;
        if (callback == null || closed) return;
        pushes.execute(() -> {
            if (callback != pushCallback) return;
            try {
                if (reconnect) callback.onReconnect();
                else callback.onClose(host + ":" + port);
            } catch (RuntimeException ignored) {
                // Keep the dispatcher available for the next connection.
            }
        });
    }

    private synchronized void disconnect(Connection channel, Throwable cause) {
        if (current != channel) return;
        current = null;
        try { channel.socket.close(); } catch (IOException ignored) { /* already disconnected */ }
        pending.failChannel(channel, cause);
        notifyPush(false);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        for (Call<?> call : pending.snapshot()) call.cancel(false);
        if (current != null) disconnect(current, new IOException("Client closed"));
        pushCallback = null;
        pushes.shutdownNow();
        writer.shutdownNow();
        deadlines.shutdownNow();
    }
}
