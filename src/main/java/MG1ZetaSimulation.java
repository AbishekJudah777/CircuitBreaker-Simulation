import java.util.*;

public class MG1ZetaSimulation {

    static final double LAMBDA = 0.5;
    static final double SIM_TIME = 2000000.0;
    static final double WARMUP = 20000.0;
    static final double WINDOW = 1.0;

    // -----------------------------
    // Zeta (Zipf) service distribution
    // -----------------------------
    static final double ZETA_S = 3.0;
    static final int MAX_K = 10000;

    static final Random rnd = new Random(42);

    static double[] cumulativeDistributionFunction = new double[MAX_K];

    static {
    
        double sum = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            sum += 1.0 / Math.pow(k, ZETA_S);
        }

        double cumulative = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            cumulative += (1.0 / Math.pow(k, ZETA_S)) / sum;
            cumulativeDistributionFunction[k - 1] = cumulative;
        }
    }

    enum EventType {
        ARRIVAL,
        DEPARTURE
    }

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

    // -----------------------------
    // Zeta service generator
    // -----------------------------
    static double zetaServiceTime() {

        double u = rnd.nextDouble();

        int low = 0;
        int high = MAX_K - 1;

        while (low < high) {

            int mid = (low + high) / 2;

            if (u <= cumulativeDistributionFunction[mid])
                high = mid;
            else
                low = mid + 1;
        }

        return low + 1;
    }

    static double theoreticalZetaMean() {

        double sum = 0.0;
        double norm = 0.0;

        for (int k = 1; k <= MAX_K; k++) {

            double p = 1.0 / Math.pow(k, ZETA_S);

            norm += p;
            sum += k * p;
        }

        return sum / norm;
    }

    static double theoreticalZetaSecondMoment() {

        double sum = 0.0;
        double norm = 0.0;

        for (int k = 1; k <= MAX_K; k++) {

            double p = 1.0 / Math.pow(k, ZETA_S);

            norm += p;
            sum += k * k * p;
        }

        return sum / norm;
    }

    public static void main(String[] args) {

        double ES = theoreticalZetaMean();
        double ES2 = theoreticalZetaSecondMoment();

        double rho = LAMBDA * ES;

        if (rho >= 1.0) {

            System.out.println("System unstable: rho >= 1");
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

            if (now > SIM_TIME)
                break;

            double dt = now - lastStateChange;

            stateTime.put(
                    currentState,
                    stateTime.getOrDefault(currentState, 0.0) + dt);

            lastStateChange = now;

            if (ev.type == EventType.ARRIVAL) {

                arrivals++;

                fel.add(new Event(
                        now + exp(LAMBDA),
                        EventType.ARRIVAL,
                        null));

                Job job = new Job(now);

                if (now >= WARMUP)
                    arrivalTimes.add(now);

                if (!serverBusy) {

                    serverBusy = true;

                    job.serviceStartTime = now;
                    job.serviceTime = zetaServiceTime();

                    fel.add(new Event(
                            now + job.serviceTime,
                            EventType.DEPARTURE,
                            job));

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
                    next.serviceTime = zetaServiceTime();

                    fel.add(new Event(
                            now + next.serviceTime,
                            EventType.DEPARTURE,
                            next));

                    serverBusy = true;

                } else {

                    serverBusy = false;
                }

                currentState = queue.size() + (serverBusy ? 1 : 0);
            }

                        currentState = queue.size() + (serverBusy ? 1 : 0);
        }

        double tail = SIM_TIME - lastStateChange;
        stateTime.put(currentState,
                stateTime.getOrDefault(currentState, 0.0) + tail);

        double measuredTime = SIM_TIME - WARMUP;

        double empArrivalRate = arrivalTimes.size() / measuredTime;
        double empDepartureRate = departureTimes.size() / measuredTime;

        List<Double> interArrivals = differences(arrivalTimes);
        List<Double> interDepartures = differences(departureTimes);

        double empEWq = sample_mean(waitingTimes);
        double empES = sample_mean(serviceTimes);
        double empET = sample_mean(sojournTimes);

        double theoEWq = (LAMBDA * ES2) /
                (2.0 * (1.0 - rho));

        double theoET = theoEWq + ES;

        Map<Integer, Integer> depWindowHistogram =
                countEventsPerWindow(
                        departureTimes,
                        WARMUP,
                        SIM_TIME,
                        WINDOW);

        double depMeanPerWindow =
                histogramMean(depWindowHistogram);

        double depVarPerWindow =
                histogramVariance(depWindowHistogram,
                        depMeanPerWindow);

        System.out.println("===== M/G/1 Zeta Service Simulation =====");
        System.out.println("Model: Arrivals -> Queue -> Zeta Service -> Departures");
        System.out.println("Arrival process: Poisson");
        System.out.println("Service process: Zeta (Zipf)");

        System.out.printf("Lambda                  = %.6f%n", LAMBDA);
        System.out.printf("Zeta exponent           = %.6f%n", ZETA_S);
        System.out.printf("Theoretical E[S]        = %.6f%n", ES);
        System.out.printf("Theoretical E[S^2]      = %.6f%n", ES2);
        System.out.printf("Rho                     = %.6f%n", rho);
        System.out.println("Stable                  = " + (rho < 1.0));

        System.out.println();

        System.out.println("----- Counts -----");
        System.out.println("Arrivals                = " + arrivals);
        System.out.println("Departures              = " + departures);

        System.out.println();

        System.out.println("----- Arrival / Departure Process -----");

        System.out.printf("Empirical arrival rate   = %.6f%n",
                empArrivalRate);

        System.out.printf("Empirical departure rate = %.6f%n",
                empDepartureRate);

        System.out.printf("Sample Mean inter-arrival time  = %.6f%n",
                sample_mean(interArrivals));

        System.out.printf("Sample Mean inter-departure time = %.6f%n",
                sample_mean(interDepartures));

        System.out.printf("Coefficient of Variance inter-arrivals        = %.6f%n",
                coefficientOfVariance(interArrivals));

        System.out.printf("Coefficient of Variance inter-departures      = %.6f%n",
                coefficientOfVariance(interDepartures));

        System.out.println();

        System.out.println("----- Job Times -----");

        System.out.printf("Empirical E[Wq]          = %.6f%n",
                empEWq);

        System.out.printf("Empirical E[S]           = %.6f%n",
                empES);

        System.out.printf("Empirical E[T]           = %.6f%n",
                empET);

        System.out.println();

        System.out.println("----- Pollaczek-Khinchine -----");

        System.out.printf("Theoretical E[Wq]        = %.6f%n",
                theoEWq);

        System.out.printf("Theoretical E[T]         = %.6f%n",
                theoET);

        System.out.println();

        System.out.println("----- Departure Counts -----");

        System.out.printf("Window size              = %.6f%n",
                WINDOW);

        System.out.printf("Mean count/window        = %.6f%n",
                depMeanPerWindow);

        System.out.printf("Variance count/window    = %.6f%n",
                depVarPerWindow);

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
        System.out.println("This is an M/G/1 queue.");
        System.out.println("Arrivals are Poisson.");
        System.out.println("Service times follow a heavy-tailed Zeta (Zipf) distribution.");
        System.out.println("Most jobs are short, but a few are extremely long.");
        System.out.println("Those long jobs increase waiting time and sojourn time.");
        System.out.println("Pollaczek-Khinchine is used to validate the simulation.");
    }

    static List<Double> differences(List<Double> times) {

        List<Double> d = new ArrayList<>();

        for (int i = 1; i < times.size(); i++)
            d.add(times.get(i) - times.get(i - 1));

        return d;
    }

    static double sample_mean(List<Double> xs) {

        if (xs.isEmpty())
            return 0.0;

        double s = 0.0;

        for (double x : xs)
            s += x;

        return s / xs.size();
    }

    static double sample_variance(List<Double> xs, double sample_mean) {   //Sample sample_variance 

        if (xs.size() < 2)
            return 0.0;

        double s = 0.0;

        for (double x : xs) {

            double d = x - sample_mean;

            s += d * d;
        }

        return s / (xs.size() - 1);
    }

    static double coefficientOfVariance(List<Double> xs) {

        double m = sample_mean(xs); 

        if (m == 0.0)
            return 0.0;

        return Math.sqrt(sample_variance(xs, m)) / m;   
    }

    static Map<Integer, Integer> countEventsPerWindow(
            List<Double> eventTimes,
            double start,
            double end,
            double window) {

        int nWindows = (int) Math.floor((end - start) / window);

        int[] counts = new int[nWindows];

        for (double t : eventTimes) {

            if (t >= start && t < end) {

                int idx = (int) ((t - start) / window);

                if (idx >= 0 && idx < nWindows)
                    counts[idx]++;
            }
        }

        Map<Integer, Integer> hist = new TreeMap<>();

        for (int c : counts)
            hist.put(c, hist.getOrDefault(c, 0) + 1);

        return hist;
    }

    static double histogramMean(Map<Integer, Integer> hist) {

        int total = totalHistogram(hist);

        double s = 0.0;

        for (Map.Entry<Integer, Integer> e : hist.entrySet())
            s += e.getKey() * e.getValue();

        return s / total;
    }

    static double histogramVariance(
            Map<Integer, Integer> hist,
            double sample_mean) {

        int total = totalHistogram(hist);

        double s = 0.0;

        for (Map.Entry<Integer, Integer> e : hist.entrySet()) {

            double d = e.getKey() - sample_mean;

            s += d * d * e.getValue();
        }

        return s / (total - 1);
    }

    static int totalHistogram(Map<Integer, Integer> hist) {

        int total = 0;

        for (int v : hist.values())
            total += v;

        return total;
    }

    static int maxKey(Map<Integer, Integer> hist) {

        int mx = 0;

        for (int k : hist.keySet())
            mx = Math.max(mx, k);

        return mx;
    }
}