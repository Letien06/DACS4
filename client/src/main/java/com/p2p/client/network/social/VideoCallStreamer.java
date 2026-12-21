package com.p2p.client.network.social;

import com.github.sarxos.webcam.Webcam;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Direct UDP video for SafeChat calls.
 * Captures real physical webcam via Sarxos Webcam Capture API, supports live Screen Sharing via Robot,
 * provides immediate local preview (PiP), and includes virtual avatar fallback when webcam is busy.
 */
public final class VideoCallStreamer implements AutoCloseable {
    public enum SourceMode {
        CAMERA,
        SCREEN_SHARE
    }

    private static final int MAGIC = 0x56494445; // "VIDE"
    private static final int HEADER_SIZE = 16;
    private static final int CHUNK_PAYLOAD_SIZE = 1100;
    private static final int PACKET_BUFFER_SIZE = HEADER_SIZE + CHUNK_PAYLOAD_SIZE;

    private static final int MAX_CHUNKS = 96;
    private static final int MAX_PENDING_FRAMES = 8;

    private static final int TARGET_WIDTH = 320;
    private static final int TARGET_HEIGHT = 240;

    private final DatagramSocket socket;
    private final String localDisplayName;
    private volatile CaptureSource source = new CaptureSource(SourceMode.CAMERA, true);
    private volatile Consumer<BufferedImage> localFrameListener = frame -> {};
    private volatile Consumer<BufferedImage> remoteFrameListener = frame -> {};

    private Thread captureThread;
    private boolean receiving;
    private int frameSequence;
    private Webcam webcam;
    private Robot robot;

    private record CaptureSource(SourceMode mode, boolean enabled) {}

    public VideoCallStreamer(String localDisplayName) throws SocketException {
        socket = new DatagramSocket();
        this.localDisplayName = localDisplayName == null || localDisplayName.isBlank() ? "SafeChat" : localDisplayName;
    }

    public int getLocalPort() {
        return socket.getLocalPort();
    }

    public void onLocalFrame(Consumer<BufferedImage> listener) {
        localFrameListener = listener;
    }

    public void onRemoteFrame(Consumer<BufferedImage> listener) {
        remoteFrameListener = listener;
    }

    public synchronized void setVideoEnabled(boolean enabled) {
        source = new CaptureSource(source.mode(), enabled);
    }

    public boolean isVideoEnabled() {
        return source.enabled();
    }

    public synchronized void selectSource(SourceMode mode, boolean enabled) {
        source = new CaptureSource(mode, enabled);
    }

    public SourceMode getSourceMode() {
        return source.mode();
    }

    public synchronized void startPreview() {
        if (captureThread != null || socket.isClosed()) return;
        captureThread = worker("Capture", this::capture);
    }

    public synchronized void start(InetAddress remoteAddress, int remotePort) {
        if (socket.isClosed()) throw new IllegalStateException("Video socket closed");
        if (receiving) return;
        socket.connect(remoteAddress, remotePort);
        receiving = true;
        startPreview();
        worker("Receive", this::receive);
    }

