import java.util.*;
import java.util.function.Supplier;

public class BurkesTheoremSimulation {

    static final double LAMBDA = 2.0;        // arrival rate
    static final double MU = 3.0;            // service rate
    static final double SIM_TIME = 200000.0; // total simulated time
    static final double WARMUP = 20000.0;    // ignore early transient
    static final double WINDOW = 1.0;        // count departures per 1 time unit

    // For exact Burke theorem use:
    static final boolean USE_FINITE_BUFFER = false;
    static final int BUFFER_CAPACITY = Integer.MAX_VALUE; // ignored if infinite

    // Optional circuit breaker
    static final boolean USE_CB = false;
    static final int CB_QUEUE_THRESHOLD = 20;   // open CB if system too full
    static final double CB_COOLDOWN = 5.0;      // stay open this long

    static final Random rnd = new Random(42);

    enum EventType { ARRIVAL, DEPARTURE }

    static class Event implements Comparable<Event> {
        double time;
        EventType type;

        Event(double time, EventType type) {
            this.time = time;
            this.type = type;
        }

        @Override
        public int compareTo(Event o) {
            return Double.compare(this.time, o.time);
        }
    }

    static class CircuitBreaker {
        boolean open = false;
        double openUntil = -1.0;

        boolean allow(double now, int jobsInSystem) {
            if (open && now >= openUntil) {
                open = false;
            }
            if (open) return false;

            if (jobsInSystem >= CB_QUEUE_THRESHOLD) {
                open = true;
                openUntil = now + CB_COOLDOWN;
                return false;
            }
            return true;
        }
    }

    static double exp(double rate) {
        return -Math.log(1.0 - rnd.nextDouble()) / rate;
    }

    static double poissonPmf(int k, double mean) {
        double logP = -mean + k * Math.log(mean) - logFactorial(k);
        return Math.exp(logP);
    }

    static double logFactorial(int n) {
        double s = 0.0;
        for (int i = 2; i <= n; i++) s += Math.log(i);
        return s;
    }

