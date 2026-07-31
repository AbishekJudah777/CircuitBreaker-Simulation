import java.util.*;

public class GG1ParetoSimulation {

    static final double LAMBDA = 2.0;
    static final double SIM_TIME = 200000.0;
    static final double WARMUP = 20000.0;

    // Choose arrival distribution:
    // "exponential", "deterministic", "uniform", "pareto"
    static final String ARRIVAL_TYPE = "uniform";

    // Pareto service parameters
    static final double PARETO_ALPHA = 3.0;
    static final double ES_TARGET = 1.0 / 3.0;

    static final double PARETO_XM =
            ES_TARGET * (PARETO_ALPHA - 1.0) / PARETO_ALPHA;

    static final Random rnd = new Random(42);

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
        double serviceTime;
        double departureTime;

        Job(double arrivalTime) {
            this.arrivalTime = arrivalTime;
        }
    }

    public static void main(String[] args) {

        double EA = 1.0 / LAMBDA;
        double ES = theoreticalParetoMean();
        double ES2 = theoreticalParetoSecondMoment();

        double rho = LAMBDA * ES;

        if (rho >= 1.0) {
            System.out.println("System unstable: rho must be less than 1.");
            return;
        }

        PriorityQueue<Event> futureEvents = new PriorityQueue<>();
        Queue<Job> queue = new ArrayDeque<>();

        boolean serverBusy = false;
        double now = 0.0;

        int arrivals = 0;
        int departures = 0;

        List<Double> arrivalTimes = new ArrayList<>();
        List<Double> departureTimes = new ArrayList<>();

        List<Double> waitingTimes = new ArrayList<>();
        List<Double> serviceTimes = new ArrayList<>();
        List<Double> sojournTimes = new ArrayList<>();

        futureEvents.add(new Event(sampleInterArrival(), EventType.ARRIVAL, null));

        while (!futureEvents.isEmpty()) {
            Event event = futureEvents.poll();
            now = event.time;

            if (now > SIM_TIME) {
                break;
            }

            if (event.type == EventType.ARRIVAL) {
                arrivals++;

                futureEvents.add(
                        new Event(now + sampleInterArrival(), EventType.ARRIVAL, null)
                );

                Job job = new Job(now);

                if (now >= WARMUP) {
                    arrivalTimes.add(now);
                }

                if (!serverBusy) {
                    serverBusy = true;

                    job.serviceStartTime = now;
                    job.serviceTime = sampleParetoService();

                    futureEvents.add(
                            new Event(now + job.serviceTime, EventType.DEPARTURE, job)
                    );
                } else {
                    queue.add(job);
                }

            } else {
                Job job = event.job;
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
                    next.serviceTime = sampleParetoService();

                    futureEvents.add(
                            new Event(now + next.serviceTime, EventType.DEPARTURE, next)
                    );

                    serverBusy = true;
                } else {
                    serverBusy = false;
                }
            }
        }

        double measuredTime = SIM_TIME - WARMUP;

        List<Double> interArrivals = differences(arrivalTimes);
        List<Double> interDepartures = differences(departureTimes);

        double empArrivalRate = arrivalTimes.size() / measuredTime;
        double empDepartureRate = departureTimes.size() / measuredTime;

        double empEWq = mean(waitingTimes);
        double empES = mean(serviceTimes);
        double empET = mean(sojournTimes);

        double ca2 = squaredCV(interArrivals);
        double cs2 = serviceSquaredCVPareto();

        double kingmanWq =
                (rho / (1.0 - rho)) *
                        ((ca2 + cs2) / 2.0) *
                        ES;

        double kingmanT = kingmanWq + ES;

        System.out.println("===== G/G/1 Pareto Service Simulation =====");
        System.out.println("Model: General Arrivals -> Queue -> Pareto Service -> Departures");
        System.out.println("Arrival type: " + ARRIVAL_TYPE);
        System.out.println("Service type: Pareto Type I");
        System.out.println();

        System.out.printf("Lambda                         = %.6f%n", LAMBDA);
        System.out.printf("Mean inter-arrival E[A]         = %.6f%n", EA);
        System.out.printf("Pareto alpha                    = %.6f%n", PARETO_ALPHA);
        System.out.printf("Pareto xm                       = %.6f%n", PARETO_XM);
        System.out.printf("Theoretical E[S]                = %.6f%n", ES);
        System.out.printf("Theoretical E[S^2]              = %.6f%n", ES2);
        System.out.printf("Rho = lambda * E[S]             = %.6f%n", rho);
        System.out.println("Stable                          = " + (rho < 1.0));
        System.out.println();

        System.out.println("----- Counts -----");
        System.out.println("Arrivals                        = " + arrivals);
        System.out.println("Departures                      = " + departures);
        System.out.println();

        System.out.println("----- Arrival / Departure Process -----");
        System.out.printf("Empirical arrival rate           = %.6f%n", empArrivalRate);
        System.out.printf("Empirical departure rate         = %.6f%n", empDepartureRate);
        System.out.printf("Mean inter-arrival time          = %.6f%n", mean(interArrivals));
        System.out.printf("Mean inter-departure time        = %.6f%n", mean(interDepartures));
        System.out.printf("CV inter-arrivals                = %.6f%n", cv(interArrivals));
        System.out.printf("CV inter-departures              = %.6f%n", cv(interDepartures));
        System.out.println();

        System.out.println("----- Job Times -----");
        System.out.printf("Empirical E[Wq]                  = %.6f%n", empEWq);
        System.out.printf("Empirical E[S]                   = %.6f%n", empES);
        System.out.printf("Empirical E[T]                   = %.6f%n", empET);
        System.out.println();

        System.out.println("----- G/G/1 Approximation: Kingman's Formula -----");
        System.out.printf("ca^2, arrival variability        = %.6f%n", ca2);
        System.out.printf("cs^2, service variability        = %.6f%n", cs2);
        System.out.printf("Kingman approx E[Wq]             = %.6f%n", kingmanWq);
        System.out.printf("Kingman approx E[T]              = %.6f%n", kingmanT);
        System.out.println();

        System.out.println("----- Interpretation -----");
        System.out.println("This is a G/G/1 queue because both arrivals and service are general.");
        System.out.println("The service times are Pareto, so most jobs are short but some are very long.");
        System.out.println("Those rare long jobs make other jobs wait in the queue.");
        System.out.println("Unlike M/M/1, Burke's theorem does not apply.");
        System.out.println("Unlike M/G/1, Pollaczek-Khinchine is not exact because arrivals are not Poisson.");
        System.out.println("For G/G/1, Kingman's formula gives an approximation for average waiting time.");
    }

    static double sampleInterArrival() {
        double mean = 1.0 / LAMBDA;

        switch (ARRIVAL_TYPE.toLowerCase()) {
            case "exponential":
                return exp(LAMBDA);

            case "deterministic":
                return mean;

            case "uniform":
                double a = 0.5 * mean;
                double b = 1.5 * mean;
                return a + (b - a) * rnd.nextDouble();

            case "pareto":
                double alpha = 3.0;
                double xm = mean * (alpha - 1.0) / alpha;
                double u = rnd.nextDouble();
                return xm / Math.pow(1.0 - u, 1.0 / alpha);

            default:
                throw new IllegalArgumentException("Unknown ARRIVAL_TYPE: " + ARRIVAL_TYPE);
        }
    }

    static double sampleParetoService() {
        double u = rnd.nextDouble();
        return PARETO_XM / Math.pow(1.0 - u, 1.0 / PARETO_ALPHA);
    }

    static double exp(double rate) {
        return -Math.log(1.0 - rnd.nextDouble()) / rate;
    }

    static double theoreticalParetoMean() {
        return PARETO_ALPHA * PARETO_XM / (PARETO_ALPHA - 1.0);
    }

    static double theoreticalParetoSecondMoment() {
        return PARETO_ALPHA * PARETO_XM * PARETO_XM / (PARETO_ALPHA - 2.0);
    }

    static double serviceSquaredCVPareto() {
        double mean = theoreticalParetoMean();
        double second = theoreticalParetoSecondMoment();
        double variance = second - mean * mean;
        return variance / (mean * mean);
    }

    static List<Double> differences(List<Double> times) {
        List<Double> result = new ArrayList<>();

        for (int i = 1; i < times.size(); i++) {
            result.add(times.get(i) - times.get(i - 1));
        }

        return result;
    }

    static double mean(List<Double> xs) {
        if (xs.isEmpty()) {
            return 0.0;
        }

        double sum = 0.0;

        for (double x : xs) {
            sum += x;
        }

        return sum / xs.size();
    }

    static double variance(List<Double> xs, double mean) {
        if (xs.size() < 2) {
            return 0.0;
        }

        double sum = 0.0;

        for (double x : xs) {
            double diff = x - mean;
            sum += diff * diff;
        }

        return sum / (xs.size() - 1);
    }

    static double cv(List<Double> xs) {
        double m = mean(xs);

        if (m == 0.0) {
            return 0.0;
        }

        return Math.sqrt(variance(xs, m)) / m;
    }

    static double squaredCV(List<Double> xs) {
        double c = cv(xs);
        return c * c;
    }
}