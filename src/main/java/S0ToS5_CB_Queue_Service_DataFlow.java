import io.github.resilience4j.circuitbreaker.*;

import java.time.Duration;
import java.util.*;
import java.util.function.IntSupplier;

public class S0ToS5_CB_Queue_Service_DataFlow {

    // Five service hops
    static final String[] HOPS = {"S0->S1", "S1->S2", "S2->S3", "S3->S4", "S4->S5"};

    static final int REQUESTS_PER_DISTRIBUTION = 10;
    static final long REQUEST_DEADLINE_MS = 2000;

    static final Random rnd = new Random();

    static final Map<String, Double> BASE_FAIL_PROB = new LinkedHashMap<>() {{
        put("S0->S1", 0.05);
        put("S1->S2", 0.06);
        put("S2->S3", 0.08);
        put("S3->S4", 0.07);
        put("S4->S5", 0.04);
    }};

    public static void main(String[] args) {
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
        System.out.println("MODEL: CB -> Queue -> Service(Data Update)");
        System.out.println("Distribution: " + exp.name);
        System.out.println("Chain: S0 -> S1 -> S2 -> S3 -> S4 -> S5");
        System.out.println("Request payload starts as: +1, +1, +1, +1, +1");
        System.out.println("Each service changes its own position to -1");
        System.out.println("Sojourn deadline: " + REQUEST_DEADLINE_MS + "ms");
        System.out.println("====================================================");

        CircuitBreakerRegistry reg = CircuitBreakerRegistry.of(cbCfg);

        Map<String, CircuitBreaker> cbs = new LinkedHashMap<>();
        for (String hop : HOPS) {
            CircuitBreaker cb = reg.circuitBreaker("CB_" + hop.replace("->", "_to_"));
            attachCbEvents(cb);
            cbs.put(hop, cb);
        }

        Map<String, Stats> stats = new LinkedHashMap<>();
        for (String hop : HOPS) {
            stats.put(hop, new Stats());
        }

        for (int req = 1; req <= REQUESTS_PER_DISTRIBUTION; req++) {
            int interArrivalMs = Math.max(0, exp.delaySampler.getAsInt());

            System.out.println("\n----------------------------------------------------");
            System.out.println("Request #" + req + " (sleepBefore=" + interArrivalMs + "ms)");
            printCbStates(cbs);

            sleep(interArrivalMs);

            long requestStartNs = System.nanoTime();
            long deadlineNs = requestStartNs + Duration.ofMillis(REQUEST_DEADLINE_MS).toNanos();

            // Outside caller creates initial payload
            int[] payload = new int[]{1, 1, 1, 1, 1};

            System.out.println("OUTSIDE CALLER sends to S1: " + formatArray(payload));

            boolean completed = true;
            int finalStatus = 200;

            for (int i = 0; i < HOPS.length; i++) {
                String hop = HOPS[i];

                long nowNs = System.nanoTime();
                long remainingMs = (deadlineNs - nowNs) / 1_000_000;

                if (remainingMs <= 0) {
                    Stats s = stats.get(hop);
                    s.calls++;
                    s.fail++;
                    completed = false;
                    finalStatus = 504;
                    System.out.println("  STOP " + hop + " => DEADLINE EXCEEDED BEFORE HOP => HTTP 504");
                    break;
                }

                HttpResult res = stepWithQueueAndServiceDataUpdate(
                        req,
                        hop,
                        i + 1,           // service number: 1..5
                        cbs.get(hop),
                        stats.get(hop),
                        remainingMs,
                        payload
                );

                if (!res.isOk()) {
                    completed = false;
                    finalStatus = res.statusCode;
                    break;
                }

                // payload already updated in-place by service
                if (i < HOPS.length - 1) {
                    System.out.println("Forward to next module: " + formatArray(payload));
                } else {
                    System.out.println("RETURN TO OUTSIDE CALLER: " + formatArray(payload));
                }
            }

            long sojournMs = (System.nanoTime() - requestStartNs) / 1_000_000;
            if (completed) {
                System.out.println("Result: COMPLETED => HTTP 200 | sojourn=" + sojournMs + "ms");
            } else {
                System.out.println("Result: STOPPED => HTTP " + finalStatus + " | sojourn=" + sojournMs + "ms");
            }
        }

        printSummary(exp.name, stats);
    }

