package com.p2p.client.network.social;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

final class VideoCallStreamerTest {
    private static final int CHUNK_SIZE = 1100;
    private static final int HEADER_SIZE = 16;
    private static final int MAGIC = 0x56494445;

    @Test
    void playsValidVideoAfterShortMalformedAndForeignDatagrams() throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (DatagramSocket peer = new DatagramSocket(0, loopback);
             DatagramSocket other = new DatagramSocket(0, loopback);
             VideoCallStreamer receiver = new VideoCallStreamer("Loopback")) {
            CompletableFuture<BufferedImage> image = new CompletableFuture<>();
            CountDownLatch cameraOff = new CountDownLatch(1);
            receiver.setVideoEnabled(false);
            receiver.onRemoteFrame(frame -> {
                if (frame == null) cameraOff.countDown();
                else image.complete(frame);
            });
            receiver.start(loopback, peer.getLocalPort());
            int port = receiver.getLocalPort();

            send(peer, loopback, port, 1, 0, 1, 2, new byte[0], 0, 0);
            assertTrue(cameraOff.await(5, TimeUnit.SECONDS), "Peer's camera-off signal should be accepted");

            send(other, loopback, port, 1000, 0, 1, 2, new byte[0], 0, 0);
            send(peer, loopback, port, 1001, 0, 65_535, 0, new byte[1], 0, 1);
            send(peer, loopback, port, 1002, 0, 1, 2, new byte[1], 0, 1);

            BufferedImage generated = new BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(generated, "jpeg", jpeg));
            byte[] data = jpeg.toByteArray();
            int count = (data.length + CHUNK_SIZE - 1) / CHUNK_SIZE;
            assertTrue(count > 1, "Fixture should cover reassembly and datagram length reset");
            for (int index = count - 1; index >= 0; index--) {
                int position = index * CHUNK_SIZE;
                int length = Math.min(data.length - position, CHUNK_SIZE);
                send(peer, loopback, port, 2, index, count, 0, data, position, length);
            }

            BufferedImage decoded = image.get(5, TimeUnit.SECONDS);
            assertNotNull(decoded);
            assertEquals(320, decoded.getWidth());
            assertEquals(240, decoded.getHeight());
        }
    }

    private static void send(DatagramSocket socket, InetAddress address, int port, int frameId, int index,
                             int count, int flags, byte[] data, int offset, int length) throws IOException {
        ByteBuffer packet = ByteBuffer.allocate(HEADER_SIZE + length);
        packet.putInt(MAGIC).putInt(frameId).putShort((short) index).putShort((short) count)
                .putShort((short) length).putShort((short) flags).put(data, offset, length);
        socket.send(new DatagramPacket(packet.array(), packet.position(), address, port));
    }
}
