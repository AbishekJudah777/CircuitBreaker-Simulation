import io.github.resilience4j.circuitbreaker.*;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

public class LinearCbRequestsDemo {

    static final int TOTAL_REQUESTS = 50;
    static final Random rnd = new Random();

    // Each hop has a range for failure probability (randomized per call)
    static final Map<String, ProbRange> FAIL_PROB_RANGE = new LinkedHashMap<>() {{
        put("S1->S2", new ProbRange(0.02, 0.18));
        put("S2->S3", new ProbRange(0.04, 0.22));
        put("S3->S4", new ProbRange(0.05, 0.28));
        put("S4->S5", new ProbRange(0.02, 0.16));
        put("S5 DONE", new ProbRange(0.00, 0.08));
    }};
//failure rate random
    //sojurn time
    //
    static final Map<String, HopStats> STATS = new LinkedHashMap<>() {{
        put("S1->S2", new HopStats());
        put("S2->S3", new HopStats());
        put("S3->S4", new HopStats());
        put("S4->S5", new HopStats());
        put("S5 DONE", new HopStats());
    }};

    public static void main(String[] args) {

        CircuitBreakerConfig cfg = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(2))
                .permittedNumberOfCallsInHalfOpenState(2)
                .recordException(ex -> true)
                .build();

        CircuitBreakerRegistry reg = CircuitBreakerRegistry.of(cfg);

        CircuitBreaker cb12 = reg.circuitBreaker("CB1_S1_to_S2");
        CircuitBreaker cb23 = reg.circuitBreaker("CB2_S2_to_S3");
        CircuitBreaker cb34 = reg.circuitBreaker("CB3_S3_to_S4");
        CircuitBreaker cb45 = reg.circuitBreaker("CB4_S4_to_S5");
        CircuitBreaker cb5  = reg.circuitBreaker("CB5_S5_done");

        attachEvents(cb12);
        attachEvents(cb23);
        attachEvents(cb34);
        attachEvents(cb45);
        attachEvents(cb5);

        for (int req = 1; req <= TOTAL_REQUESTS; req++) {
            System.out.println("\n==============================");
            System.out.println("REQUEST #" + req);
            System.out.println("CB states: " +
                    "CB1=" + cb12.getState() + " | " +
                    "CB2=" + cb23.getState() + " | " +
                    "CB3=" + cb34.getState() + " | " +
                    "CB4=" + cb45.getState() + " | " +
                    "CB5=" + cb5.getState());

            HttpResult res;

            res = step(req, "S1->S2", cb12); if (!res.isOk()) { endRequest(req, res); continue; }
            res = step(req, "S2->S3", cb23); if (!res.isOk()) { endRequest(req, res); continue; }
            res = step(req, "S3->S4", cb34); if (!res.isOk()) { endRequest(req, res); continue; }
            res = step(req, "S4->S5", cb45); if (!res.isOk()) { endRequest(req, res); continue; }
            res = step(req, "S5 DONE", cb5); if (!res.isOk()) { endRequest(req, res); continue; }

            System.out.println("[CLIENT] Request #" + req + " COMPLETED (finalStatus=200)");
            sleep(150);
        }

        printSummaryTable();
        System.out.println("\nDone.");
    }

    private static void endRequest(int req, HttpResult res) {
        System.out.println("[CLIENT] Request #" + req + " STOPPED (finalStatus=" + res.statusCode + ")");
        sleep(150);
    }

    private static HttpResult step(int req, String hop, CircuitBreaker cb) {
        HopStats stats = STATS.get(hop);
        stats.calls++;

        System.out.println("  [REQ " + req + "] TRY " + hop + " via " + cb.getName()
                + " (state=" + cb.getState() + ")");

        try {
            var decorated = CircuitBreaker.decorateSupplier(cb, () -> simulateHttpHop(hop));
            HttpResult ok = decorated.get();

            stats.success++;
            System.out.println("  [REQ " + req + "] OK  " + hop + " => HTTP " + ok.statusCode);
            return ok;

        } catch (CallNotPermittedException e) {
            // CB open => mapped to HTTP 503, counted as Fail only
            stats.fail++;
            System.out.println("  [REQ " + req + "] STOP " + hop + " => CB OPEN => HTTP 503");
            return new HttpResult(503, "Service Unavailable (CB OPEN)");

        } catch (HttpStatusException e) {
            stats.fail++;
            System.out.println("  [REQ " + req + "] STOP " + hop + " => HTTP " + e.statusCode + " (" + e.getMessage() + ")");
            return new HttpResult(e.statusCode, e.getMessage());

        } catch (Exception e) {
            stats.fail++;
            System.out.println("  [REQ " + req + "] STOP " + hop + " => HTTP 500 (unexpected: " + e.getClass().getSimpleName() + ")");
            return new HttpResult(500, "Internal Server Error");
        }
    }

    private static HttpResult simulateHttpHop(String hop) {
        sleep(25 + rnd.nextInt(25));

        ProbRange pr = FAIL_PROB_RANGE.getOrDefault(hop, new ProbRange(0.0, 0.0));
        double p = pr.min + rnd.nextDouble() * (pr.max - pr.min);

        boolean fail = rnd.nextDouble() < p;

        if (!fail) {
            return new HttpResult(200, "OK");
        }

        int roll = rnd.nextInt(100);
        if (roll < 45) {
            throw new HttpStatusException(503, "Service Unavailable (transient failure)");
        } else if (roll < 75) {
            throw new HttpStatusException(504, "Gateway Timeout (downstream timed out)");
        } else if (roll < 90) {
            throw new HttpStatusException(502, "Bad Gateway (invalid downstream response)");
        } else {
            throw new HttpStatusException(500, "Internal Server Error (simulated)");
        }
    }

    private static void attachEvents(CircuitBreaker cb) {
        cb.getEventPublisher()
                .onStateTransition(ev -> System.out.println(
                        "  [EVENT] " + ev.getCircuitBreakerName() + " " +
                                ev.getStateTransition().getFromState() + " -> " +
                                ev.getStateTransition().getToState()
                ))
                .onError(ev -> System.out.println(
                        "  [EVENT] " + cb.getName() + " recorded FAILURE (" +
                                ev.getThrowable().getMessage() + ")"
                ))
                .onSuccess(ev -> System.out.println(
                        "  [EVENT] " + cb.getName() + " recorded SUCCESS"
                ));
    }

    private static void printSummaryTable() {
        System.out.println("\n==============================");
        System.out.println("SUMMARY (per hop)");
        System.out.println("==============================");

        String fmt = "| %-8s | %7s | %8s | %7s |%n";
        System.out.format("+----------+---------+----------+---------+%n");
        System.out.format("| Hop      | Calls   | Success  | Fail    |%n");
        System.out.format("+----------+---------+----------+---------+%n");

        for (Map.Entry<String, HopStats> e : STATS.entrySet()) {
            String hop = e.getKey();
            HopStats s = e.getValue();
            System.out.format(fmt, hop, s.calls, s.success, s.fail);
        }

        System.out.format("+----------+---------+----------+---------+%n");
    }


    static class ProbRange {
        final double min;
        final double max;
        ProbRange(double min, double max) {
            this.min = clamp(min);
            this.max = clamp(max);
        }
        private static double clamp(double x) {
            if (x < 0.0) return 0.0;
            if (x > 1.0) return 1.0;
            return x;
        }
    }

    static class HopStats {
        long calls = 0;
        long success = 0;
        long fail = 0;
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

    private static void sleep(long ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