    private static HttpResult stepWithQueueAndServiceDataUpdate(
            int req,
            String hop,
            int serviceNumber,
            CircuitBreaker cb,
            Stats s,
            long remainingMs,
            int[] payload
    ) {
        s.calls++;
        long hopStartNs = System.nanoTime();

        System.out.println("  TRY " + hop + " using " + cb.getName()
                + " (state=" + cb.getState() + ", remainingBudget=" + remainingMs + "ms)");

        try {
            Runnable decorated = CircuitBreaker.decorateRunnable(cb, () ->
                    simulateQueueAndServiceDataUpdate(hop, serviceNumber, remainingMs, s, payload));
            decorated.run();

            long totalHopMs = (System.nanoTime() - hopStartNs) / 1_000_000;
            s.totalHopTimeMs += totalHopMs;
            s.success++;

            System.out.println("  OK  " + hop + " => HTTP 200 (took " + totalHopMs + "ms)");
            return new HttpResult(200, "OK");

        } catch (CallNotPermittedException e) {
            long totalHopMs = (System.nanoTime() - hopStartNs) / 1_000_000;
            s.totalHopTimeMs += totalHopMs;
            s.fail++;

            System.out.println("  STOP " + hop + " => CB OPEN => HTTP 503");
            return new HttpResult(503, "Service Unavailable");

        } catch (DeadlineExceededException e) {
            long totalHopMs = (System.nanoTime() - hopStartNs) / 1_000_000;
            s.totalHopTimeMs += totalHopMs;
            s.fail++;

            System.out.println("  STOP " + hop + " => DEADLINE EXCEEDED => HTTP 504");
            return new HttpResult(504, "Gateway Timeout");

        } catch (HttpStatusException e) {
            long totalHopMs = (System.nanoTime() - hopStartNs) / 1_000_000;
            s.totalHopTimeMs += totalHopMs;
            s.fail++;

            System.out.println("  STOP " + hop + " => HTTP " + e.statusCode + " (" + e.getMessage() + ")");
            return new HttpResult(e.statusCode, e.getMessage());

        } catch (Exception e) {
            long totalHopMs = (System.nanoTime() - hopStartNs) / 1_000_000;
            s.totalHopTimeMs += totalHopMs;
            s.fail++;

            System.out.println("  STOP " + hop + " => HTTP 500");
            return new HttpResult(500, "Internal Server Error");
        }
    }

    private static void simulateQueueAndServiceDataUpdate(
            String hop,
            int serviceNumber,
            long remainingMs,
            Stats s,
            int[] payload
    ) {
        // Queue before service
        int queueBeforeMs = 10 + rnd.nextInt(120);
        if (rnd.nextDouble() < 0.10) {
            queueBeforeMs += 300 + rnd.nextInt(500);
        }

        System.out.println("    [Queue before " + getServiceName(serviceNumber) + "] waiting " + queueBeforeMs + "ms");

        if (queueBeforeMs > remainingMs) {
            sleep(Math.max(0, remainingMs));
            throw new DeadlineExceededException();
        }

        sleep(queueBeforeMs);
        s.totalQueueBeforeMs += queueBeforeMs;

        long r1 = remainingMs - queueBeforeMs;

        // Service execution
        int serviceMs = 20 + rnd.nextInt(120);
        if (rnd.nextDouble() < 0.08) {
            serviceMs += 700 + rnd.nextInt(600);
        }

        System.out.println("    [" + getServiceName(serviceNumber) + "] received: " + formatArray(payload));
        System.out.println("    [" + getServiceName(serviceNumber) + "] will change position " + serviceNumber + " from +1 to -1");

        if (serviceMs > r1) {
            sleep(Math.max(0, r1));
            throw new DeadlineExceededException();
        }

        sleep(serviceMs);
        s.totalServiceMs += serviceMs;

        // Random service failure
        double base = BASE_FAIL_PROB.getOrDefault(hop, 0.05);
        double factor = 0.3 + rnd.nextDouble() * 1.9;
        double pFail = clamp(base * factor, 0.0, 0.95);

        if (rnd.nextDouble() < pFail) {
            int roll = rnd.nextInt(100);
            if (roll < 45) throw new HttpStatusException(503, "Service Unavailable");
            if (roll < 75) throw new HttpStatusException(504, "Gateway Timeout");
            if (roll < 90) throw new HttpStatusException(502, "Bad Gateway");
            throw new HttpStatusException(500, "Internal Server Error");
        }

        // Actual data update happens here
        payload[serviceNumber - 1] = -1;

        System.out.println("    [" + getServiceName(serviceNumber) + "] updated payload: " + formatArray(payload));

        long r2 = r1 - serviceMs;

        // Optional queue after service
        int queueAfterMs = 5 + rnd.nextInt(90);
        if (rnd.nextDouble() < 0.07) {
            queueAfterMs += 200 + rnd.nextInt(300);
        }

        System.out.println("    [After " + getServiceName(serviceNumber) + "] output queue " + queueAfterMs + "ms");

        if (queueAfterMs > r2) {
            sleep(Math.max(0, r2));
            throw new DeadlineExceededException();
        }

        sleep(queueAfterMs);
        s.totalQueueAfterMs += queueAfterMs;

        if (serviceNumber < 5) {
            System.out.println("    [" + getServiceName(serviceNumber) + "] sends to "
                    + getServiceName(serviceNumber + 1) + ": " + formatArray(payload));
        } else {
            System.out.println("    [" + getServiceName(serviceNumber) + "] sends to OUTSIDE CALLER: " + formatArray(payload));
        }
    }

