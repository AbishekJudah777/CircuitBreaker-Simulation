import io.github.resilience4j.circuitbreaker.*;

import java.time.Duration;
import java.util.*;
import java.util.function.IntSupplier;

public class LinearDistribution {

    // Chain: S0 -> S1 -> S2 -> S3 -> S4 -> S5
    static final String[] HOPS = {"S0->S1", "S1->S2", "S2->S3", "S3->S4", "S4->S5"};

    static final int REQUESTS_PER_DISTRIBUTION = 10;

    // Sojourn deadline per request (end-to-end deadline)
    static final long REQUEST_DEADLINE_MS = 1000;

    static final Random rnd = new Random();

    // Baseline failure propensity per hop (actual per-call probability randomized around this)
    static final Map<String, Double> BASE_FAIL_PROB = new LinkedHashMap<>() {{
        put("S0->S1", 0.05);
        put("S1->S2", 0.05);
        put("S2->S3", 0.05);
        put("S3->S4", 0.05);
        put("S4->S5", 0.05);
    }};

    public static void main(String[] args) {

        // Circuit Breaker config
        CircuitBreakerConfig cbCfg = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(2))
                .permittedNumberOfCallsInHalfOpenState(2)
                .recordException(ex -> true)
                .build();

        List<Experiment> experiments = List.of(
                new Experiment("Uniform", samplerUniformMs(40, 250)),
                new Experiment("Poisson", samplerPoissonMs(120)),
                new Experiment("Exponential", samplerExponentialMs(120.0)),
                new Experiment("Normal", samplerNormalMs(140.0, 60.0)),
                new Experiment("HyperExponential", samplerHyperExponentialMs(0.80, 60.0, 400.0)),
                new Experiment("ParetoType1", samplerParetoTypeIMs(40.0, 2.2)),
                new Experiment("ParetoType2", samplerParetoTypeIIMs(60.0, 1.8))
        );

        for (Experiment exp : experiments) {
            runExperiment(exp, cbCfg);
        }

