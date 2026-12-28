package io.github.jack4b.leelboxpilot.helper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Wirtualna mysz przez /dev/uhid. System widzi ją jak prawdziwą mysz USB, więc sam rysuje kursor,
 * czego wstrzykiwane zdarzenia nie potrafią. Powstaje przy pierwszym ruchu, znika z końcem sesji.
 */
final class Mouse {
    private static final File DEVICE = new File("/dev/uhid");
    private static final int UHID_CREATE2 = 11;
    private static final int UHID_INPUT2 = 12;
    private static final short BUS_VIRTUAL = 0x06;

    /** Trzy przyciski, ruch względny X/Y i kółko, po bajcie. */
    private static final int[] DESCRIPTOR = {
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0,
    };

    private FileOutputStream device;

    boolean isSupported() {
        return DEVICE.exists() && DEVICE.canWrite();
    }

    synchronized void report(int buttons, int dx, int dy, int wheel) throws IOException {
        if (device == null) {
            open();
        }
        // Duży ruch dzielimy, bo jedno zgłoszenie mieści od -127 do 127.
        do {
            int stepX = clamp(dx);
            int stepY = clamp(dy);
            dx -= stepX;
            dy -= stepY;
            device.write(ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(UHID_INPUT2).putShort((short) 4)
                    .put((byte) buttons).put((byte) stepX).put((byte) stepY).put((byte) clamp(wheel)).array());
            wheel = 0;
        } while (dx != 0 || dy != 0);
    }

    private void open() throws IOException {
        device = new FileOutputStream(DEVICE);
        ByteBuffer event = ByteBuffer.allocate(4 + 128 + 64 + 64 + 2 + 2 + 16 + DESCRIPTOR.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        event.putInt(UHID_CREATE2);
        event.put("Leelbox Pilot".getBytes(StandardCharsets.US_ASCII));
        event.position(4 + 128 + 64 + 64);
        event.putShort((short) DESCRIPTOR.length).putShort(BUS_VIRTUAL).putInt(0).putInt(0).putInt(1).putInt(0);
        for (int value : DESCRIPTOR) {
            event.put((byte) value);
        }
        device.write(event.array());
    }

    synchronized void close() {
        if (device != null) {
            try {
                // Zamknięcie deskryptora usuwa urządzenie.
                device.close();
            } catch (IOException e) {
                // Proces i tak się kończy.
            }
            device = null;
        }
    }

    private static int clamp(int value) {
        return Math.max(-127, Math.min(127, value));
    }
}
