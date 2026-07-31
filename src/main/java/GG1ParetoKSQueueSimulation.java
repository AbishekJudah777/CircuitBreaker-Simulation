import java.util.*;
public class GG1ParetoKSQueueSimulation {

    static Random rand = new Random(42);

    static class QueueResult {
        String serviceName;
        String arrivalType;
        int arrivals;
        int departures;
        double avgWait;
        double avgService;
        double avgSojourn;
        double utilization;
        double ksStatistic;
        double ksCriticalValue;
        boolean ksPass;
    }

    public static void main(String[] args) {

        double simulationTime = 10000.0;

        double lambda = 2.0;          // Poisson rate for S1
        double paretoScale = 0.1;     // xm
        double paretoAlpha = 2.5;     // alpha

        int numberOfServices = 4;

        for (int i = 1; i <= numberOfServices; i++) {

            boolean firstService = (i == 1);

            QueueResult result = simulateQueue(
                    "S" + i,
                    firstService,
                    simulationTime,
                    lambda,
                    paretoScale,
                    paretoAlpha
            );

            printResult(result);
        }
    }

    static QueueResult simulateQueue(
            String serviceName,
            boolean firstService,
            double simulationTime,
            double lambda,
            double paretoScale,
            double paretoAlpha
    ) {
        List<Double> arrivalTimes = new ArrayList<>();
        List<Double> interArrivalTimes = new ArrayList<>();

        double time = 0.0;

        while (time < simulationTime) {
            double interArrival;

            if (firstService) {
                interArrival = exponential(lambda);
            } else {
                interArrival = pareto(paretoScale, paretoAlpha);
            }

            time += interArrival;

            if (time < simulationTime) {
                interArrivalTimes.add(interArrival);
                arrivalTimes.add(time);
            }
        }

        double serverFreeTime = 0.0;
        double totalWait = 0.0;
        double totalService = 0.0;
        double totalSojourn = 0.0;
        int departures = 0;

        for (double arrivalTime : arrivalTimes) {
            double serviceTime = pareto(paretoScale, paretoAlpha);

            double serviceStart = Math.max(arrivalTime, serverFreeTime);
            double waitTime = serviceStart - arrivalTime;
            double departureTime = serviceStart + serviceTime;
            double sojournTime = departureTime - arrivalTime;

            serverFreeTime = departureTime;

            totalWait += waitTime;
            totalService += serviceTime;
            totalSojourn += sojournTime;
            departures++;
        }

        double ksStatistic;

        if (firstService) {
            ksStatistic = ksTestExponential(interArrivalTimes, lambda);
        } else {
            ksStatistic = ksTestPareto(interArrivalTimes, paretoScale, paretoAlpha);
        }

        double ksCriticalValue = 1.36 / Math.sqrt(interArrivalTimes.size());

        QueueResult result = new QueueResult();
        result.serviceName = serviceName;
        result.arrivalType = firstService ? "Poisson arrivals / Exponential interarrivals" : "Pareto interarrivals";
        result.arrivals = arrivalTimes.size();
        result.departures = departures;
        result.avgWait = totalWait / departures;
        result.avgService = totalService / departures;
        result.avgSojourn = totalSojourn / departures;
        result.utilization = totalService / simulationTime;
        result.ksStatistic = ksStatistic;
        result.ksCriticalValue = ksCriticalValue;
        result.ksPass = ksStatistic < ksCriticalValue;

        return result;
    }

    static double exponential(double rate) {
        return -Math.log(1.0 - rand.nextDouble()) / rate;
    }

    static double pareto(double scale, double alpha) {
        double u = 1.0 - rand.nextDouble();
        return scale / Math.pow(u, 1.0 / alpha);
    }

    static double paretoCDF(double x, double scale, double alpha) {
        if (x < scale) {
            return 0.0;
        }

        return 1.0 - Math.pow(scale / x, alpha);
    }

    static double exponentialCDF(double x, double rate) {
        if (x < 0) {
            return 0.0;
        }

        return 1.0 - Math.exp(-rate * x);
    }

    static double ksTestExponential(List<Double> data, double rate) {
        Collections.sort(data);

        int n = data.size();
        double maxDifference = 0.0;

        for (int i = 0; i < n; i++) {
            double x = data.get(i);

            double empiricalCDFUpper = (i + 1.0) / n;
            double empiricalCDFLower = i / (double) n;

            double theoreticalCDF = exponentialCDF(x, rate);

            double d1 = Math.abs(empiricalCDFUpper - theoreticalCDF);
            double d2 = Math.abs(theoreticalCDF - empiricalCDFLower);

            maxDifference = Math.max(maxDifference, Math.max(d1, d2));
        }

        return maxDifference;
    }

    static double ksTestPareto(List<Double> data, double scale, double alpha) {
        Collections.sort(data);

        int n = data.size();
        double maxDifference = 0.0;

        for (int i = 0; i < n; i++) {
            double x = data.get(i);

            double empiricalCDFUpper = (i + 1.0) / n;
            double empiricalCDFLower = i / (double) n;

            double theoreticalCDF = paretoCDF(x, scale, alpha);

            double d1 = Math.abs(empiricalCDFUpper - theoreticalCDF);
            double d2 = Math.abs(theoreticalCDF - empiricalCDFLower);

            maxDifference = Math.max(maxDifference, Math.max(d1, d2));
        }

        return maxDifference;
    }

    static void printResult(QueueResult r) {
        System.out.println("======================================");
        System.out.println("Service Queue: " + r.serviceName);
        System.out.println("Arrival Type: " + r.arrivalType);
        System.out.println("Arrivals: " + r.arrivals);
        System.out.println("Departures: " + r.departures);

        System.out.printf("Average wait time: %.6f%n", r.avgWait);
        System.out.printf("Average service time: %.6f%n", r.avgService);
        System.out.printf("Average sojourn time: %.6f%n", r.avgSojourn);
        System.out.printf("Utilization estimate: %.6f%n", r.utilization);

        System.out.println();
        System.out.println("Kolmogorov-Smirnov Test:");
        System.out.printf("KS statistic: %.6f%n", r.ksStatistic);
        System.out.printf("KS critical value: %.6f%n", r.ksCriticalValue);

        if (r.ksPass) {
            System.out.println("Result: PASS — input distribution matches expected model");
        } else {
            System.out.println("Result: FAIL — input distribution does not match expected model");
        }
    }
}