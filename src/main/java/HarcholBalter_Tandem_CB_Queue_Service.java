import java.util.*;
import java.util.function.DoubleSupplier;

public class HarcholBalter_Tandem_CB_Queue_Service {

    // ============================================================
    // Harchol-Balter / Queueing Terminology used in this program
    // ------------------------------------------------------------
    // lambda  = arrival rate (jobs/sec)
    // mu      = service rate (jobs/sec)
    // S       = service time
    // Wq      = waiting time in queue
    // T       = response / sojourn time = Wq + S
    // E[T]    = mean response time
    // N       = number of jobs in the system
    // NQ      = number of jobs in the queue
    // Nt      = jobs in the system at time t
    // tau     = total observation time
    // B       = busy time
    // rho     = utilization = B / tau
    // Ci      = jobs completed at hop i
    // Xi      = completion rate / throughput at hop i = Ci / tau
    //
    // Notes:
    // 1) This is an OPEN tandem network with external arrivals.
    // 2) Routing after arrival is deterministic through the chain.
    // 3) Each hop is modeled as: CB -> Queue -> Service
    // 4) This is NOT a pure M/M/1 model because arrivals and service
    //    are general/random and failures/timeouts/CB rejection exist.
    //
    // Formula corrections:
    // - Utilization is not mu / s. Standard forms are:
    //      rho = lambda / mu   (single server, stable ideal queue)
    //      rho = B / tau       (measured utilization)
    //
    // - In M/M/1:
    //      E[T] = 1 / (mu - lambda), only when lambda < mu
    //      If lambda = mu, E[T] -> infinity
    // ============================================================

    static final String[] HOPS = {
            "S0->S1",
            "S1->S2",
            "S2->S3",
            "S3->S4",
            "S4->S5"
    };

    static final int REQUESTS_PER_DISTRIBUTION = 10;
    static final double REQUEST_DEADLINE_MS = 2000.0;

    static final Random rnd = new Random();

    static final Map<String, Double> BASE_FAIL_PROB = new LinkedHashMap<>() {{
        put("S0->S1", 0.05);
        put("S1->S2", 0.06);
        put("S2->S3", 0.08);
        put("S3->S4", 0.07);
        put("S4->S5", 0.04);
    }};

    public static void main(String[] args) {
        List<Experiment> experiments = List.of(
                new Experiment("Uniform", samplerUniformMs(40, 250)),
                new Experiment("PoissonLike", samplerPoissonLikeInterarrivalMs(120.0)),
                new Experiment("Exponential", samplerExponentialMs(120.0)),
                new Experiment("Normal", samplerNormalMs(140.0, 60.0)),
                new Experiment("HyperExponential", samplerHyperExponentialMs(0.80, 60.0, 400.0)),
                new Experiment("ParetoType1", samplerParetoTypeIMs(40.0, 2.2)),
                new Experiment("ParetoType2", samplerParetoTypeIIMs(60.0, 1.8))
        );

        for (Experiment exp : experiments) {
            runExperiment(exp);
        }

        System.out.println("\nAll distributions finished.");
    }

