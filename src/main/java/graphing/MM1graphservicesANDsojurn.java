package graphing;

import java.util.*;

public class MM1graphservicesANDsojurn {

    static Random rand = new Random(42);

    static class QueueResult {
        String serviceName;

        double lambda;
        double mu;
        double rho;

        int arrivals;
        int departures;

        double totalWaitTime;
        double totalServiceTime;
        double totalSojournTime;

        double avgWaitTime;
        double avgServiceTime;
        double avgSojournTime;

        double maxSojournTime;

        // These store one actual request experienced by the service.
        // In this version, it stores the last completed request.
        double sampleArrivalTime;
        double sampleDepartureTime;
        double sampleWaitTime;
        double sampleServiceTime;
        double sampleSojournTime;
    }

    public static void main(String[] args) {

        double simulationTime = 10000.0;

        // Change this to 20, 100, 1000, etc.
        int numberOfServices = 100;

        // Base arrival/service values
        double baseLambda = 2.0;
        double baseMu = 3.25;

        List<QueueResult> results = new ArrayList<>();

        for (int i = 0; i < numberOfServices; i++) {

            String serviceName = "S" + (i + 1);

            // You can change this logic however you want
            double lambda = baseLambda + (i * 0.05);
            double mu = baseMu + (i * 0.05);

            QueueResult result = simulateMM1Queue(
                    serviceName,
                    lambda,
                    mu,
                    simulationTime
            );

            results.add(result);
        }

        printServiceResults(results);
        printOverallResults(results);
    }

    static QueueResult simulateMM1Queue(
            String serviceName,
            double lambda,
            double mu,
            double simulationTime
    ) {

        QueueResult result = new QueueResult();

        result.serviceName = serviceName;
        result.lambda = lambda;
        result.mu = mu;
        result.rho = lambda / mu;

        double currentTime = 0.0;
        double serverAvailableTime = 0.0;

        while (currentTime < simulationTime) {

            /*
             * First M in M/M/1:
             * Poisson arrivals mean exponential interarrival times.
             */
            double interArrivalTime = exponential(lambda);
            currentTime += interArrivalTime;

            if (currentTime > simulationTime) {
                break;
            }

            result.arrivals++;

            double arrivalTime = currentTime;

            /*
             * If the server is free, service starts immediately.
             * If the server is busy, the request waits in the queue.
             */
            double serviceStartTime = Math.max(arrivalTime, serverAvailableTime);

            double waitTime = serviceStartTime - arrivalTime;

            /*
             * Second M in M/M/1:
             * Service time is exponentially distributed.
             */
            double serviceTime = exponential(mu);

            double departureTime = serviceStartTime + serviceTime;

            double sojournTime = departureTime - arrivalTime;

            /*
             * Update the time when the server becomes free.
             */
            serverAvailableTime = departureTime;

            result.departures++;

            result.totalWaitTime += waitTime;
            result.totalServiceTime += serviceTime;
            result.totalSojournTime += sojournTime;

            if (sojournTime > result.maxSojournTime) {
                result.maxSojournTime = sojournTime;
            }

            /*
             * Store one normal request experienced by this service.
             * Since this updates every loop, the final stored one is the last completed request.
             */
            result.sampleArrivalTime = arrivalTime;
            result.sampleDepartureTime = departureTime;
            result.sampleWaitTime = waitTime;
            result.sampleServiceTime = serviceTime;
            result.sampleSojournTime = sojournTime;
        }

        if (result.departures > 0) {
            result.avgWaitTime = result.totalWaitTime / result.departures;
            result.avgServiceTime = result.totalServiceTime / result.departures;
            result.avgSojournTime = result.totalSojournTime / result.departures;
        }

        return result;
    }

    static double exponential(double rate) {
        return -Math.log(1.0 - rand.nextDouble()) / rate;
    }

    static void printServiceResults(List<QueueResult> results) {

        System.out.println("\n==============================");
        System.out.println(" Individual Service Results");
        System.out.println("==============================");

        for (QueueResult r : results) {
            System.out.println("==============================");
            System.out.println("\nService Queue: " + r.serviceName);

            System.out.printf("Lambda arrival rate: %.4f%n", r.lambda);
            System.out.printf("Mu service rate: %.4f%n", r.mu);
            System.out.printf("Rho utilization: %.4f%n", r.rho);

            if (r.rho >= 1.0) {
                System.out.println("Warning: rho >= 1, this queue is unstable.");
            }

            System.out.println();

            System.out.println("Arrivals: " + r.arrivals);
            System.out.println("Departures: " + r.departures);

            System.out.println();

            System.out.printf("Wait time: %.6f%n", r.avgWaitTime);
            System.out.printf("Service time: %.6f%n", r.avgServiceTime);
            System.out.printf("Sojourn time: %.6f%n", r.avgSojournTime);
        }
    }

    static void printOverallResults(List<QueueResult> results) {

        double totalWaitTime = 0.0;
        double totalServiceTime = 0.0;
        double totalSojournTime = 0.0;

        int totalDepartures = 0;

        double maximumSojournTime = 0.0;

        for (QueueResult r : results) {
            totalWaitTime += r.totalWaitTime;
            totalServiceTime += r.totalServiceTime;
            totalSojournTime += r.totalSojournTime;

            totalDepartures += r.departures;

            if (r.maxSojournTime > maximumSojournTime) {
                maximumSojournTime = r.maxSojournTime;
            }
        }

        double averageWaitTime = totalWaitTime / totalDepartures;
        double averageServiceTime = totalServiceTime / totalDepartures;
        double averageSojournTime = totalSojournTime / totalDepartures;

        System.out.println("\n==============================");
        System.out.println(" Final Overall Results");
        System.out.println("==============================");

        System.out.println("Total completed services: " + totalDepartures);

        System.out.printf("Average wait time: %.6f%n", averageWaitTime);
        System.out.printf("Average service time: %.6f%n", averageServiceTime);
        System.out.printf("Average sojourn time: %.6f%n", averageSojournTime);
        System.out.printf("Maximum sojourn time: %.6f%n", maximumSojournTime);
    }
}