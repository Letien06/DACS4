package com.p2p.client.network.social;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;

/** Streams 20 ms frames of 16 kHz, 16-bit mono PCM directly to the peer. */
public final class VoiceCallStreamer implements AutoCloseable {
    public static final float SAMPLE_RATE = 16_000f;
    public static final int SAMPLE_SIZE_IN_BITS = 16;
    public static final int CHANNELS = 1;
    public static final boolean SIGNED = true;
    public static final boolean BIG_ENDIAN = false;
    public static final int FRAME_SIZE_BYTES = 640;

    private static final AudioFormat FORMAT = new AudioFormat(
            SAMPLE_RATE, SAMPLE_SIZE_IN_BITS, CHANNELS, SIGNED, BIG_ENDIAN);

    private final DatagramSocket socket;
    private final AtomicBoolean muted = new AtomicBoolean();
    private boolean started;
    private TargetDataLine microphone;
    private SourceDataLine speaker;

    public VoiceCallStreamer() throws SocketException {
        socket = new DatagramSocket();
    }

    public int getLocalPort() {
        return socket.getLocalPort();
    }

    public synchronized void start(InetAddress host, int port, Runnable audioUnavailable) {
        if (socket.isClosed()) throw new IllegalStateException("Audio socket closed");
        if (started) return;
        socket.connect(host, port);
        started = true;
        startWorker("capture", () -> capture(audioUnavailable));
        startWorker("playback", () -> playback(audioUnavailable));
    }

    private void startWorker(String task, Runnable run) {
        Thread worker = new Thread(run, "SafeChat-Voice-" + task + "-" + socket.getLocalPort());
        worker.setDaemon(true);
        worker.start();
    }

    private void capture(Runnable audioUnavailable) {
        try (TargetDataLine line = AudioSystem.getTargetDataLine(FORMAT)) {
            line.open(FORMAT, FRAME_SIZE_BYTES * 4);
            synchronized (this) {
                if (socket.isClosed()) return;
                microphone = line;
                line.start();
            }

            byte[] buffer = new byte[FRAME_SIZE_BYTES];
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            while (!socket.isClosed()) {
                int length = line.read(buffer, 0, buffer.length);
                if (length <= 0 || isMuted()) continue;
                packet.setLength(length);
                try {
                    socket.send(packet);
                } catch (IOException ignored) {
                    // The peer may still be establishing its connection.
                }
            }
        } catch (LineUnavailableException | IllegalArgumentException | IllegalStateException error) {
            if (!socket.isClosed()) audioUnavailable.run();
        }
    }

    private void playback(Runnable audioUnavailable) {
        try (SourceDataLine line = AudioSystem.getSourceDataLine(FORMAT)) {
            line.open(FORMAT, FRAME_SIZE_BYTES * 4);
            synchronized (this) {
                if (socket.isClosed()) return;
                speaker = line;
                line.start();
            }

            byte[] buffer = new byte[FRAME_SIZE_BYTES + 1];
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            while (!socket.isClosed()) {
                packet.setLength(buffer.length);
                try {
                    socket.receive(packet);
                    if (packet.getLength() == FRAME_SIZE_BYTES) line.write(buffer, 0, FRAME_SIZE_BYTES);
                } catch (IOException ignored) {
                    // A receive error leaves the socket available for the next frame.
                }
            }
        } catch (LineUnavailableException | IllegalArgumentException | IllegalStateException error) {
            if (!socket.isClosed()) audioUnavailable.run();
        }
    }

    public void setMuted(boolean value) {
        muted.set(value);
    }

    public boolean isMuted() {
        return muted.get();
    }

    public boolean isRunning() {
        return socket.isConnected() && !socket.isClosed();
    }

    public synchronized void stop() {
        socket.close();
        closeLine(microphone);
        closeLine(speaker);
        microphone = null;
        speaker = null;
    }

    private static void closeLine(DataLine line) {
        if (line != null) line.close();
    }

    @Override
    public void close() {
        stop();
    }
}
