import java.util.*;

public class MG1ParetoSimulation {

    static final double LAMBDA = 2.0;
    static final double SIM_TIME = 200000.0;
    static final double WARMUP = 20000.0;
    static final double WINDOW = 1.0;

    // Pareto service distribution parameters
    // alpha must be > 2 for E[S^2] to be finite
    static final double PARETO_ALPHA = 3.0;

    // Target average service time
    static final double ES_TARGET = 1.0 / 3.0;

    // For Pareto Type I:
    // E[S] = alpha * xm / (alpha - 1)
    // so xm = E[S] * (alpha - 1) / alpha
    static final double PARETO_XM = ES_TARGET * (PARETO_ALPHA - 1.0) / PARETO_ALPHA;

    static final Random rnd = new Random(42);

    enum EventType { ARRIVAL, DEPARTURE }

    static class Event implements Comparable<Event> {
        double time;
        EventType type;
        Job job;

        Event(double time, EventType type, Job job) {
            this.time = time;
            this.type = type;
            this.job = job;
        }

        @Override
        public int compareTo(Event other) {
            return Double.compare(this.time, other.time);
        }
    }

    static class Job {
        double arrivalTime;
        double serviceStartTime;
        double departureTime;
        double serviceTime;

        Job(double arrivalTime) {
            this.arrivalTime = arrivalTime;
        }
    }

    static double exp(double rate) {
        return -Math.log(1.0 - rnd.nextDouble()) / rate;
    }

    static double paretoServiceTime() {
        double u = rnd.nextDouble();
        return PARETO_XM / Math.pow(1.0 - u, 1.0 / PARETO_ALPHA);
    }

