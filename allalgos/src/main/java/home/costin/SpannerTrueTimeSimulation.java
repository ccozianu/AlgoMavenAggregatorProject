package home.costin;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 1. REGIONS & LATENCY MATRIX
 * Simulates geographic locations and their speed-of-light fiber round-trip times (RTT).
 */
enum Region {
    US_EAST, US_WEST, EU_WEST, ASIA_EAST;

    private static final Map<Region, Map<Region, Duration>> LATENCY_MATRIX = new EnumMap<>(Region.class);

    static {
        // Initialize symmetric network latencies (RTT / 2 for one-way delay)
        setLatency(US_EAST, US_WEST, Duration.ofMillis(40));
        setLatency(US_EAST, EU_WEST, Duration.ofMillis(70));
        setLatency(US_EAST, ASIA_EAST, Duration.ofMillis(200));
        setLatency(US_WEST, EU_WEST, Duration.ofMillis(140));
        setLatency(US_WEST, ASIA_EAST, Duration.ofMillis(110));
        setLatency(EU_WEST, ASIA_EAST, Duration.ofMillis(240));
    }

    private static void setLatency(Region r1, Region r2, Duration rtt) {
        LATENCY_MATRIX.computeIfAbsent(r1, k -> new EnumMap<>(Region.class)).put(r2, rtt);
        LATENCY_MATRIX.computeIfAbsent(r2, k -> new EnumMap<>(Region.class)).put(r1, rtt);
    }

    public Duration getOneWayDelayTo(Region destination) {
        if (this == destination) return Duration.ofMillis(2); // Local data center network hop
        return LATENCY_MATRIX.get(this).get(destination).dividedBy(2);
    }
}

/**
 * 2. TRUETIME RECORD
 * The data structure returned by the TrueTime API, matching Google's [earliest, latest] window.
 */
record TrueTimeWindow(Instant earliest, Instant latest) {
    public boolean hasPassed(Instant timestamp) {
        return Instant.now().isAfter(timestamp);
    }

    @Override
    public String toString() {
        return String.format("[%s <=> %s] (Window: %dms)", earliest, latest, Duration.between(earliest, latest).toMillis());
    }
}

/**
 * 3. MOCK TRUETIME SERVICE
 * Every physical node owns an instance of this. It simulates an atomic clock with a specific
 * maximum error margin (epsilon) and a hard-coded drift to simulate realistic imperfections.
 */
class TrueTimeService {
    private final Duration epsilon;
    private final Duration clockDrift; // Constant drift for this specific node

    public TrueTimeService(Duration epsilon, Duration clockDrift) {
        this.epsilon = epsilon;
        this.clockDrift = clockDrift;
    }

    /**
     * Simulates Google's TT.now()
     */
    public TrueTimeWindow now() {
        // Apply the systematic local node drift to the absolute global timeline
        Instant localTrueTime = Instant.now().plus(clockDrift);

        // Construct the uncertainty window [local - epsilon, local + epsilon]
        Instant earliest = localTrueTime.minus(epsilon);
        Instant latest = localTrueTime.plus(epsilon);

        return new TrueTimeWindow(earliest, latest);
    }

    /**
     * The TrueTime Commit Wait rule.
     * Forces the calling thread to sleep until the system is absolutely sure
     * that real-world time has passed the chosen commit timestamp.
     */
    public void commitWait(Instant commitTimestamp) {
        while (true) {
            TrueTimeWindow currentWindow = now();
            // If the absolute earliest possible real time is after our commit timestamp,
            // the uncertainty window has safely cleared the timestamp.
            if (currentWindow.earliest().isAfter(commitTimestamp)) {
                return;
            }
            try {
                // Sleep briefly before checking the atomic clock again
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Commit wait interrupted", e);
            }
        }
    }
}

/**
 * 4. NETWORK LINK EMULATOR
 * Simulates executing code across a distance using Java 21 Virtual Threads.
 */
class NetworkLink {
    /**
     * Sends a payload from a source region to a destination region, pausing the execution
     * thread to perfectly mimic physical speed-of-light network transit delay.
     */
    public static <T> T send(Region from, Region to, java.util.function.Supplier<T> remoteAction) {
        Duration delay = from.getOneWayDelayTo(to);
        try {
            // Virtual threads make this blocking sleep incredibly cheap
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Network transmission interrupted", e);
        }
        return remoteAction.get();
    }
}

/**
 * 5. INFRASTRUCTURE VERIFICATION RUNNER
 */
public class Main {
    public static void main(String[] args) throws InterruptedException {
        System.out.println("=== Starting AntiGravity Spanner Simulation: Infrastructure Layer ===\n");

        // 1. Demonstrate Network Latency Matrix
        System.out.println("--- 1. Testing Speed-of-Light Network Latency ---");
        System.out.println("US_EAST to US_WEST one-way: " + Region.US_EAST.getOneWayDelayTo(Region.US_WEST).toMillis() + "ms");
        System.out.println("US_EAST to ASIA_EAST one-way: " + Region.US_EAST.getOneWayDelayTo(Region.ASIA_EAST).toMillis() + "ms\n");

        // 2. Demonstrate TrueTime Uncertainty Windows
        System.out.println("--- 2. Testing TrueTime Windows ---");
        // Perfectly tuned atomic clock (low epsilon, zero drift)
        TrueTimeService perfectClock = new TrueTimeService(Duration.ofMillis(4), Duration.ZERO);
        // Drifting atomic clock (higher epsilon, drifted 15ms into the future)
        TrueTimeService driftedClock = new TrueTimeService(Duration.ofMillis(7), Duration.ofMillis(15));

        System.out.println("Perfect Clock Window: " + perfectClock.now());
        System.out.println("Drifting Clock Window: " + driftedClock.now() + "\n");

        // 3. Demonstrate TrueTime Commit Wait Protocol
        System.out.println("--- 3. Executing TrueTime Commit Wait Protocol ---");
        TrueTimeService nodeClock = new TrueTimeService(Duration.ofMillis(5), Duration.ZERO);

        TrueTimeWindow txWindow = nodeClock.now();
        Instant chosenCommitTimestamp = txWindow.latest(); // Spanner picks the absolute latest end of window

        System.out.println("Transaction initiated. Chosen Commit Timestamp: " + chosenCommitTimestamp);
        System.out.println("Executing Commit Wait (forcing thread to pause until uncertainty clears)...");

        long startTime = System.currentTimeMillis();
        nodeClock.commitWait(chosenCommitTimestamp);
        long duration = System.currentTimeMillis() - startTime;

        System.out.println("Commit Wait finished! Held thread for: " + duration + "ms");
        System.out.println("Data is now safely historical and strictly serializable globally.");
    }
}