    private static void runExperiment(Experiment exp) {
        System.out.println("\n==============================================================");
        System.out.println("MODEL: OPEN TANDEM NETWORK | CB -> Queue -> Service");
        System.out.println("Distribution: " + exp.name);
        System.out.println("Chain: S0 -> S1 -> S2 -> S3 -> S4 -> S5");
        System.out.println("Routing: deterministic");
        System.out.println("Request deadline (end-to-end sojourn cap): " + REQUEST_DEADLINE_MS + " ms");
        System.out.println("==============================================================");

        Map<String, HopModel> hops = new LinkedHashMap<>();
        for (String hop : HOPS) {
            hops.put(hop, new HopModel(hop));
        }

        double externalArrivalTimeMs = 0.0;
        double experimentStartMs = 0.0;
        double experimentEndMs = 0.0;

        int completedRequests = 0;
        int failedRequests = 0;

        for (int req = 1; req <= REQUESTS_PER_DISTRIBUTION; req++) {
            double interArrivalMs = Math.max(0.0, exp.interArrivalSampler.getAsDouble());
            externalArrivalTimeMs += interArrivalMs;

            double requestStartMs = externalArrivalTimeMs;
            double deadlineMs = requestStartMs + REQUEST_DEADLINE_MS;

            System.out.println("\n--------------------------------------------------------------");
            System.out.printf("Request #%d | inter-arrival=%.2f ms | start=%.2f ms%n",
                    req, interArrivalMs, requestStartMs);

            printCbStates(hops, requestStartMs);

            double hopArrivalMs = requestStartMs;
            boolean requestCompleted = true;
            int finalStatus = 200;

            for (String hopName : HOPS) {
                HopResult res = processHop(req, requestStartMs, deadlineMs, hopArrivalMs, hops.get(hopName));
                experimentEndMs = Math.max(experimentEndMs, res.departureTimeMs);

                if (!res.ok) {
                    requestCompleted = false;
                    finalStatus = res.statusCode;
                    break;
                }

                hopArrivalMs = res.departureTimeMs;
            }

            double endToEndSojournMs = Math.max(0.0, hopArrivalMs - requestStartMs);

            if (requestCompleted) {
                completedRequests++;
                System.out.printf("Request Result: COMPLETED => HTTP 200 | end-to-end sojourn T=%.2f ms%n",
                        endToEndSojournMs);
            } else {
                failedRequests++;
                System.out.printf("Request Result: STOPPED => HTTP %d | partial sojourn T=%.2f ms%n",
                        finalStatus, endToEndSojournMs);
            }
        }

        double tauMs = Math.max(1.0, experimentEndMs - experimentStartMs);
        double tauSec = tauMs / 1000.0;

        System.out.println("\n====================== END-TO-END SUMMARY ======================");
        System.out.printf("Requests attempted: %d%n", REQUESTS_PER_DISTRIBUTION);
        System.out.printf("Requests completed: %d%n", completedRequests);
        System.out.printf("Requests failed   : %d%n", failedRequests);
        System.out.printf("Observation time τ: %.2f ms (%.4f sec)%n", tauMs, tauSec);
        System.out.printf("External throughput X = completed/τ = %.4f req/sec%n",
                completedRequests / tauSec);

        printHopSummary(hops, tauMs);
    }