    private static String getServiceName(int serviceNumber) {
        return "S" + serviceNumber;
    }

    private static void attachCbEvents(CircuitBreaker cb) {
        cb.getEventPublisher().onStateTransition(ev ->
                System.out.println("  [CB EVENT] " + ev.getCircuitBreakerName() + ": "
                        + ev.getStateTransition().getFromState() + " -> "
                        + ev.getStateTransition().getToState()));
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
        System.out.format("+--------+-------+---------+------+--------------+--------------+--------------+--------------+%n");
        System.out.format("| Hop    | Calls | Success | Fail | AvgQBefore   | AvgSvc(ms)   | AvgQAfter    | AvgHop(ms)   |%n");
        System.out.format("+--------+-------+---------+------+--------------+--------------+--------------+--------------+%n");

        for (String hop : HOPS) {
            Stats s = stats.get(hop);
            double avgQBefore = s.calls == 0 ? 0.0 : (double) s.totalQueueBeforeMs / s.calls;
            double avgSvc = s.calls == 0 ? 0.0 : (double) s.totalServiceMs / s.calls;
            double avgQAfter = s.calls == 0 ? 0.0 : (double) s.totalQueueAfterMs / s.calls;
            double avgHop = s.calls == 0 ? 0.0 : (double) s.totalHopTimeMs / s.calls;

            System.out.format("| %-6s | %5d | %7d | %4d | %12.2f | %12.2f | %12.2f | %12.2f |%n",
                    hop, s.calls, s.success, s.fail, avgQBefore, avgSvc, avgQAfter, avgHop);
        }

        System.out.format("+--------+-------+---------+------+--------------+--------------+--------------+--------------+%n");
    }

    private static String formatArray(int[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] >= 0) {
                sb.append("+").append(arr[i]);
            } else {
                sb.append(arr[i]);
            }
            if (i < arr.length - 1) {
                sb.append(", ");
            }
        }
        return sb.toString();
    }

    private static IntSupplier samplerUniformMs(int minMs, int maxMs) {
        return () -> minMs + rnd.nextInt(Math.max(1, maxMs - minMs + 1));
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
            return (int) Math.round(Math.max(0, x));
        };
    }

    private static IntSupplier samplerHyperExponentialMs(double p, double mean1, double mean2) {
        return () -> {
            double mean = rnd.nextDouble() < p ? mean1 : mean2;
            return (int) Math.round(exponential(mean));
        };
    }

    private static IntSupplier samplerParetoTypeIMs(double xm, double alpha) {
        return () -> {
            double u = safeU();
            return (int) Math.round(xm / Math.pow(u, 1.0 / alpha));
        };
    }

    private static IntSupplier samplerParetoTypeIIMs(double scale, double alpha) {
        return () -> {
            double u = safeU();
            return (int) Math.round(scale * (Math.pow(u, -1.0 / alpha) - 1.0));
        };
    }

    private static double exponential(double mean) {
        return -mean * Math.log(safeU());
    }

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
        do {
            u = rnd.nextDouble();
        } while (u == 0.0);
        return u;
    }

    private static double clamp(double x, double lo, double hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    static class Stats {
        long calls;
        long success;
        long fail;
        long totalQueueBeforeMs;
        long totalServiceMs;
        long totalQueueAfterMs;
        long totalHopTimeMs;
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

        boolean isOk() {
            return statusCode >= 200 && statusCode < 300;
        }
    }

    static class HttpStatusException extends RuntimeException {
        final int statusCode;

        HttpStatusException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    static class DeadlineExceededException extends RuntimeException {
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}