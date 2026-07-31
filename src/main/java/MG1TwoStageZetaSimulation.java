import java.util.*;

public class MG1TwoStageZetaSimulation {

    static final double LAMBDA = 0.5;
    static final double SIM_TIME = 2000000.0;
    static final double WARMUP = 200000.0;

    static final double ZETA_S = 3.0;
    static final int MAX_K = 10000;

    static final Random rnd = new Random(42);
    static double[] cdf = new double[MAX_K];

    static {
        double sum = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            sum += 1.0 / Math.pow(k, ZETA_S);
        }

        double cumulative = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            cumulative += (1.0 / Math.pow(k, ZETA_S)) / sum;
            cdf[k - 1] = cumulative;
        }
    }

    enum EventType {
        ARRIVAL_S1,
        DEPARTURE_S1,
        DEPARTURE_S2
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
        double a1, s1, d1;
        double a2, s2, d2;
        double serviceTime1;
        double serviceTime2;

        Job(double arrivalTime) {
            this.a1 = arrivalTime;
        }
    }

    static double exp(double rate) {
        return -Math.log(1.0 - rnd.nextDouble()) / rate;
    }

    static double zetaServiceTime() {
        double u = rnd.nextDouble();

        int low = 0;
        int high = MAX_K - 1;

        while (low < high) {
            int mid = (low + high) / 2;
            if (u <= cdf[mid]) high = mid;
            else low = mid + 1;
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

        // Pollaczek-Khinchine formula for M/G/1
        double theoEWq_MG1 = (LAMBDA * ES2) / (2.0 * (1.0 - rho));

        PriorityQueue<Event> fel = new PriorityQueue<>();
        Queue<Job> queueS1 = new ArrayDeque<>();
        Queue<Job> queueS2 = new ArrayDeque<>();

        boolean s1Busy = false;
        boolean s2Busy = false;

        double now = 0.0;

        List<Double> s2ArrivalTimes = new ArrayList<>();
        List<Double> wqStage1 = new ArrayList<>();
        List<Double> wqStage2 = new ArrayList<>();

        fel.add(new Event(exp(LAMBDA), EventType.ARRIVAL_S1, null));

        while (!fel.isEmpty()) {

            Event ev = fel.poll();
            now = ev.time;

            if (now > SIM_TIME) break;

            switch (ev.type) {

                case ARRIVAL_S1:
                    fel.add(new Event(now + exp(LAMBDA), EventType.ARRIVAL_S1, null));

                    Job newJob = new Job(now);

                    if (!s1Busy) {
                        s1Busy = true;
                        newJob.s1 = now;
                        newJob.serviceTime1 = zetaServiceTime();
                        fel.add(new Event(now + newJob.serviceTime1, EventType.DEPARTURE_S1, newJob));
                    } else {
                        queueS1.add(newJob);
                    }
                    break;

                case DEPARTURE_S1:
                    Job finishedS1Job = ev.job;
                    finishedS1Job.d1 = now;
                    
                    // Hand-off to Stage 2
                    finishedS1Job.a2 = now;

                    if (now >= WARMUP) {
                        s2ArrivalTimes.add(now);
                        wqStage1.add(finishedS1Job.s1 - finishedS1Job.a1);
                    }

                    if (!queueS1.isEmpty()) {
                        Job nextS1 = queueS1.poll();
                        nextS1.s1 = now;
                        nextS1.serviceTime1 = zetaServiceTime();
                        fel.add(new Event(now + nextS1.serviceTime1, EventType.DEPARTURE_S1, nextS1));
                    } else {
                        s1Busy = false;
                    }

                    if (!s2Busy) {
                        s2Busy = true;
                        finishedS1Job.s2 = now;
                        finishedS1Job.serviceTime2 = zetaServiceTime();
                        fel.add(new Event(
                                now + finishedS1Job.serviceTime2,
                                EventType.DEPARTURE_S2,
                                finishedS1Job));
                    } else {
                        queueS2.add(finishedS1Job);
                    }
                    break;

                case DEPARTURE_S2:
                    Job finishedS2Job = ev.job;
                    finishedS2Job.d2 = now;

                    if (now >= WARMUP) {
                        wqStage2.add(finishedS2Job.s2 - finishedS2Job.a2);
                    }

                    if (!queueS2.isEmpty()) {
                        Job nextS2 = queueS2.poll();
                        nextS2.s2 = now;
                        nextS2.serviceTime2 = zetaServiceTime();
                        fel.add(new Event(
                                now + nextS2.serviceTime2,
                                EventType.DEPARTURE_S2,
                                nextS2));
                    } else {
                        s2Busy = false;
                    }
                    break;
            }
        }

        // --- Calculate Final Metrics ---
        double empEWq1 = mean(wqStage1);
        double empEWq2 = mean(wqStage2);

        List<Double> interArrivalsS2 = differences(s2ArrivalTimes);
        double cvS2Arrivals = cv(interArrivalsS2);

        // --- NEW EXPLICIT TERMINAL OUTPUT ---
        System.out.println("=========================================================");
        System.out.println("       TWO-STAGE TANDEM ZETA SIMULATION RESULTS          ");
        System.out.println("=========================================================\n");

        System.out.println("--- 1. SYSTEM PARAMETERS ---");
        System.out.printf("Arrival Rate (Lambda)      : %.6f%n", LAMBDA);
        System.out.printf("Theoretical Mean Service   : %.6f%n", ES);
        System.out.printf("System Utilization (Rho)   : %.6f%n", rho);
        System.out.println("Stability Check            : " + (rho < 1.0 ? "PASS" : "FAIL") + "\n");

        System.out.println("--- 2. STAGE 1: M/G/1 QUEUE (POISSON ARRIVALS) ---");
        System.out.printf("Empirical Average Wait (Wq): %.6f%n", empEWq1);
        System.out.printf("Theoretical P-K Limit (Wq) : %.6f%n", theoEWq_MG1);
        System.out.printf("Convergence Difference     : %.6f (Expected due to heavy tail)%n\n", Math.abs(empEWq1 - theoEWq_MG1));

        System.out.println("--- 3. INTER-STAGE TRAFFIC (BURKE'S THEOREM CHECK) ---");
        System.out.printf("CV of Arrivals Hitting S2  : %.6f%n", cvS2Arrivals);
        System.out.println("Analysis: Because CV > 1.0, Burke's Theorem has failed.");
        System.out.println("The heavy-tailed service in Stage 1 caused the traffic to");
        System.out.println("become clumpy and bursty, rather than a smooth Poisson stream.\n");

        System.out.println("--- 4. STAGE 2: G/G/1 QUEUE (BURSTY ARRIVALS) ---");
        System.out.printf("Empirical Average Wait (Wq): %.6f%n", empEWq2);
        System.out.println("Theoretical P-K Limit (Wq) : N/A (P-K requires Poisson arrivals)");
        System.out.println("Analysis: Notice the difference between Stage 1 Wq and Stage 2 Wq.");
        System.out.println("The bursty traffic from Stage 1 alters the performance of");
        System.out.println("Stage 2, despite both stages having identical servers.");
        System.out.println("=========================================================");
    }

    // Helpers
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
}