    private static HopResult processHop(int reqId,
                                        double requestStartMs,
                                        double requestDeadlineMs,
                                        double hopArrivalMs,
                                        HopModel hop) {

        // Remove completed jobs from active system state before sampling N(t)
        hop.removeCompletedJobs(hopArrivalMs);

        int nAtArrival = hop.jobsInSystem();
        int nqAtArrival = Math.max(0, nAtArrival - (hop.isServerBusyAt(hopArrivalMs) ? 1 : 0));

        hop.stats.arrivals++;
        hop.stats.sampledN += nAtArrival;
        hop.stats.sampledNQ += nqAtArrival;
        hop.stats.maxN = Math.max(hop.stats.maxN, nAtArrival);
        hop.stats.maxNQ = Math.max(hop.stats.maxNQ, nqAtArrival);

        System.out.printf("  TRY %s | arrival=%.2f ms | N(t)=%d | NQ(t)=%d | CB=%s%n",
                hop.name, hopArrivalMs, nAtArrival, nqAtArrival, hop.cb.state);

        // Circuit breaker admission check
        if (!hop.cb.allowCall(hopArrivalMs)) {
            hop.stats.callsRejectedByCb++;
            hop.stats.failures++;
            System.out.printf("  STOP %s => CB OPEN => HTTP 503%n", hop.name);
            return new HopResult(false, 503, hopArrivalMs);
        }

        hop.stats.callsAdmitted++;

        // Queue waiting time Wq
        double queueWaitMs = Math.max(0.0, hop.serverAvailableAtMs - hopArrivalMs);

        // If request deadline is already exhausted by queue waiting alone, we stop.
        // Assumption: request abandons before entering service if it cannot wait.
        double remainingBudgetBeforeQueueMs = requestDeadlineMs - hopArrivalMs;
        if (remainingBudgetBeforeQueueMs <= 0.0) {
            hop.cb.onCallResult(hopArrivalMs, false);
            hop.stats.failures++;
            System.out.printf("  STOP %s => DEADLINE EXCEEDED BEFORE QUEUE => HTTP 504%n", hop.name);
            return new HopResult(false, 504, hopArrivalMs);
        }

        if (queueWaitMs > remainingBudgetBeforeQueueMs) {
            double departureMs = requestDeadlineMs;
            hop.stats.totalQueueWaitMs += remainingBudgetBeforeQueueMs;
            hop.stats.totalHopSojournMs += remainingBudgetBeforeQueueMs;

            hop.cb.onCallResult(departureMs, false);
            hop.stats.failures++;

            System.out.printf("  STOP %s => QUEUE WAIT EXCEEDS DEADLINE | Wq=%.2f ms => HTTP 504%n",
                    hop.name, remainingBudgetBeforeQueueMs);

            return new HopResult(false, 504, departureMs);
        }

        double serviceStartMs = hopArrivalMs + queueWaitMs;
        double remainingBudgetBeforeServiceMs = requestDeadlineMs - serviceStartMs;

        // Service time S
        double serviceMs = sampleServiceMs(hop.name);

        // Add queue wait stats
        hop.stats.totalQueueWaitMs += queueWaitMs;

        // If service would exceed deadline, we allow service only up to the budget
        // and then treat as timeout. This contributes to busy time B.
        if (remainingBudgetBeforeServiceMs <= 0.0) {
            hop.stats.totalHopSojournMs += queueWaitMs;
            hop.cb.onCallResult(serviceStartMs, false);
            hop.stats.failures++;

            System.out.printf("  STOP %s => DEADLINE EXCEEDED BEFORE SERVICE => HTTP 504%n", hop.name);
            return new HopResult(false, 504, serviceStartMs);
        }

        double actualServiceUsedMs = Math.min(serviceMs, remainingBudgetBeforeServiceMs);
        double serviceEndMs = serviceStartMs + actualServiceUsedMs;

        // One server: update next available time
        hop.serverAvailableAtMs = serviceEndMs;

        // This request is inside the system at this hop until serviceEndMs
        hop.activeDepartureTimes.add(serviceEndMs);

        // Busy time B
        hop.stats.totalBusyMs += actualServiceUsedMs;
        hop.stats.totalServiceMs += actualServiceUsedMs;

        // If deadline interrupted service
        if (serviceMs > remainingBudgetBeforeServiceMs) {
            double hopSojournMs = queueWaitMs + actualServiceUsedMs;
            hop.stats.totalHopSojournMs += hopSojournMs;

            hop.cb.onCallResult(serviceEndMs, false);
            hop.stats.failures++;

            System.out.printf("  STOP %s => SERVICE EXCEEDED DEADLINE | Wq=%.2f ms | S_used=%.2f ms | T=%.2f ms => HTTP 504%n",
                    hop.name, queueWaitMs, actualServiceUsedMs, hopSojournMs);

            return new HopResult(false, 504, serviceEndMs);
        }

        // Random service failure after service execution
        double pFail = failureProbability(hop.name);
        boolean serviceSuccess = rnd.nextDouble() >= pFail;

        double hopSojournMs = queueWaitMs + actualServiceUsedMs;
        hop.stats.totalHopSojournMs += hopSojournMs;

        if (!serviceSuccess) {
            int status = sampleFailureStatus();
            hop.cb.onCallResult(serviceEndMs, false);
            hop.stats.failures++;

            System.out.printf("  STOP %s => HTTP %d | Wq=%.2f ms | S=%.2f ms | T=Wq+S=%.2f ms%n",
                    hop.name, status, queueWaitMs, actualServiceUsedMs, hopSojournMs);

            return new HopResult(false, status, serviceEndMs);
        }

        // Success
        hop.cb.onCallResult(serviceEndMs, true);
        hop.stats.completions++;
        hop.stats.successes++;

        System.out.printf("  OK   %s => HTTP 200 | Wq=%.2f ms | S=%.2f ms | T=Wq+S=%.2f ms%n",
                hop.name, queueWaitMs, actualServiceUsedMs, hopSojournMs);

        return new HopResult(true, 200, serviceEndMs);
    }

    private static void printCbStates(Map<String, HopModel> hops, double nowMs) {
        StringBuilder sb = new StringBuilder("  CB states: ");
        for (String hop : HOPS) {
            CircuitBreakerLite cb = hops.get(hop).cb;
            cb.refreshState(nowMs);
            sb.append(hop)
                    .append("=")
                    .append(cb.state)
                    .append("  ");
        }
        System.out.println(sb);
    }

