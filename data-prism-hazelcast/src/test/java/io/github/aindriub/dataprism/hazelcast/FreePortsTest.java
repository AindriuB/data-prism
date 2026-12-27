package io.github.aindriub.dataprism.hazelcast;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The port choice, which opens no socket, and the claim beside another process that holds ports. */
class FreePortsTest {

    private static final int LOW = 20000;
    private static final int RANGE = 12000;
    /** Away from the ranges the shared claims hand out. */
    private static final int HELD_LOW = 2000;

    @Test
    void withEveryPortClaimedButOneRunTheRunIsReturned() {
        Set<Integer> claimed = new HashSet<>();
        for (int port = LOW; port < LOW + RANGE; port++) {
            claimed.add(port);
        }
        for (int port = 27000; port < 27003; port++) {
            claimed.remove(port);
        }

        assertThat(FreePorts.pick(claimed, LOW, RANGE, 3, new Random(1))).isEqualTo(27000);
    }

    @Test
    void withNoRunLeftThePickerSaysNoUnclaimedRunIsLeftInThisJvm() {
        Set<Integer> claimed = new HashSet<>();
        for (int port = LOW; port < LOW + RANGE; port += 2) {
            claimed.add(port);
        }

        assertThatThrownBy(() -> FreePorts.pick(claimed, LOW, RANGE, 3, new Random(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no unclaimed run of 3 ports left in this JVM");
    }

    @Test
    void aThousandClaimedPortsNeverFailAPickOfFivePorts() {
        Set<Integer> claimed = claimedAtRandom(new Random(7), 1000);
        Random random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            int base = FreePorts.pick(claimed, LOW, RANGE, 5, random);
            for (int port = base; port < base + 5; port++) {
                assertThat(claimed).doesNotContain(port);
            }
            assertThat(base).isBetween(LOW, LOW + RANGE - 5);
        }
    }

    /** The logic this replaces fails the same picks: a random base, redrawn at most three times. */
    @Test
    void theRandomBaseWithThreeDrawsFailsTheSamePicks() {
        Set<Integer> claimed = claimedAtRandom(new Random(7), 1000);
        Random random = new Random(42);
        int failures = 0;
        for (int i = 0; i < 10_000; i++) {
            boolean found = false;
            for (int attempt = 0; attempt < 3 && !found; attempt++) {
                int base = LOW + random.nextInt(RANGE);
                found = true;
                for (int port = base; port < base + 5; port++) {
                    found &= !claimed.contains(port);
                }
            }
            if (!found) {
                failures++;
            }
        }
        assertThat(failures).isGreaterThanOrEqualTo(1);
    }

    @Test
    @Timeout(120)
    void aQuarterOfTheRangeHeldByAnotherProcessFailsNoClaimOfTwo(@TempDir Path directory) throws Exception {
        Set<Integer> held = new HashSet<>();
        for (int port : claimedAtRandom(new Random(3), RANGE / 4)) {
            held.add(port - LOW + HELD_LOW);
        }
        Process holder = hold(directory, held);
        try (var claims = new FreePorts.Claims(directory, HELD_LOW, RANGE)) {
            for (int i = 0; i < 1000; i++) {
                int base = claims.consecutive(2);
                assertThat(held).doesNotContain(base, base + 1);
            }
        } finally {
            release(holder);
        }
    }

    @Test
    @Timeout(120)
    void aRangeHeldWholeByAnotherProcessFailsWithTheAttemptsNamed(@TempDir Path directory) throws Exception {
        Set<Integer> held = new HashSet<>();
        for (int port = HELD_LOW; port < HELD_LOW + 8; port++) {
            held.add(port);
        }
        Process holder = hold(directory, held);
        try (var claims = new FreePorts.Claims(directory, HELD_LOW, 8)) {
            assertThatThrownBy(() -> claims.consecutive(2))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageMatching("no free loopback ports after \\d+ attempts");
        } finally {
            release(holder);
        }
    }

    /** Starts a second JVM that locks the claim files of {@code ports}, and returns once it holds them all. */
    private static Process hold(Path directory, Set<Integer> ports) throws IOException, URISyntaxException {
        Path classes = Path.of(FreePortsTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Process holder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx64m", "-cp", classes.toString(), Holder.class.getName(), directory.toString())
                .redirectError(directory.resolve("holder.err").toFile())
                .start();
        PrintStream input = new PrintStream(holder.getOutputStream(), false, StandardCharsets.UTF_8);
        ports.forEach(input::println);
        input.println();
        input.flush();
        var output = new BufferedReader(new InputStreamReader(holder.getInputStream(), StandardCharsets.UTF_8));
        assertThat(output.readLine()).as("the holder has its locks").isEqualTo("held");
        return holder;
    }

    private static void release(Process holder) throws IOException, InterruptedException {
        holder.getOutputStream().close();
        if (!holder.waitFor(30, TimeUnit.SECONDS)) {
            holder.destroyForcibly();
        }
    }

    /** The second process: locks the ports named on standard input until that input closes. */
    static final class Holder {

        public static void main(String[] args) throws IOException {
            var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            List<FileChannel> channels = new ArrayList<>();
            for (String port = input.readLine(); port != null && !port.isEmpty(); port = input.readLine()) {
                FileChannel channel = FileChannel.open(Path.of(args[0], "port-" + port),
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                channel.lock();
                channels.add(channel);
            }
            System.out.println("held");
            System.out.flush();
            input.readLine();
        }
    }

    private static Set<Integer> claimedAtRandom(Random random, int count) {
        Set<Integer> claimed = new HashSet<>();
        while (claimed.size() < count) {
            claimed.add(LOW + random.nextInt(RANGE));
        }
        return claimed;
    }
}