    public static void main(String[] args) {
        if (LAMBDA >= MU) {
            System.out.println("System unstable: Burke's theorem steady-state requires lambda < mu.");
            return;
        }

        int B = USE_FINITE_BUFFER ? BUFFER_CAPACITY : Integer.MAX_VALUE;
        CircuitBreaker cb = new CircuitBreaker();

        PriorityQueue<Event> fel = new PriorityQueue<>();

        // Schedule first arrival
        double now = 0.0;
        fel.add(new Event(exp(LAMBDA), EventType.ARRIVAL));

        // Queue/service state
        int jobsInSystem = 0;
        boolean serverBusy = false;

        // For time-average state probabilities π(k)
        Map<Integer, Double> stateTime = new HashMap<>();
        int currentState = 0;
        double lastStateChange = 0.0;

        // Arrival/departure timestamps after warmup
        List<Double> arrivalTimes = new ArrayList<>();
        List<Double> departureTimes = new ArrayList<>();

        // Counts
        int acceptedArrivals = 0;
        int blockedByBuffer = 0;
        int blockedByCB = 0;
        int departures = 0;

        while (!fel.isEmpty()) {
            Event ev = fel.poll();
            now = ev.time;

            if (now > SIM_TIME) break;

            // accumulate state time
            double dt = now - lastStateChange;
            stateTime.put(currentState, stateTime.getOrDefault(currentState, 0.0) + dt);
            lastStateChange = now;

            if (ev.type == EventType.ARRIVAL) {
                // schedule next arrival
                fel.add(new Event(now + exp(LAMBDA), EventType.ARRIVAL));

                boolean allowed = true;
                if (USE_CB) {
                    allowed = cb.allow(now, jobsInSystem);
                    if (!allowed) {
                        blockedByCB++;
                    }
                }

                if (allowed) {
                    if (jobsInSystem < B) {
                        jobsInSystem++;
                        acceptedArrivals++;

                        if (now >= WARMUP) {
                            arrivalTimes.add(now);
                        }

                        if (!serverBusy) {
                            serverBusy = true;
                            double serviceTime = exp(MU);
                            fel.add(new Event(now + serviceTime, EventType.DEPARTURE));
                        }
                    } else {
                        blockedByBuffer++;
                    }
                }
            } else { // DEPARTURE
                if (jobsInSystem > 0) {
                    jobsInSystem--;
                    departures++;

                    if (now >= WARMUP) {
                        departureTimes.add(now);
                    }

                    if (jobsInSystem > 0) {
                        double serviceTime = exp(MU);
                        fel.add(new Event(now + serviceTime, EventType.DEPARTURE));
                        serverBusy = true;
                    } else {
                        serverBusy = false;
                    }
                }
            }

            currentState = jobsInSystem;
        }

        // finish last state interval
        double simMeasuredTime = Math.max(0.0, SIM_TIME - 0.0);
        double tail = SIM_TIME - lastStateChange;
        stateTime.put(currentState, stateTime.getOrDefault(currentState, 0.0) + tail);

        double effectiveStart = WARMUP;
        double effectiveTime = SIM_TIME - effectiveStart;

        // Inter-arrival stats
        List<Double> interArrivals = differences(arrivalTimes);
        List<Double> interDepartures = differences(departureTimes);

        double meanIA = mean(interArrivals);
        double meanID = mean(interDepartures);
        double cvIA = cv(interArrivals);
        double cvID = cv(interDepartures);

        // Rates estimated from post-warmup timestamps
        double empArrivalRate = arrivalTimes.size() / effectiveTime;
        double empDepartureRate = departureTimes.size() / effectiveTime;

        // Window counts for departures
        Map<Integer, Integer> depWindowHistogram = countEventsPerWindow(departureTimes, WARMUP, SIM_TIME, WINDOW);
        double depMeanPerWindow = histogramMean(depWindowHistogram);
        double depVarPerWindow = histogramVariance(depWindowHistogram, depMeanPerWindow);

        // State probabilities π(k)
        Map<Integer, Double> empPi = new TreeMap<>();
        for (Map.Entry<Integer, Double> e : stateTime.entrySet()) {
            empPi.put(e.getKey(), e.getValue() / SIM_TIME);
        }

        double rho = LAMBDA / MU;

        // =========================
        // REPORT
        // =========================
        System.out.println("===== Burke's Theorem Simulation =====");
        System.out.println("Model: Arrivals -> " + (USE_CB ? "CB -> " : "") + "Queue -> Service -> Departures");
        System.out.println("Lambda = " + LAMBDA);
        System.out.println("Mu     = " + MU);
        System.out.println("Rho    = " + rho);
        System.out.println("Stable = " + (rho < 1.0));
        System.out.println("Simulation time = " + SIM_TIME);
        System.out.println("Warmup = " + WARMUP);
        System.out.println("Finite buffer? " + USE_FINITE_BUFFER + (USE_FINITE_BUFFER ? (" (B=" + B + ")") : " (infinite)"));
        System.out.println("Circuit breaker? " + USE_CB);
        System.out.println();

        System.out.println("Accepted arrivals = " + acceptedArrivals);
        System.out.println("Blocked by buffer = " + blockedByBuffer);
        System.out.println("Blocked by CB     = " + blockedByCB);
        System.out.println("Departures        = " + departures);
        System.out.println();

        System.out.println("----- Arrival / Departure Process -----");
        System.out.printf("Empirical arrival rate   = %.6f%n", empArrivalRate);
        System.out.printf("Empirical departure rate = %.6f%n", empDepartureRate);
        System.out.printf("Mean inter-arrival time  = %.6f (theory %.6f)%n", meanIA, 1.0 / LAMBDA);
        System.out.printf("Mean inter-departure time= %.6f (Burke theory %.6f)%n", meanID, 1.0 / LAMBDA);
        System.out.printf("CV inter-arrivals        = %.6f (Poisson/exp target 1.0)%n", cvIA);
        System.out.printf("CV inter-departures      = %.6f (Poisson/exp target 1.0)%n", cvID);
        System.out.println();

        System.out.println("----- Departure Counts Per Window -----");
        System.out.printf("Window size Delta        = %.3f%n", WINDOW);
        System.out.printf("Mean count per window    = %.6f%n", depMeanPerWindow);
        System.out.printf("Variance count per window= %.6f (Poisson target ≈ mean)%n", depVarPerWindow);
        System.out.println("k\tEmpirical P(N=k)\tPoisson P(N=k) using mean=lambda*Delta");
        double poissonMean = LAMBDA * WINDOW;
        int maxK = maxKey(depWindowHistogram);
        for (int k = 0; k <= Math.min(maxK, 12); k++) {
            double emp = depWindowHistogram.getOrDefault(k, 0) / (double) totalHistogram(depWindowHistogram);
            double theo = poissonPmf(k, poissonMean);
            System.out.printf("%d\t%.6f\t\t%.6f%n", k, emp, theo);
        }
        System.out.println();

        System.out.println("----- State Probabilities pi(k) -----");
        System.out.println("k\tEmpirical pi(k)\tTheoretical pi(k)=(1-rho)rho^k");
        for (int k = 0; k <= 15; k++) {
            double empirical = empPi.getOrDefault(k, 0.0);
            double theoretical = (1.0 - rho) * Math.pow(rho, k);
            System.out.printf("%d\t%.6f\t%.6f%n", k, empirical, theoretical);
        }
        System.out.println();

        System.out.println("----- Queueing Theory Checks -----");
        double Ewq = rho / (MU * (1.0 - rho));
        double Es = 1.0 / MU;
        double Et = 1.0 / (MU - LAMBDA);
        System.out.printf("Theoretical E[Wq] = %.6f%n", Ewq);
        System.out.printf("Theoretical E[S]  = %.6f%n", Es);
        System.out.printf("Theoretical E[T]  = %.6f%n", Et);

        if (!USE_FINITE_BUFFER && !USE_CB) {
            System.out.println();
            System.out.println("Conclusion: This is the exact M/M/1 Burke setting.");
            System.out.println("If the departure rate ≈ lambda, inter-departures are approximately exponential,");
            System.out.println("and counts/window have mean ≈ variance, then the simulation supports Burke's theorem.");
        } else {
            System.out.println();
            System.out.println("Conclusion: Because finite buffer and/or CB is enabled, this is no longer the exact Burke setting.");
            System.out.println("Departures may deviate from a perfect Poisson process.");
        }
    }