    private static void printHopSummary(Map<String, HopModel> hops, double tauMs) {
        double tauSec = tauMs / 1000.0;

        System.out.println("\n=========================== HOP SUMMARY ===========================");
        System.out.format("+--------+---------+---------+---------+---------+---------+---------+---------+---------+---------+%n");
        System.out.format("| Hop    | λ_hat   | μ_hat   | ρ=B/τ   | E[Wq]   | E[S]    | E[T]    | Ci      | Xi      | Avg NQ  |%n");
        System.out.format("+--------+---------+---------+---------+---------+---------+---------+---------+---------+---------+%n");

        for (String hopName : HOPS) {
            Stats s = hops.get(hopName).stats;

            double lambdaHat = tauSec == 0 ? 0.0 : s.arrivals / tauSec;
            double avgS_ms = s.callsAdmitted == 0 ? 0.0 : s.totalServiceMs / s.callsAdmitted;
            double muHat = avgS_ms <= 0.0 ? 0.0 : 1000.0 / avgS_ms;
            double rho = tauMs == 0 ? 0.0 : s.totalBusyMs / tauMs;
            double avgWq = s.callsAdmitted == 0 ? 0.0 : s.totalQueueWaitMs / s.callsAdmitted;
            double avgS = avgS_ms;
            double avgT = s.callsAdmitted == 0 ? 0.0 : s.totalHopSojournMs / s.callsAdmitted;
            double Xi = tauSec == 0 ? 0.0 : s.completions / tauSec;
            double avgNQ = s.arrivals == 0 ? 0.0 : (double) s.sampledNQ / s.arrivals;

            System.out.format("| %-6s | %7.3f | %7.3f | %7.3f | %7.2f | %7.2f | %7.2f | %7d | %7.3f | %7.2f |%n",
                    hopName, lambdaHat, muHat, rho, avgWq, avgS, avgT, s.completions, Xi, avgNQ);
        }

        System.out.format("+--------+---------+---------+---------+---------+---------+---------+---------+---------+---------+%n");

        System.out.println("\nDetailed per-hop values:");
        for (String hopName : HOPS) {
            Stats s = hops.get(hopName).stats;

            double avgN = s.arrivals == 0 ? 0.0 : (double) s.sampledN / s.arrivals;
            double avgNQ = s.arrivals == 0 ? 0.0 : (double) s.sampledNQ / s.arrivals;
            double avgWq = s.callsAdmitted == 0 ? 0.0 : s.totalQueueWaitMs / s.callsAdmitted;
            double avgS = s.callsAdmitted == 0 ? 0.0 : s.totalServiceMs / s.callsAdmitted;
            double avgT = s.callsAdmitted == 0 ? 0.0 : s.totalHopSojournMs / s.callsAdmitted;

            System.out.println("------------------------------------------------------------------");
            System.out.println("Hop: " + hopName);
            System.out.println("  arrivals                = " + s.arrivals);
            System.out.println("  calls admitted          = " + s.callsAdmitted);
            System.out.println("  CB rejections           = " + s.callsRejectedByCb);
            System.out.println("  successes               = " + s.successes);
            System.out.println("  failures                = " + s.failures);
            System.out.println("  completions Ci          = " + s.completions);
            System.out.printf("  E[Wq]                   = %.2f ms%n", avgWq);
            System.out.printf("  E[S]                    = %.2f ms%n", avgS);
            System.out.printf("  E[T] = E[Wq]+E[S]       ≈ %.2f ms%n", avgT);
            System.out.printf("  avg N                   = %.2f%n", avgN);
            System.out.printf("  avg NQ                  = %.2f%n", avgNQ);
            System.out.println("  max N                   = " + s.maxN);
            System.out.println("  max NQ                  = " + s.maxNQ);
            System.out.printf("  B (busy time)           = %.2f ms%n", s.totalBusyMs);
            System.out.printf("  τ (observation time)    = %.2f ms%n", tauMs);
            System.out.printf("  ρ = B/τ                 = %.4f%n", tauMs == 0 ? 0.0 : s.totalBusyMs / tauMs);

            tauSec = tauMs / 1000.0;
            double Xi = tauSec == 0 ? 0.0 : s.completions / tauSec;
            System.out.printf("  Xi = Ci/τ               = %.4f jobs/sec%n", Xi);

            double avgS_ms = s.callsAdmitted == 0 ? 0.0 : s.totalServiceMs / s.callsAdmitted;
            double muHat = avgS_ms <= 0.0 ? 0.0 : 1000.0 / avgS_ms;
            double lambdaHat = tauSec == 0 ? 0.0 : s.arrivals / tauSec;

            System.out.printf("  λ_hat                   = %.4f jobs/sec%n", lambdaHat);
            System.out.printf("  μ_hat                   = %.4f jobs/sec%n", muHat);

            if (muHat > 0.0) {
                double rhoLambdaMu = lambdaHat / muHat;
                System.out.printf("  ρ ≈ λ/μ                 = %.4f%n", rhoLambdaMu);
                if (lambdaHat > muHat) {
                    System.out.println("  Stability note          = λ > μ, queue tends to grow.");
                } else if (Math.abs(lambdaHat - muHat) < 1e-9) {
                    System.out.println("  Stability note          = λ = μ, in ideal M/M/1, E[T] tends to infinity.");
                } else {
                    System.out.println("  Stability note          = λ < μ, stable regime is more likely.");
                }
            } else {
                System.out.println("  Stability note          = μ_hat is zero/unavailable.");
            }
        }

        System.out.println("\nM/M/1 reminder (ideal textbook formula, not exact for this simulation):");
        System.out.println("  E[T] = 1 / (μ - λ), only valid when λ < μ");
        System.out.println("  If λ = μ, then E[T] -> infinity");
    }

