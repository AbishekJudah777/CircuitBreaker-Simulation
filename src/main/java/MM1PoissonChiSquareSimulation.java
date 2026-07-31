import java.util.*;

public class MM1PoissonChiSquareSimulation {

    static Random rand = new Random(42);

    static class QueueResult {
        String serviceName;
        double lambda;
        double mu;
        double rho;
        int arrivals;
        int departures;
        double avgWait;
        double avgServiceTime;
        double avgSojournTime;
        double maxSojournTime;
        double chiSquare;
        int degreesOfFreedom;
        boolean passesTest;
    }

    public static void main(String[] args) {

        double simulationTime = 10000.0;
        double binSize = 1.0;

        // Change this to 20, 100, 1000, etc.
        int numberOfServices = 100;

        // Base arrival/service values
        double baseLambda = 2.0;
        double baseMu = 3.0;

        for (int i = 0; i < numberOfServices; i++) {

            String serviceName = "S" + (i + 1);

            // You can change this logic however you want
            double lambda = baseLambda + (i * 0.05);
            double mu = baseMu + (i * 0.10);

            QueueResult result = simulateMM1(
                    serviceName,
                    lambda,
                    mu,
                    simulationTime,
                    binSize
            );

            printResult(result);
        }
    }

    static QueueResult simulateMM1(
            String serviceName,
            double lambda,
            double mu,
            double simulationTime,
            double binSize
    ) {
        List<Double> arrivalTimes = new ArrayList<>();

        double time = 0.0;

        while (time < simulationTime) {
            double interArrival = exponential(lambda);
            time += interArrival;

            if (time < simulationTime) {
                arrivalTimes.add(time);
            }
        }

        int arrivals = arrivalTimes.size();
        int departures = 0;

        double serverFreeTime = 0.0;
        double totalWait = 0.0;
        double totalServiceTime = 0.0;
        double totalSojournTime = 0.0;
        double maxSojournTime = 0.0;

        for (double arrivalTime : arrivalTimes) {

            double serviceTime = exponential(mu);

            double serviceStart = Math.max(arrivalTime, serverFreeTime);
            double waitTime = serviceStart - arrivalTime;
            double departureTime = serviceStart + serviceTime;

            // Sojourn time = total time request spends in system
            double sojournTime = departureTime - arrivalTime;

            serverFreeTime = departureTime;

            totalWait += waitTime;
            totalServiceTime += serviceTime;
            totalSojournTime += sojournTime;
            maxSojournTime = Math.max(maxSojournTime, sojournTime);

            departures++;
        }

        int numberOfBins = (int) (simulationTime / binSize);
        int[] arrivalsPerBin = new int[numberOfBins];

        for (double arrival : arrivalTimes) {
            int binIndex = (int) (arrival / binSize);

            if (binIndex >= 0 && binIndex < numberOfBins) {
                arrivalsPerBin[binIndex]++;
            }
        }

        ChiSquareResult chiResult = chiSquarePoissonTest(
                arrivalsPerBin,
                lambda * binSize
        );

        QueueResult result = new QueueResult();
        result.serviceName = serviceName;
        result.lambda = lambda;
        result.mu = mu;
        result.rho = lambda / mu;
        result.arrivals = arrivals;
        result.departures = departures;
        result.avgWait = totalWait / arrivals;
        result.avgServiceTime = totalServiceTime / arrivals;
        result.avgSojournTime = totalSojournTime / arrivals;
        result.maxSojournTime = maxSojournTime;
        result.chiSquare = chiResult.chiSquare;
        result.degreesOfFreedom = chiResult.degreesOfFreedom;
        result.passesTest = chiResult.passesTest;

        return result;
    }

    static double exponential(double rate) {
        return -Math.log(1.0 - rand.nextDouble()) / rate;
    }

    static class ChiSquareResult {
        double chiSquare;
        int degreesOfFreedom;
        boolean passesTest;
    }