    private Thread worker(String task, Runnable run) {
        Thread thread = new Thread(run, "SafeChat-Video-" + task + "-" + socket.getLocalPort());
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void capture() {
        ImageWriter writer = null;
        try {
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) return;
            writer = writers.next();
            ImageWriteParam settings = writer.getDefaultWriteParam();
            settings.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            settings.setCompressionQuality(0.55f);

            long frameCounter = 0;
            CaptureSource previous = null;
            while (!socket.isClosed()) {
                long start = System.nanoTime();
                CaptureSource active = source;
                boolean camera = active.enabled() && active.mode() == SourceMode.CAMERA;
                if (previous != active && camera && webcam == null) openWebcam();
                if (!camera) closeWebcam();
                previous = active;

                BufferedImage frame = active.enabled() ? captureFrame(active.mode(), frameCounter++) : null;
                if (source == active && !socket.isClosed()) {
                    localFrameListener.accept(frame);
                    if (socket.isConnected()) sendFrame(frame, active, writer, settings);
                }
                long elapsed = (System.nanoTime() - start) / 1_000_000L;
                Thread.sleep(Math.max(15, (active.enabled() ? 60 : 200) - elapsed));
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            if (writer != null) writer.dispose();
            closeWebcam();
        }
    }

    private void openWebcam() {
        try {
            webcam = Webcam.getDefault();
            if (webcam == null || socket.isClosed()) return;
            Dimension chosen = webcam.getViewSize();
            for (Dimension size : webcam.getViewSizes()) {
                if (size.width == TARGET_WIDTH && size.height == TARGET_HEIGHT) chosen = size;
            }
            if (!webcam.isOpen()) {
                webcam.setViewSize(chosen);
                webcam.open(true);
            }
        } catch (RuntimeException | LinkageError error) {
            closeWebcam();
        }
    }

    private void closeWebcam() {
        if (webcam == null) return;
        try {
            webcam.close();
        } catch (RuntimeException | LinkageError ignored) { }
        webcam = null;
    }

    private BufferedImage captureFrame(SourceMode mode, long tick) {
        if (mode == SourceMode.SCREEN_SHARE) {
            try {
                if (robot == null) robot = new Robot();
                Dimension size = Toolkit.getDefaultToolkit().getScreenSize();
                return scaled(robot.createScreenCapture(new Rectangle(size)));
            } catch (AWTException | RuntimeException ignored) {
                return null;
            }
        }
        if (webcam != null && webcam.isOpen()) {
            try {
                BufferedImage frame = webcam.getImage();
                if (frame != null) return scaled(frame);
            } catch (RuntimeException | LinkageError ignored) { }
        }
        return generateVirtualAvatarFrame(tick);
    }

    private static BufferedImage scaled(BufferedImage frame) {
        BufferedImage resized = new BufferedImage(TARGET_WIDTH, TARGET_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(frame, 0, 0, TARGET_WIDTH, TARGET_HEIGHT, null);
        graphics.dispose();
        return resized;
    }

    private BufferedImage generateVirtualAvatarFrame(long tick) {
        BufferedImage img = new BufferedImage(TARGET_WIDTH, TARGET_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        g.setColor(new Color(0x11, 0x14, 0x1D));
        g.fillRect(0, 0, TARGET_WIDTH, TARGET_HEIGHT);

        double phase = (tick * 0.1);
        int haloX = (int) (TARGET_WIDTH / 2 + Math.cos(phase) * 30);
        int haloY = (int) (TARGET_HEIGHT / 2 + Math.sin(phase) * 15);
        g.setColor(new Color(0x38, 0x8B, 0xF5, 0x20));
        g.fillOval(haloX - 70, haloY - 70, 140, 140);

        int avatarSize = 80;
        int ax = (TARGET_WIDTH - avatarSize) / 2;
        int ay = (TARGET_HEIGHT - avatarSize) / 2 - 15;
        g.setColor(new Color(0x1B, 0x22, 0x30));
        g.fillOval(ax, ay, avatarSize, avatarSize);
        g.setColor(new Color(0x40, 0x4B, 0x62));
        g.setStroke(new BasicStroke(2.0f));
        g.drawOval(ax, ay, avatarSize, avatarSize);

        String initial = localDisplayName.isEmpty() ? "R" : localDisplayName.substring(0, 1).toUpperCase();
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 32));
        g.setColor(new Color(0x86, 0xA0, 0xEE));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(initial, ax + (avatarSize - fm.stringWidth(initial)) / 2, ay + (avatarSize + fm.getAscent()) / 2 - 4);

        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        g.setColor(new Color(0xF0, 0xF2, 0xF5));
        fm = g.getFontMetrics();
        g.drawString(localDisplayName, (TARGET_WIDTH - fm.stringWidth(localDisplayName)) / 2, ay + avatarSize + 26);

        g.setColor(new Color(0x00, 0x00, 0x00, 0x80));
        g.fillRoundRect(10, 10, 80, 20, 8, 8);
        g.setColor(new Color(0x4F, 0xBF, 0x8F));
        g.fillOval(16, 16, 8, 8);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
        g.drawString("AVATAR", 30, 24);

        g.dispose();
        return img;
    }

    private void sendFrame(BufferedImage frame, CaptureSource active, ImageWriter writer, ImageWriteParam settings) {
        try {
            if (frame == null) {
                if (source != active) return;
                sendChunk(++frameSequence, 0, 1, 2, new byte[0], 0, 0);
                return;
            }

            ByteArrayOutputStream bytes = new ByteArrayOutputStream(16_384);
            try (MemoryCacheImageOutputStream output = new MemoryCacheImageOutputStream(bytes)) {
                writer.setOutput(output);
                writer.write(null, new IIOImage(frame, null, null), settings);
            }
            byte[] jpeg = bytes.toByteArray();
            int count = (jpeg.length + CHUNK_PAYLOAD_SIZE - 1) / CHUNK_PAYLOAD_SIZE;
            if (count == 0 || count > MAX_CHUNKS) return;

            int frameId = ++frameSequence;
            int flags = active.mode() == SourceMode.SCREEN_SHARE ? 1 : 0;
            for (int index = 0; index < count && source == active && !socket.isClosed(); index++) {
                int offset = index * CHUNK_PAYLOAD_SIZE;
                int length = Math.min(CHUNK_PAYLOAD_SIZE, jpeg.length - offset);
                sendChunk(frameId, index, count, flags, jpeg, offset, length);
            }
        } catch (IOException ignored) {
            // Later frames can still be delivered after a packet is lost.
        }
    }

    private void sendChunk(int frameId, int index, int count, int flags, byte[] data,
                           int offset, int length) throws IOException {
        ByteBuffer packet = ByteBuffer.allocate(HEADER_SIZE + length);
        packet.putInt(MAGIC).putInt(frameId).putShort((short) index).putShort((short) count)
                .putShort((short) length).putShort((short) flags).put(data, offset, length);
        socket.send(new DatagramPacket(packet.array(), packet.position()));
    }

    private void receive() {
        byte[] buffer = new byte[PACKET_BUFFER_SIZE + 1];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        Map<Integer, FrameAssembly> frames = new LinkedHashMap<>();
        int latest = 0;
        while (!socket.isClosed()) {
            packet.setLength(buffer.length);
            try {
                socket.receive(packet);
            } catch (IOException error) {
                continue;
            }
            if (packet.getLength() < HEADER_SIZE || packet.getLength() > PACKET_BUFFER_SIZE) continue;
            ByteBuffer chunk = ByteBuffer.wrap(buffer, 0, packet.getLength());
            if (chunk.getInt() != MAGIC) continue;
            int frameId = chunk.getInt();
            int index = Short.toUnsignedInt(chunk.getShort());
            int count = Short.toUnsignedInt(chunk.getShort());
            int length = Short.toUnsignedInt(chunk.getShort());
            int flags = Short.toUnsignedInt(chunk.getShort());
            if (frameId <= latest || count < 1 || count > MAX_CHUNKS || index >= count
                    || length != chunk.remaining() || flags > 2) continue;

            if (flags == 2) {
                if (index != 0 || count != 1 || length != 0) continue;
                latest = frameId;
                frames.clear();
                remoteFrameListener.accept(null);
                continue;
            }
            if (length < 1 || (index < count - 1 && length != CHUNK_PAYLOAD_SIZE)) continue;
            if (!frames.containsKey(frameId) && frames.size() == MAX_PENDING_FRAMES) {
                frames.remove(frames.keySet().iterator().next());
            }
            FrameAssembly frame = frames.computeIfAbsent(frameId, ignored -> new FrameAssembly(count, flags));
            if (frame.chunks.length != count || frame.flags != flags) continue;
            if (!frame.addChunk(index, chunk)) continue;
            frames.remove(frameId);
            BufferedImage image = decode(frame.assemble());
            if (image != null) {
                frames.keySet().removeIf(id -> id <= frameId);
                latest = frameId;
                remoteFrameListener.accept(image);
            }
        }
    }

    private static BufferedImage decode(byte[] jpeg) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
        if (!readers.hasNext()) return null;
        ImageReader reader = readers.next();
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(jpeg))) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) != TARGET_WIDTH || reader.getHeight(0) != TARGET_HEIGHT) return null;
            return reader.read(0);
        } catch (IOException | RuntimeException error) {
            return null;
        } finally {
            reader.dispose();
        }
    }

    public synchronized void stop() {
        socket.close();
        if (captureThread != null) captureThread.interrupt();
    }

    @Override
    public void close() {
        stop();
    }

    private static final class FrameAssembly {
        private final byte[][] chunks;
        private final int flags;
        private int receivedChunks;
        private int size;

        FrameAssembly(int count, int flags) {
            chunks = new byte[count][];
            this.flags = flags;
        }

        boolean addChunk(int index, ByteBuffer payload) {
            if (chunks[index] != null) return false;
            byte[] data = new byte[payload.remaining()];
            payload.get(data);
            chunks[index] = data;
            size += data.length;
            return ++receivedChunks == chunks.length;
        }

        byte[] assemble() {
            ByteBuffer frame = ByteBuffer.allocate(size);
            for (byte[] chunk : chunks) frame.put(chunk);
            return frame.array();
        }
    }
}
