package io.github.aindriub.dataprism.loadtest;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Counts the harness server's "Resolving class ... is not allowed" lines while the run goes: the log rolls and
 * discards its old files, so reading it at the end would miss lines. The open handle follows a file the roll
 * renames. If a rolled file appears that was never open, or the log cannot be read, the count is unknown.
 */
final class ServerLogCounter implements AutoCloseable {

    static final Pattern LINE = Pattern.compile("Resolving class .* is not allowed");

    private final Path log;
    private final Path console;
    private final Set<String> rolled = new HashSet<>();
    private final Tail logTail = new Tail();
    private final Tail consoleTail = new Tail();
    private Thread thread;
    private int count;
    private int rolls;
    private boolean lost;

    ServerLogCounter(Path log, Path console) {
        this.log = log;
        this.console = console;
    }

    /** Polls on a thread of its own until {@link #close}. */
    ServerLogCounter start(Duration interval) {
        thread = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    poll();
                    Thread.sleep(Math.max(1, interval.toMillis()));
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }, "server-log-counter");
        thread.setDaemon(true);
        thread.start();
        return this;
    }

    synchronized void poll() {
        try {
            if (logTail.file != null && !logTail.isStill(log)) {
                logTail.drain();
                logTail.reopen();
                rolls++;
            }
            if (logTail.open(log)) {
                logTail.drain();
            }
            if (consoleTail.open(console)) {
                consoleTail.drain();
            }
            try (Stream<Path> siblings = Files.list(log.toAbsolutePath().getParent())) {
                siblings.map(path -> path.getFileName().toString())
                        .filter(name -> name.startsWith(log.getFileName() + ".") && name.endsWith(".gz"))
                        .forEach(rolled::add);
            }
            lost |= rolled.size() > rolls;
        } catch (IOException | RuntimeException unreadable) {
            lost = true;
        }
    }

    /** The count over everything the server has written so far, or null when it is not all of it. */
    synchronized Integer finish() {
        poll();
        return lost || !logTail.read ? null : count + logTail.partial() + consoleTail.partial();
    }

    @Override
    public synchronized void close() {
        if (thread != null) {
            thread.interrupt();
        }
        logTail.reopen();
        consoleTail.reopen();
    }

    /** One file read from where it was left, a line at a time. */
    private final class Tail {
        private RandomAccessFile file;
        private Object fileKey;
        private boolean read;
        private final StringBuilder line = new StringBuilder();

        boolean open(Path path) throws IOException {
            if (file == null && Files.exists(path)) {
                file = new RandomAccessFile(path.toFile(), "r");
                fileKey = Files.readAttributes(path, BasicFileAttributes.class).fileKey();
            }
            return file != null;
        }

        boolean isStill(Path path) throws IOException {
            return Files.exists(path)
                    && java.util.Objects.equals(fileKey,
                            Files.readAttributes(path, BasicFileAttributes.class).fileKey())
                    && Files.size(path) >= file.getFilePointer();
        }

        void drain() throws IOException {
            byte[] buffer = new byte[64 * 1024];
            int length;
            while ((length = file.read(buffer)) > 0) {
                read = true;
                // One char per byte: the text searched for is ASCII.
                for (char c : new String(buffer, 0, length, StandardCharsets.ISO_8859_1).toCharArray()) {
                    if (c == '\n') {
                        count += partial();
                        line.setLength(0);
                    } else {
                        line.append(c);
                    }
                }
            }
        }

        int partial() {
            return LINE.matcher(line).find() ? 1 : 0;
        }

        void reopen() {
            if (file != null) {
                try {
                    file.close();
                } catch (IOException ignored) {
                    // Read to its end already.
                }
                file = null;
                line.setLength(0);
            }
        }
    }
}
