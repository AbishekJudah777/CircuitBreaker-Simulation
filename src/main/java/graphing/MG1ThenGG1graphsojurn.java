package graphing;

import java.util.*;

public class MG1ThenGG1graphsojurn {

    static Random rand = new Random(42);

    static class ServiceResult {
        String serviceName;

        double lambda;
        double mu;
        double rho;

        int arrivals;
        int departures;

        double avgWaitTime;
        double avgServiceTime;
        double avgSojournTime;
        double maxSojournTime;
    }

    public static void main(String[] args) {

        // Change this to 20, 100, 1000, etc.
        int numberOfServices = 100;

        // Number of arrivals/customers per service queue
        int customersPerService = 10000;

        // Base arrival and service rates
        double baseLambda = 9.0;
        double baseMu = 10.0;

        // Pareto Type I shape parameters
        // Must be greater than 1 so the mean exists
        double paretoArrivalAlpha = 2.5;
        double paretoServiceAlpha = 2.5;

        List<ServiceResult> results = new ArrayList<>();

        double totalWaitTimeAllServices = 0.0;
        double totalServiceTimeAllServices = 0.0;
        double totalSojournTimeAllServices = 0.0;
        double maxSojournTimeAllServices = 0.0;

        int totalDeparturesAllServices = 0;

        for (int i = 0; i < numberOfServices; i++) {

            String serviceName = "S" + (i + 1);

            /*
             * You can change this logic however you want.
             * Each next service has slightly higher lambda and mu.
             */
            double lambda = baseLambda + (i * 0.05);
            double mu = baseMu + (i * 0.10);

            ServiceResult result;

            if (i == 0) {
                /*
                 * S1 is M/G/1:
                 * M = Poisson arrivals, meaning exponential interarrival times
                 * G = Pareto Type I service times
                 */
                result = simulateMG1ParetoService(
                        serviceName,
                        lambda,
                        mu,
                        customersPerService,
                        paretoServiceAlpha
                );
            } else {
                /*
                 * S2, S3, S4, ... are G/G/1:
                 * G = Pareto Type I interarrival times
                 * G = Pareto Type I service times
                 */
                result = simulateGG1ParetoArrivalAndService(
                        serviceName,
                        lambda,
                        mu,
                        customersPerService,
                        paretoArrivalAlpha,
                        paretoServiceAlpha
                );
            }

            results.add(result);

            totalWaitTimeAllServices += result.avgWaitTime * result.departures;
            totalServiceTimeAllServices += result.avgServiceTime * result.departures;
            totalSojournTimeAllServices += result.avgSojournTime * result.departures;

            maxSojournTimeAllServices = Math.max(
                    maxSojournTimeAllServices,
                    result.maxSojournTime
            );

            totalDeparturesAllServices += result.departures;
        }

        System.out.println();
        System.out.println("==============================");
        System.out.println(" Individual Service Results");
        System.out.println("==============================");

        for (ServiceResult r : results) {
            printServiceResult(r);
        }

        double averageWaitTimeAllServices =
                totalWaitTimeAllServices / totalDeparturesAllServices;

        double averageServiceTimeAllServices =
                totalServiceTimeAllServices / totalDeparturesAllServices;

        double averageSojournTimeAllServices =
                totalSojournTimeAllServices / totalDeparturesAllServices;

        System.out.println();
        System.out.println("==============================");
        System.out.println(" Final Overall Results");
        System.out.println("==============================");

        System.out.printf("Average wait time: %.6f%n", averageWaitTimeAllServices);
        System.out.printf("Average service time: %.6f%n", averageServiceTimeAllServices);
        System.out.printf("Average sojourn time: %.6f%n", averageSojournTimeAllServices);
        System.out.printf("Maximum sojourn time: %.6f%n", maxSojournTimeAllServices);
    }

    /*
     * S1: M/G/1
     *
     * M means Poisson arrivals.
     * In simulation, Poisson arrivals are generated using exponential interarrival times.
     *
     * G means general service time.
     * Here, the general service time is Pareto Type I.
     */
    static ServiceResult simulateMG1ParetoService(
            String serviceName,
            double lambda,
            double mu,
            int customers,
            double paretoServiceAlpha
    ) {

        double currentArrivalTime = 0.0;
        double serverFreeTime = 0.0;

        double totalWaitTime = 0.0;
        double totalServiceTime = 0.0;
        double totalSojournTime = 0.0;
        double maxSojournTime = 0.0;

        int arrivals = 0;
        int departures = 0;

        for (int i = 0; i < customers; i++) {

            double interarrivalTime = exponential(lambda);
            currentArrivalTime += interarrivalTime;

            double serviceTime = paretoWithMean(1.0 / mu, paretoServiceAlpha);

            double serviceStartTime = Math.max(currentArrivalTime, serverFreeTime);
            double waitTime = serviceStartTime - currentArrivalTime;

            double departureTime = serviceStartTime + serviceTime;
            double sojournTime = departureTime - currentArrivalTime;

            serverFreeTime = departureTime;

            arrivals++;
            departures++;

            totalWaitTime += waitTime;
            totalServiceTime += serviceTime;
            totalSojournTime += sojournTime;
            maxSojournTime = Math.max(maxSojournTime, sojournTime);
        }

        ServiceResult result = new ServiceResult();

        result.serviceName = serviceName;
        result.lambda = lambda;
        result.mu = mu;
        result.rho = lambda / mu;

        result.arrivals = arrivals;
        result.departures = departures;

        result.avgWaitTime = totalWaitTime / departures;
        result.avgServiceTime = totalServiceTime / departures;
        result.avgSojournTime = totalSojournTime / departures;
        result.maxSojournTime = maxSojournTime;

        return result;
    }