    private static double sampleServiceMs(String hopName) {
        double serviceMs = 20 + rnd.nextInt(120);

        // Long-tail / bursty service
        if (rnd.nextDouble() < 0.08) {
            serviceMs += 700 + rnd.nextInt(600);
        }

        return serviceMs;
    }

    private static double failureProbability(String hopName) {
        double base = BASE_FAIL_PROB.getOrDefault(hopName, 0.05);
        double factor = 0.3 + rnd.nextDouble() * 1.9;
        return clamp(base * factor, 0.0, 0.95);
    }

    private static int sampleFailureStatus() {
        int roll = rnd.nextInt(100);
        if (roll < 45) return 503;
        if (roll < 75) return 504;
        if (roll < 90) return 502;
        return 500;
    }

    // ============================================================
    // Circuit Breaker (simple self-contained version)
    // Similar spirit to:
    // - count-based sliding window
    // - min calls
    // - failure-rate threshold
    // - open wait duration
    // - half-open permitted probe calls
    // ============================================================
    static class CircuitBreakerLite {
        CBState state = CBState.CLOSED;

        final int slidingWindowSize = 10;
        final int minimumNumberOfCalls = 5;
        final double failureRateThresholdPct = 50.0;
        final double waitDurationOpenMs = 2000.0;
        final int permittedHalfOpenCalls = 2;

        final Deque<Boolean> recentResults = new ArrayDeque<>();

        double openUntilMs = -1.0;
        int halfOpenCalls = 0;
        int halfOpenSuccesses = 0;

        void refreshState(double nowMs) {
            if (state == CBState.OPEN && nowMs >= openUntilMs) {
                state = CBState.HALF_OPEN;
                halfOpenCalls = 0;
                halfOpenSuccesses = 0;
            }
        }

        boolean allowCall(double nowMs) {
            refreshState(nowMs);

            if (state == CBState.OPEN) {
                return false;
            }

            if (state == CBState.HALF_OPEN && halfOpenCalls >= permittedHalfOpenCalls) {
                return false;
            }

            return true;
        }

        void onCallResult(double nowMs, boolean success) {
            refreshState(nowMs);

            if (state == CBState.CLOSED) {
                recentResults.addLast(success);
                while (recentResults.size() > slidingWindowSize) {
                    recentResults.removeFirst();
                }

                if (recentResults.size() >= minimumNumberOfCalls) {
                    int failures = 0;
                    for (boolean r : recentResults) {
                        if (!r) failures++;
                    }
                    double failureRate = 100.0 * failures / recentResults.size();
                    if (failureRate >= failureRateThresholdPct) {
                        state = CBState.OPEN;
                        openUntilMs = nowMs + waitDurationOpenMs;
                    }
                }
                return;
            }

            if (state == CBState.HALF_OPEN) {
                halfOpenCalls++;
                if (success) {
                    halfOpenSuccesses++;
                    if (halfOpenCalls >= permittedHalfOpenCalls
                            && halfOpenSuccesses == permittedHalfOpenCalls) {
                        state = CBState.CLOSED;
                        recentResults.clear();
                    }
                } else {
                    state = CBState.OPEN;
                    openUntilMs = nowMs + waitDurationOpenMs;
                    halfOpenCalls = 0;
                    halfOpenSuccesses = 0;
                }
            }
        }
    }

