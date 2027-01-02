package io.github.jack4b.leelboxpilot.helper;

import android.os.Looper;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pomocnik uruchamiany przez app_process jako użytkownik „shell”.
 *
 * <p>Rozmawia wyłącznie przez stdin i stdout sesji ADB: nie otwiera portów i kończy się razem z nią.
 * Żądanie: int id, byte operacja, int długość, dane. Odpowiedź: int id, byte status, int długość, dane.
 * Żądanie o id 0 nie dostaje odpowiedzi.
 */
public final class Main {
    static final int VERSION = 1;

    private static final int PING = 1;
    private static final int KEY = 2;
    private static final int TEXT = 3;
    private static final int CLIPBOARD_GET = 4;
    private static final int CLIPBOARD_SET = 5;
    private static final int TOUCH = 6;
    private static final int MOUSE = 7;
    private static final int APPS = 8;
    private static final int ICON = 9;
    private static final int MEDIA = 10;
    private static final int MAX_REQUEST = 1024 * 1024;

    private final DataOutputStream output =
            new DataOutputStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out)));
    private final Input input = new Input();
    private final Clipboard clipboard = new Clipboard();
    private final TextTyper typer = new TextTyper(input, clipboard);
    private final Mouse mouse = new Mouse();
    private volatile Apps apps;
    private volatile Media media;

    private Main() {
    }

    public static void main(String[] args) {
        // Biblioteki systemowe czasem piszą na stdout, a to nasz kanał danych.
        System.setOut(System.err);
        Looper.prepareMainLooper();
        int code = 0;
        try {
            new Main().loop();
        } catch (EOFException e) {
            // Telefon zamknął sesję.
        } catch (Throwable e) {
            e.printStackTrace();
            code = 1;
        }
        // Wątki systemowe trzymałyby proces przy życiu.
        System.exit(code);
    }

    private void loop() throws IOException {
        DataInputStream in = new DataInputStream(new FileInputStream(FileDescriptor.in));
        // Ikony liczą się długo, a wpisywanie czeka na aplikację na TV. Osobne wątki sprawiają,
        // że klawisze pilota działają nawet wtedy, gdy ta aplikacja się zawiesi.
        ExecutorService background = Executors.newSingleThreadExecutor();
        ExecutorService typing = Executors.newSingleThreadExecutor();
        ExecutorService playback = Executors.newSingleThreadExecutor();
        try {
            while (true) {
                int id = in.readInt();
                int operation = in.readUnsignedByte();
                int length = in.readInt();
                if (length < 0 || length > MAX_REQUEST) {
                    throw new IOException("Nieprawidłowe żądanie");
                }
                byte[] data = new byte[length];
                in.readFully(data);
                if (operation == APPS || operation == ICON) {
                    prepareApps();
                    background.execute(() -> answer(id, operation, data));
                } else if (operation == MEDIA) {
                    prepareApps();
                    if (media == null) {
                        media = new Media(apps.context);
                    }
                    playback.execute(() -> answer(id, operation, data));
                } else if (operation == TEXT) {
                    typing.execute(() -> answer(id, operation, data));
                } else {
                    answer(id, operation, data);
                }
            }
        } finally {
            input.releaseAll();
            mouse.close();
        }
    }

    private void answer(int id, int operation, byte[] data) {
        byte status = 0;
        byte[] reply;
        try {
            reply = handle(operation, ByteBuffer.wrap(data));
        } catch (Throwable e) {
            status = 1;
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            reply = String.valueOf(cause).getBytes(StandardCharsets.UTF_8);
        }
        if (id == 0) {
            return;
        }
        synchronized (output) {
            try {
                output.writeInt(id);
                output.writeByte(status);
                output.writeInt(reply.length);
                output.write(reply);
                output.flush();
            } catch (IOException e) {
                System.exit(0);
            }
        }
    }

    private byte[] handle(int operation, ByteBuffer data) throws Exception {
        switch (operation) {
            case PING:
                return ByteBuffer.allocate(5).putInt(VERSION).put((byte) (mouse.isSupported() ? 1 : 0)).array();
            case KEY:
                input.key(data.get(), data.getInt(), data.getInt());
                return new byte[0];
            case TEXT:
                typer.type(data.getInt(), StandardCharsets.UTF_8.decode(data).toString());
                return new byte[0];
            case CLIPBOARD_GET:
                return clipboard.get().getBytes(StandardCharsets.UTF_8);
            case CLIPBOARD_SET:
                clipboard.set(StandardCharsets.UTF_8.decode(data).toString());
                return new byte[0];
            case TOUCH:
                input.touch(data.get(), data.getFloat(), data.getFloat());
                return new byte[0];
            case MOUSE:
                mouse.report(data.get(), data.getShort(), data.getShort(), data.get());
                return new byte[0];
            case APPS:
                return apps.list().getBytes(StandardCharsets.UTF_8);
            case MEDIA:
                return media.list().getBytes(StandardCharsets.UTF_8);
            case ICON:
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                apps.icon(StandardCharsets.UTF_8.decode(data).toString(), png);
                return png.toByteArray();
            default:
                throw new IllegalArgumentException("Nieznana operacja " + operation);
        }
    }

    /** Kontekst systemowy wymaga Loopera, więc powstaje na głównym wątku. */
    private void prepareApps() throws IOException {
        if (apps == null) {
            try {
                apps = new Apps();
            } catch (ReflectiveOperationException e) {
                throw new IOException("Brak dostępu do listy aplikacji", e);
            }
        }
    }
}