    /*
     * S2, S3, S4, ...: G/G/1
     *
     * First G:
     * Arrival process is general.
     * Here, interarrival times follow Pareto Type I.
     *
     * Second G:
     * Service times are general.
     * Here, service times also follow Pareto Type I.
     */
    static ServiceResult simulateGG1ParetoArrivalAndService(
            String serviceName,
            double lambda,
            double mu,
            int customers,
            double paretoArrivalAlpha,
            double paretoServiceAlpha
    ) {

        double currentArrivalTime = 0.0;
        double serverFreeTime = 0.0;

        double totalWaitTime = 0.0;
        double totalServiceTime = 0.0;
        double totalSojournTime = 0.0;
        double maxSojournTime = 0.0;

        int arrivals = 0;
        int departures = 0;

        for (int i = 0; i < customers; i++) {

            /*
             * For G/G/1, arrivals are not Poisson.
             * Here, the interarrival time itself follows Pareto Type I.
             */
            double interarrivalTime = paretoWithMean(1.0 / lambda, paretoArrivalAlpha);
            currentArrivalTime += interarrivalTime;

            /*
             * Service time also follows Pareto Type I.
             */
            double serviceTime = paretoWithMean(1.0 / mu, paretoServiceAlpha);

            double serviceStartTime = Math.max(currentArrivalTime, serverFreeTime);
            double waitTime = serviceStartTime - currentArrivalTime;

            double departureTime = serviceStartTime + serviceTime;
            double sojournTime = departureTime - currentArrivalTime;

            serverFreeTime = departureTime;

            arrivals++;
            departures++;

            totalWaitTime += waitTime;
            totalServiceTime += serviceTime;
            totalSojournTime += sojournTime;
            maxSojournTime = Math.max(maxSojournTime, sojournTime);
        }

        ServiceResult result = new ServiceResult();

        result.serviceName = serviceName;
        result.lambda = lambda;
        result.mu = mu;
        result.rho = lambda / mu;

        result.arrivals = arrivals;
        result.departures = departures;

        result.avgWaitTime = totalWaitTime / departures;
        result.avgServiceTime = totalServiceTime / departures;
        result.avgSojournTime = totalSojournTime / departures;
        result.maxSojournTime = maxSojournTime;

        return result;
    }

    /*
     * Exponential random variable.
     *
     * Used for Poisson arrivals in M/G/1.
     *
     * If arrivals are Poisson with rate lambda,
     * then interarrival times are exponential with mean 1 / lambda.
     */
    static double exponential(double rate) {
        double u = rand.nextDouble();
        return -Math.log(1.0 - u) / rate;
    }

    /*
     * Pareto Type I random variable with a chosen mean.
     *
     * Pareto Type I formula:
     *
     * X = xm / U^(1 / alpha)
     *
     * Mean of Pareto Type I:
     *
     * E[X] = alpha * xm / (alpha - 1)
     *
     * So if we want a specific mean:
     *
     * xm = mean * (alpha - 1) / alpha
     */
    static double paretoWithMean(double desiredMean, double alpha) {

        if (alpha <= 1.0) {
            throw new IllegalArgumentException("Pareto alpha must be greater than 1.");
        }

        double xm = desiredMean * (alpha - 1.0) / alpha;

        double u = rand.nextDouble();

        return xm / Math.pow(1.0 - u, 1.0 / alpha);
    }

    static void printServiceResult(ServiceResult r) {

        System.out.println();
        System.out.println("==============================");
        System.out.println("Service Queue: " + r.serviceName);
        System.out.printf("Lambda arrival rate: %.4f%n", r.lambda);
        System.out.printf("Mu service rate: %.4f%n", r.mu);
        System.out.printf("Rho utilization: %.4f%n", r.rho);

        System.out.println();

        System.out.println("Arrivals: " + r.arrivals);
        System.out.println("Departures: " + r.departures);

        System.out.println();

        System.out.printf("Wait time: %.6f%n", r.avgWaitTime);
        System.out.printf("Service time: %.6f%n", r.avgServiceTime);
        System.out.printf("Sojourn time: %.6f%n", r.avgSojournTime);
    }
}