    static ChiSquareResult chiSquarePoissonTest(int[] arrivalsPerBin, double mean) {

        int numberOfBins = arrivalsPerBin.length;

        int maxObserved = 0;
        for (int count : arrivalsPerBin) {
            maxObserved = Math.max(maxObserved, count);
        }

        int maxK = Math.max(maxObserved + 5, (int) (mean + 10 * Math.sqrt(mean)));

        int[] observed = new int[maxK + 1];

        for (int count : arrivalsPerBin) {
            if (count >= maxK) {
                observed[maxK]++;
            } else {
                observed[count]++;
            }
        }

        double[] expected = new double[maxK + 1];

        for (int k = 0; k < maxK; k++) {
            expected[k] = poissonPMF(k, mean) * numberOfBins;
        }

        double tailProbability = 1.0;
        for (int k = 0; k < maxK; k++) {
            tailProbability -= poissonPMF(k, mean);
        }

        expected[maxK] = tailProbability * numberOfBins;

        List<Double> mergedObserved = new ArrayList<>();
        List<Double> mergedExpected = new ArrayList<>();

        double tempObserved = 0.0;
        double tempExpected = 0.0;

        for (int i = 0; i <= maxK; i++) {
            tempObserved += observed[i];
            tempExpected += expected[i];

            if (tempExpected >= 5.0) {
                mergedObserved.add(tempObserved);
                mergedExpected.add(tempExpected);

                tempObserved = 0.0;
                tempExpected = 0.0;
            }
        }

        if (tempExpected > 0 && !mergedExpected.isEmpty()) {
            int last = mergedExpected.size() - 1;
            mergedObserved.set(last, mergedObserved.get(last) + tempObserved);
            mergedExpected.set(last, mergedExpected.get(last) + tempExpected);
        }

        double chiSquare = 0.0;

        for (int i = 0; i < mergedObserved.size(); i++) {
            double o = mergedObserved.get(i);
            double e = mergedExpected.get(i);

            chiSquare += Math.pow(o - e, 2) / e;
        }

        int degreesOfFreedom = mergedObserved.size() - 1 - 1;

        double criticalValue = chiSquareCriticalValueApprox(degreesOfFreedom);

        ChiSquareResult result = new ChiSquareResult();
        result.chiSquare = chiSquare;
        result.degreesOfFreedom = degreesOfFreedom;
        result.passesTest = chiSquare < criticalValue;

        return result;
    }

    static double poissonPMF(int k, double mean) {
        double probability = Math.exp(-mean);

        for (int i = 1; i <= k; i++) {
            probability *= mean / i;
        }

        return probability;
    }

    static double chiSquareCriticalValueApprox(int df) {
        if (df <= 0) return 0.0;

        double z = 1.645;
        return df * Math.pow(
                1.0 - 2.0 / (9.0 * df) + z * Math.sqrt(2.0 / (9.0 * df)),
                3
        );
    }

    static void printResult(QueueResult r) {
        System.out.println("====================================");
        System.out.println("Service Queue: " + r.serviceName);
        System.out.println("Lambda arrival rate: " + r.lambda);
        System.out.println("Mu service rate: " + r.mu);
        System.out.printf("Rho utilization: %.6f%n", r.rho);

        if (r.rho >= 1.0) {
            System.out.println("Warning: Queue is unstable because lambda >= mu");
        }

        System.out.println();
        System.out.println("Arrivals: " + r.arrivals);
        System.out.println("Departures: " + r.departures);

        System.out.printf("Average wait time: %.6f%n", r.avgWait);
        System.out.printf("Average service time: %.6f%n", r.avgServiceTime);
        System.out.printf("Average sojourn time: %.6f%n", r.avgSojournTime);
        System.out.printf("Maximum sojourn time: %.6f%n", r.maxSojournTime);

        System.out.println();
        System.out.println("Chi-square arrival test:");
        System.out.printf("Chi-square statistic: %.6f%n", r.chiSquare);
        System.out.println("Degrees of freedom: " + r.degreesOfFreedom);

        if (r.passesTest) {
            System.out.println("Result: PASS — arrivals look Poisson");
        } else {
            System.out.println("Result: FAIL — arrivals do not look Poisson");
        }
    }
}