    static List<Double> differences(List<Double> times) {
        List<Double> d = new ArrayList<>();
        for (int i = 1; i < times.size(); i++) {
            d.add(times.get(i) - times.get(i - 1));
        }
        return d;
    }

    static double mean(List<Double> xs) {
        if (xs.isEmpty()) return 0.0;
        double s = 0.0;
        for (double x : xs) s += x;
        return s / xs.size();
    }

    static double variance(List<Double> xs, double mean) {
        if (xs.size() < 2) return 0.0;
        double s = 0.0;
        for (double x : xs) {
            double d = x - mean;
            s += d * d;
        }
        return s / (xs.size() - 1);
    }

    static double cv(List<Double> xs) {
        double m = mean(xs);
        if (m == 0.0) return 0.0;
        double v = variance(xs, m);
        return Math.sqrt(v) / m;
    }

    static Map<Integer, Integer> countEventsPerWindow(List<Double> eventTimes, double start, double end, double window) {
        int nWindows = (int) Math.floor((end - start) / window);
        int[] counts = new int[nWindows];

        for (double t : eventTimes) {
            if (t >= start && t < end) {
                int idx = (int) ((t - start) / window);
                if (idx >= 0 && idx < nWindows) counts[idx]++;
            }
        }

        Map<Integer, Integer> hist = new TreeMap<>();
        for (int c : counts) {
            hist.put(c, hist.getOrDefault(c, 0) + 1);
        }
        return hist;
    }

    static double histogramMean(Map<Integer, Integer> hist) {
        int total = totalHistogram(hist);
        if (total == 0) return 0.0;

        double s = 0.0;
        for (Map.Entry<Integer, Integer> e : hist.entrySet()) {
            s += e.getKey() * e.getValue();
        }
        return s / total;
    }

    static double histogramVariance(Map<Integer, Integer> hist, double mean) {
        int total = totalHistogram(hist);
        if (total <= 1) return 0.0;

        double s = 0.0;
        for (Map.Entry<Integer, Integer> e : hist.entrySet()) {
            double d = e.getKey() - mean;
            s += d * d * e.getValue();
        }
        return s / (total - 1);
    }

    static int totalHistogram(Map<Integer, Integer> hist) {
        int total = 0;
        for (int v : hist.values()) total += v;
        return total;
    }

    static int maxKey(Map<Integer, Integer> hist) {
        int mx = 0;
        for (int k : hist.keySet()) mx = Math.max(mx, k);
        return mx;
    }
}