    enum CBState {
        CLOSED, OPEN, HALF_OPEN
    }

    // ============================================================
    // Hop model
    // ============================================================
    static class HopModel {
        final String name;
        final CircuitBreakerLite cb = new CircuitBreakerLite();
        final Stats stats = new Stats();

        // Single server: next time the server becomes free
        double serverAvailableAtMs = 0.0;

        // Active jobs represented by their departure times
        final List<Double> activeDepartureTimes = new ArrayList<>();

        HopModel(String name) {
            this.name = name;
        }

        void removeCompletedJobs(double nowMs) {
            activeDepartureTimes.removeIf(t -> t <= nowMs);
        }

        boolean isServerBusyAt(double nowMs) {
            return serverAvailableAtMs > nowMs;
        }

        int jobsInSystem() {
            return activeDepartureTimes.size();
        }
    }

    // ============================================================
    // Statistics
    // ============================================================
    static class Stats {
        long arrivals;               // arrivals seen at the hop
        long callsAdmitted;          // admitted through CB
        long callsRejectedByCb;      // CB open rejections
        long successes;              // successful calls
        long failures;               // failed calls
        long completions;            // Ci

        double totalQueueWaitMs;     // sum Wq
        double totalServiceMs;       // sum S
        double totalHopSojournMs;    // sum T = Wq + S
        double totalBusyMs;          // B

        long sampledN;               // sampled N(t) at arrivals
        long sampledNQ;              // sampled NQ(t) at arrivals
        int maxN;
        int maxNQ;
    }

    static class HopResult {
        final boolean ok;
        final int statusCode;
        final double departureTimeMs;

        HopResult(boolean ok, int statusCode, double departureTimeMs) {
            this.ok = ok;
            this.statusCode = statusCode;
            this.departureTimeMs = departureTimeMs;
        }
    }

    static class Experiment {
        final String name;
        final DoubleSupplier interArrivalSampler;

        Experiment(String name, DoubleSupplier interArrivalSampler) {
            this.name = name;
            this.interArrivalSampler = interArrivalSampler;
        }
    }

    // ============================================================
    // Inter-arrival samplers
    // ============================================================
    private static DoubleSupplier samplerUniformMs(int minMs, int maxMs) {
        return () -> minMs + rnd.nextInt(Math.max(1, maxMs - minMs + 1));
    }

    // "Poisson-like" inter-arrivals:
    // In queueing, Poisson arrivals imply exponential inter-arrival times.
    // This method produces nonnegative integer-like arrival gaps around a mean.
    private static DoubleSupplier samplerPoissonLikeInterarrivalMs(double meanMs) {
        return () -> {
            // Using exponential is closer to true Poisson arrivals, but keeping a distinct sampler name
            // since users often say "Poisson delay" in code discussions.
            return exponential(meanMs);
        };
    }

    private static DoubleSupplier samplerExponentialMs(double meanMs) {
        return () -> exponential(meanMs);
    }

    private static DoubleSupplier samplerNormalMs(double meanMs, double stdMs) {
        return () -> Math.max(0.0, meanMs + stdMs * rnd.nextGaussian());
    }

    private static DoubleSupplier samplerHyperExponentialMs(double p, double mean1, double mean2) {
        return () -> {
            double mean = rnd.nextDouble() < p ? mean1 : mean2;
            return exponential(mean);
        };
    }

    private static DoubleSupplier samplerParetoTypeIMs(double xm, double alpha) {
        return () -> {
            double u = safeU();
            return xm / Math.pow(u, 1.0 / alpha);
        };
    }

    private static DoubleSupplier samplerParetoTypeIIMs(double scale, double alpha) {
        return () -> {
            double u = safeU();
            return scale * (Math.pow(u, -1.0 / alpha) - 1.0);
        };
    }

    private static double exponential(double mean) {
        return -mean * Math.log(safeU());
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
}