    public static void main(String[] args) {

        double ES = theoreticalParetoMean();
        double ES2 = theoreticalParetoSecondMoment();
        double rho = LAMBDA * ES;

        if (rho >= 1.0) {
            System.out.println("System unstable: requires rho = lambda * E[S] < 1");
            return;
        }

        PriorityQueue<Event> fel = new PriorityQueue<>();
        Queue<Job> queue = new ArrayDeque<>();

        double now = 0.0;
        boolean serverBusy = false;

        Map<Integer, Double> stateTime = new HashMap<>();
        int currentState = 0;
        double lastStateChange = 0.0;

        int arrivals = 0;
        int departures = 0;

        List<Double> arrivalTimes = new ArrayList<>();
        List<Double> departureTimes = new ArrayList<>();

        List<Double> waitingTimes = new ArrayList<>();
        List<Double> serviceTimes = new ArrayList<>();
        List<Double> sojournTimes = new ArrayList<>();

        fel.add(new Event(exp(LAMBDA), EventType.ARRIVAL, null));

        while (!fel.isEmpty()) {
            Event ev = fel.poll();
            now = ev.time;

            if (now > SIM_TIME) break;

            double dt = now - lastStateChange;
            stateTime.put(currentState, stateTime.getOrDefault(currentState, 0.0) + dt);
            lastStateChange = now;

            if (ev.type == EventType.ARRIVAL) {
                arrivals++;

                fel.add(new Event(now + exp(LAMBDA), EventType.ARRIVAL, null));

                Job job = new Job(now);

                if (now >= WARMUP) {
                    arrivalTimes.add(now);
                }

                if (!serverBusy) {
                    serverBusy = true;
                    job.serviceStartTime = now;
                    job.serviceTime = paretoServiceTime();
                    fel.add(new Event(now + job.serviceTime, EventType.DEPARTURE, job));
                } else {
                    queue.add(job);
                }

            } else {
                Job job = ev.job;
                job.departureTime = now;
                departures++;

                if (now >= WARMUP) {
                    departureTimes.add(now);

                    double Wq = job.serviceStartTime - job.arrivalTime;
                    double S = job.serviceTime;
                    double T = job.departureTime - job.arrivalTime;

                    waitingTimes.add(Wq);
                    serviceTimes.add(S);
                    sojournTimes.add(T);
                }

                if (!queue.isEmpty()) {
                    Job next = queue.poll();
                    next.serviceStartTime = now;
                    next.serviceTime = paretoServiceTime();
                    fel.add(new Event(now + next.serviceTime, EventType.DEPARTURE, next));
                    serverBusy = true;
                } else {
                    serverBusy = false;
                }
            }

            currentState = queue.size() + (serverBusy ? 1 : 0);
        }

        double tail = SIM_TIME - lastStateChange;
        stateTime.put(currentState, stateTime.getOrDefault(currentState, 0.0) + tail);

        double measuredTime = SIM_TIME - WARMUP;

        double empArrivalRate = arrivalTimes.size() / measuredTime;
        double empDepartureRate = departureTimes.size() / measuredTime;

        List<Double> interArrivals = differences(arrivalTimes);
        List<Double> interDepartures = differences(departureTimes);

        double empEWq = mean(waitingTimes);
        double empES = mean(serviceTimes);
        double empET = mean(sojournTimes);

        double theoEWq = (LAMBDA * ES2) / (2.0 * (1.0 - rho));
        double theoET = theoEWq + ES;

        Map<Integer, Integer> depWindowHistogram =
                countEventsPerWindow(departureTimes, WARMUP, SIM_TIME, WINDOW);

        double depMeanPerWindow = histogramMean(depWindowHistogram);
        double depVarPerWindow = histogramVariance(depWindowHistogram, depMeanPerWindow);

        System.out.println("===== M/G/1 Pareto Service Simulation =====");
        System.out.println("Model: Arrivals -> Queue -> Pareto Service -> Departures");
        System.out.println("Arrival process: Poisson");
        System.out.println("Service process: Pareto Type I");
        System.out.printf("Lambda                  = %.6f%n", LAMBDA);
        System.out.printf("Pareto alpha             = %.6f%n", PARETO_ALPHA);
        System.out.printf("Pareto xm                = %.6f%n", PARETO_XM);
        System.out.printf("Theoretical E[S]         = %.6f%n", ES);
        System.out.printf("Theoretical E[S^2]       = %.6f%n", ES2);
        System.out.printf("Rho = lambda*E[S]        = %.6f%n", rho);
        System.out.println("Stable                   = " + (rho < 1.0));
        System.out.printf("Simulation time          = %.6f%n", SIM_TIME);
        System.out.printf("Warmup                   = %.6f%n", WARMUP);
        System.out.println();

        System.out.println("----- Counts -----");
        System.out.println("Arrivals                 = " + arrivals);
        System.out.println("Departures               = " + departures);
        System.out.println();

        System.out.println("----- Arrival / Departure Process -----");
        System.out.printf("Empirical arrival rate    = %.6f%n", empArrivalRate);
        System.out.printf("Empirical departure rate  = %.6f%n", empDepartureRate);
        System.out.printf("Mean inter-arrival time   = %.6f (Poisson theory %.6f)%n",
                mean(interArrivals), 1.0 / LAMBDA);
        System.out.printf("Mean inter-departure time = %.6f%n", mean(interDepartures));
        System.out.printf("CV inter-arrivals         = %.6f (Poisson/exp target 1.0)%n",
                cv(interArrivals));
        System.out.printf("CV inter-departures       = %.6f%n", cv(interDepartures));
        System.out.println();

        System.out.println("----- Job Times -----");
        System.out.printf("Empirical E[Wq]           = %.6f%n", empEWq);
        System.out.printf("Empirical E[S]            = %.6f%n", empES);
        System.out.printf("Empirical E[T]            = %.6f%n", empET);
        System.out.println();

        System.out.println("----- M/G/1 Theory: Pollaczek-Khinchine -----");
        System.out.printf("Theoretical E[Wq]         = %.6f%n", theoEWq);
        System.out.printf("Theoretical E[S]          = %.6f%n", ES);
        System.out.printf("Theoretical E[T]          = %.6f%n", theoET);
        System.out.println();

        System.out.println("----- Departure Counts Per Window -----");
        System.out.printf("Window size Delta         = %.6f%n", WINDOW);
        System.out.printf("Mean count/window         = %.6f%n", depMeanPerWindow);
        System.out.printf("Variance count/window     = %.6f%n", depVarPerWindow);
        System.out.println("For a Poisson process, mean and variance should be close.");
        System.out.println("In M/G/1 with Pareto service, they may differ.");
        System.out.println();

        System.out.println("k\tEmpirical P(N=k)");
        int maxK = maxKey(depWindowHistogram);
        for (int k = 0; k <= Math.min(maxK, 12); k++) {
            double emp = depWindowHistogram.getOrDefault(k, 0)
                    / (double) totalHistogram(depWindowHistogram);
            System.out.printf("%d\t%.6f%n", k, emp);
        }

        System.out.println();
        System.out.println("----- Interpretation -----");
        System.out.println("This is an M/G/1 queue because arrivals are Poisson but service times are general.");
        System.out.println("Here the general service distribution is Pareto.");
        System.out.println("Pareto service times are heavy-tailed, meaning most services are short,");
        System.out.println("but occasionally a service can be very long.");
        System.out.println("Those long services increase waiting time and sojourn time.");
        System.out.println("Burke's theorem is not generally exact here because the service time is not exponential.");
        System.out.println("The main theory check is Pollaczek-Khinchine for E[Wq] and E[T].");
    }

    static double theoreticalParetoMean() {
        return PARETO_ALPHA * PARETO_XM / (PARETO_ALPHA - 1.0);
    }

    static double theoreticalParetoSecondMoment() {
        return (PARETO_ALPHA * PARETO_XM * PARETO_XM) / (PARETO_ALPHA - 2.0);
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
        return Math.sqrt(variance(xs, m)) / m;
    }

    static Map<Integer, Integer> countEventsPerWindow(
            List<Double> eventTimes,
            double start,
            double end,
            double window
    ) {
        int nWindows = (int) Math.floor((end - start) / window);
        int[] counts = new int[nWindows];

        for (double t : eventTimes) {
            if (t >= start && t < end) {
                int idx = (int) ((t - start) / window);
                if (idx >= 0 && idx < nWindows) {
                    counts[idx]++;
                }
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
        double s = 0.0;
        for (Map.Entry<Integer, Integer> e : hist.entrySet()) {
            s += e.getKey() * e.getValue();
        }
        return s / total;
    }

    static double histogramVariance(Map<Integer, Integer> hist, double mean) {
        int total = totalHistogram(hist);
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
        for (int k : hist.keySet()) {
            mx = Math.max(mx, k);
        }
        return mx;
    }
}