        System.out.println("\nAll distributions finished.");
    }

    private static void runExperiment(Experiment exp, CircuitBreakerConfig cbCfg) {

        System.out.println("\n====================================================");
        System.out.println("Distribution: " + exp.name);
        System.out.println("Chain: S0 -> S1 -> S2 -> S3 -> S4 -> S5");
        System.out.println("Requests: " + REQUESTS_PER_DISTRIBUTION);
        System.out.println("Sojourn deadline per request: " + REQUEST_DEADLINE_MS + "ms");
        System.out.println("Inter-arrival delay: sampled per request (ms) using " + exp.name);
        System.out.println("====================================================");

        CircuitBreakerRegistry reg = CircuitBreakerRegistry.of(cbCfg);

        Map<String, CircuitBreaker> cbs = new LinkedHashMap<>();
        for (String hop : HOPS) {
            String cbName = "CB_" + hop.replace("->", "_to_"); // CB_S0_to_S1 etc.
            CircuitBreaker cb = reg.circuitBreaker(cbName);
            attachCbEvents(cb);
            cbs.put(hop, cb);
        }

        // Stats per hop for this distribution run
        Map<String, Stats> stats = new LinkedHashMap<>();
        for (String hop : HOPS) stats.put(hop, new Stats());

        for (int req = 1; req <= REQUESTS_PER_DISTRIBUTION; req++) {

            int delayMs = exp.delaySampler.getAsInt();
            if (delayMs < 0) delayMs = 0;

            System.out.println("\n------------------------------");
            System.out.println("Request #" + req + " (sleepBefore=" + delayMs + "ms)");
            printCbStates(cbs);

            sleep(delayMs);

            // Start sojourn timer at S0 (request entry)
            long startNs = System.nanoTime();
            long deadlineNs = startNs + Duration.ofMillis(REQUEST_DEADLINE_MS).toNanos();

            boolean completed = true;
            int finalStatus = 200;

            for (String hop : HOPS) {

                long nowNs = System.nanoTime();
                long remainingMs = (deadlineNs - nowNs) / 1_000_000;

                // If already out of time before attempting this hop -> 504
                if (remainingMs <= 0) {
                    Stats s = stats.get(hop);
                    s.calls++;
                    s.fail++;
                    completed = false;
                    finalStatus = 504;
                    System.out.println("  STOP " + hop + " => DEADLINE EXCEEDED BEFORE HOP => HTTP 504");
                    break;
                }

                HttpResult hopRes = stepWithDeadline(req, hop, cbs.get(hop), stats.get(hop), remainingMs);

                if (!hopRes.isOk()) {
                    completed = false;
                    finalStatus = hopRes.statusCode;
                    break;
                }
            }

            long totalSojournMs = (System.nanoTime() - startNs) / 1_000_000;

            if (completed) {
                System.out.println("Result: COMPLETED (S0 reached S5) => HTTP 200 | sojourn=" + totalSojournMs + "ms");
            } else {
                System.out.println("Result: STOPPED => HTTP " + finalStatus + " | sojourn=" + totalSojournMs + "ms");
            }
        }

        printSummary(exp.name, stats);
    }

    /**
     * One hop with a remaining-time budget (deadline).
     * Records hop duration into stats.totalTimeMs and prints per-hop time in logs.
     */
    private static HttpResult stepWithDeadline(int req, String hop,
                                               CircuitBreaker cb,
                                               Stats s,
                                               long remainingMs) {

        s.calls++;
        long startNs = System.nanoTime();

        System.out.println("  TRY " + hop + " using " + cb.getName()
                + " (state=" + cb.getState() + ", remainingBudget=" + remainingMs + "ms)");

        try {
            Runnable decorated = CircuitBreaker.decorateRunnable(cb,
                    () -> simulateHttpHopWithTimeBudget(hop, remainingMs));

            decorated.run();

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            s.totalTimeMs += durationMs;

            s.success++;
            System.out.println("  OK  " + hop + " => HTTP 200 (took " + durationMs + "ms)");
            return new HttpResult(200, "OK");

        } catch (CallNotPermittedException e) {

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            s.totalTimeMs += durationMs;

            s.fail++;
            System.out.println("  STOP " + hop + " => CB OPEN => HTTP 503 (took " + durationMs + "ms)");
            return new HttpResult(503, "Service Unavailable (CB OPEN)");

        } catch (DeadlineExceededException e) {

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            s.totalTimeMs += durationMs;

            s.fail++;
            System.out.println("  STOP " + hop + " => DEADLINE EXCEEDED => HTTP 504 (took " + durationMs + "ms)");
            return new HttpResult(504, "Gateway Timeout (deadline exceeded)");

        } catch (HttpStatusException e) {

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            s.totalTimeMs += durationMs;

            s.fail++;
            System.out.println("  STOP " + hop + " => HTTP " + e.statusCode + " (" + e.getMessage() + ") (took " + durationMs + "ms)");
            return new HttpResult(e.statusCode, e.getMessage());

        } catch (Exception e) {

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            s.totalTimeMs += durationMs;

            s.fail++;
            System.out.println("  STOP " + hop + " => HTTP 500 (unexpected) (took " + durationMs + "ms)");
            return new HttpResult(500, "Internal Server Error");
        }
    }

    // ----------------- Hop simulation with time budget -----------------

    /**
     * Simulates hop work that might consume time. If it would exceed remainingMs,
     * throw DeadlineExceededException (mapped to HTTP 504).
     */
    private static void simulateHttpHopWithTimeBudget(String hop, long remainingMs) {

        // Simulated latency for the hop (ms) - random
        int hopLatencyMs = 20 + rnd.nextInt(120); // 20..139ms

        // Occasionally add extra slow tail (makes deadline misses visible)
        if (rnd.nextDouble() < 0.08) {
            hopLatencyMs += 700 + rnd.nextInt(600); // add 700..1299ms
        }

        // If hop latency exceeds remaining budget => deadline exceeded
        if (hopLatencyMs > remainingMs) {
            sleep(Math.max(0, remainingMs));
            throw new DeadlineExceededException();
        }

        // Consume hop time
        sleep(hopLatencyMs);

        // Random per-call failure probability (not fixed)
        double base = BASE_FAIL_PROB.getOrDefault(hop, 0.05);
        double factor = 0.3 + rnd.nextDouble() * (2.2 - 0.3);
        double pFail = clamp(base * factor, 0.0, 0.95);

        if (rnd.nextDouble() >= pFail) {
            return; // success => HTTP 200
        }

        // Choose realistic HTTP failure status
        int roll = rnd.nextInt(100);
        if (roll < 45) throw new HttpStatusException(503, "Service Unavailable");
        if (roll < 75) throw new HttpStatusException(504, "Gateway Timeout");
        if (roll < 90) throw new HttpStatusException(502, "Bad Gateway");
        throw new HttpStatusException(500, "Internal Server Error");
    }

    // ----------------- Distributions (inter-arrival delay in ms) -----------------

    private static IntSupplier samplerUniformMs(int minMs, int maxMs) {
        return () -> minMs + rnd.nextInt(Math.max(1, (maxMs - minMs + 1)));
    }

    private static IntSupplier samplerPoissonMs(double lambda) {
        return () -> poisson(lambda);
    }

    private static IntSupplier samplerExponentialMs(double meanMs) {
        return () -> (int) Math.round(exponential(meanMs));
    }

    private static IntSupplier samplerNormalMs(double meanMs, double stdMs) {
        return () -> {
            double x = meanMs + stdMs * rnd.nextGaussian();
            if (x < 0) x = 0;
            return (int) Math.round(x);
        };
    }

    private static IntSupplier samplerHyperExponentialMs(double p, double mean1, double mean2) {
        return () -> {
            double mean = (rnd.nextDouble() < p) ? mean1 : mean2;
            return (int) Math.round(exponential(mean));
        };
    }

    // Pareto Type I: X = xm / U^(1/alpha), X >= xm
    private static IntSupplier samplerParetoTypeIMs(double xm, double alpha) {
        return () -> {
            double u = safeU();
            double x = xm / Math.pow(u, 1.0 / alpha);
            return (int) Math.round(x);
        };
    }

    // Pareto Type II (Lomax): X = scale * (U^(-1/alpha) - 1), X >= 0
    private static IntSupplier samplerParetoTypeIIMs(double scale, double alpha) {
        return () -> {
            double u = safeU();
            double x = scale * (Math.pow(u, -1.0 / alpha) - 1.0);
            return (int) Math.round(x);
        };
    }

    // ----------------- Math helpers -----------------

    private static double exponential(double mean) {
        double u = safeU();
        return -mean * Math.log(u);
    }

    // Knuth algorithm
    private static int poisson(double lambda) {
        double L = Math.exp(-lambda);
        int k = 0;
        double p = 1.0;
        do {
            k++;
            p *= rnd.nextDouble();
        } while (p > L);
        return k - 1;
    }

    private static double safeU() {
        double u;
        do { u = rnd.nextDouble(); } while (u == 0.0);
        return u;
    }

    private static double clamp(double x, double lo, double hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    // ----------------- Logging & summary -----------------

    private static void attachCbEvents(CircuitBreaker cb) {
        cb.getEventPublisher()
                .onStateTransition(ev -> System.out.println(
                        "  [CB EVENT] " + ev.getCircuitBreakerName() + ": " +
                                ev.getStateTransition().getFromState() + " -> " +
                                ev.getStateTransition().getToState()
                ));
    }

    private static void printCbStates(Map<String, CircuitBreaker> cbs) {
        StringBuilder sb = new StringBuilder("  CB states: ");
        for (String hop : HOPS) {
            sb.append(hop).append("=").append(cbs.get(hop).getState()).append("  ");
        }
        System.out.println(sb);
    }

    private static void printSummary(String distName, Map<String, Stats> stats) {
        System.out.println("\n================ SUMMARY: " + distName + " ================");
        System.out.format("+--------+--------+---------+------+------------+%n");
        System.out.format("| Hop    | Calls  | Success | Fail | AvgTime(ms)|%n");
        System.out.format("+--------+--------+---------+------+------------+%n");

        for (String hop : HOPS) {
            Stats s = stats.get(hop);
            double avg = (s.calls == 0) ? 0.0 : (double) s.totalTimeMs / s.calls;
            System.out.format("| %-6s | %6d | %7d | %4d | %10.2f |%n",
                    hop, s.calls, s.success, s.fail, avg);
        }

        System.out.format("+--------+--------+---------+------+------------+%n");
    }

    // ----------------- Small types -----------------

    static class Stats {
        long calls = 0;
        long success = 0;
        long fail = 0;
        long totalTimeMs = 0; // NEW: total hop time across calls
    }

    static class Experiment {
        final String name;
        final IntSupplier delaySampler;
        Experiment(String name, IntSupplier delaySampler) {
            this.name = name;
            this.delaySampler = delaySampler;
        }
    }

    static class HttpResult {
        final int statusCode;
        final String message;
        HttpResult(int statusCode, String message) {
            this.statusCode = statusCode;
            this.message = message;
        }
        boolean isOk() { return statusCode >= 200 && statusCode < 300; }
    }

    static class HttpStatusException extends RuntimeException {
        final int statusCode;
        HttpStatusException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    static class DeadlineExceededException extends RuntimeException { }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}

