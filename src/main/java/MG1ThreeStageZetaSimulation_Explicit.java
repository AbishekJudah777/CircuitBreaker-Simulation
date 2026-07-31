import java.util.*;
import java.io.*;

public class MG1ThreeStageZetaSimulation_Explicit {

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

    enum EventType { ARRIVAL_S1, DEPARTURE_S1, DEPARTURE_S2, DEPARTURE_S3 }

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
        int id; // Unique tracker for each request
        double a1, d1; // Stage 1 Arrival & Departure
        double a2, d2; // Stage 2 Arrival & Departure
        double a3, d3; // Stage 3 Arrival & Departure
        double s1, s2, s3; // Service start times (used internally for queue logic)

        Job(int id, double arrivalTime) {
            this.id = id;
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

    public static void main(String[] args) {
        // Prepare the output file in the results directory
        File resultDir = new File("results");
        if (!resultDir.exists()) {
            resultDir.mkdirs();
        }
        
        String outputFile = "results/MG1ThreeStageZetaSimulation_Explicit_Result.txt";

        try (PrintWriter writer = new PrintWriter(new FileWriter(outputFile))) {
            // Write CSV Header
            writer.println("JobID,Arrival_S1,Depart_S1,Arrival_S2,Depart_S2,Arrival_S3,Depart_S3");

            PriorityQueue<Event> fel = new PriorityQueue<>();
            Queue<Job> queueS1 = new ArrayDeque<>();
            Queue<Job> queueS2 = new ArrayDeque<>();
            Queue<Job> queueS3 = new ArrayDeque<>();

            boolean s1Busy = false, s2Busy = false, s3Busy = false;
            double now = 0.0;
            int jobCounter = 0;

            fel.add(new Event(exp(LAMBDA), EventType.ARRIVAL_S1, null));

            System.out.println("Starting simulation and writing data to " + outputFile + "...");

            while (!fel.isEmpty()) {
                Event ev = fel.poll();
                now = ev.time;

                if (now > SIM_TIME) break;

                switch (ev.type) {
                    case ARRIVAL_S1:
                        fel.add(new Event(now + exp(LAMBDA), EventType.ARRIVAL_S1, null));
                        jobCounter++;
                        Job newJob = new Job(jobCounter, now);

                        if (!s1Busy) {
                            s1Busy = true;
                            newJob.s1 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S1, newJob));
                        } else {
                            queueS1.add(newJob);
                        }
                        break;

                    case DEPARTURE_S1:
                        Job finishedS1Job = ev.job;
                        finishedS1Job.d1 = now;
                        finishedS1Job.a2 = now; // Hand-off to S2

                        if (!queueS1.isEmpty()) {
                            Job nextS1 = queueS1.poll();
                            nextS1.s1 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S1, nextS1));
                        } else {
                            s1Busy = false;
                        }

                        if (!s2Busy) {
                            s2Busy = true;
                            finishedS1Job.s2 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S2, finishedS1Job));
                        } else {
                            queueS2.add(finishedS1Job);
                        }
                        break;

                    case DEPARTURE_S2:
                        Job finishedS2Job = ev.job;
                        finishedS2Job.d2 = now;
                        finishedS2Job.a3 = now; // Hand-off to S3

                        if (!queueS2.isEmpty()) {
                            Job nextS2 = queueS2.poll();
                            nextS2.s2 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S2, nextS2));
                        } else {
                            s2Busy = false;
                        }

                        if (!s3Busy) {
                            s3Busy = true;
                            finishedS2Job.s3 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S3, finishedS2Job));
                        } else {
                            queueS3.add(finishedS2Job);
                        }
                        break;

                    case DEPARTURE_S3:
                        Job finishedS3Job = ev.job;
                        finishedS3Job.d3 = now;

                        if (!queueS3.isEmpty()) {
                            Job nextS3 = queueS3.poll();
                            nextS3.s3 = now;
                            fel.add(new Event(now + zetaServiceTime(), EventType.DEPARTURE_S3, nextS3));
                        } else {
                            s3Busy = false;
                        }

                        // --- WRITE RECORD TO FILE ---
                        // Only log jobs that arrive after the warmup period to ensure steady-state data
                        if (finishedS3Job.a1 >= WARMUP) {
                            writer.printf("%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f%n",
                                    finishedS3Job.id,
                                    finishedS3Job.a1, finishedS3Job.d1,
                                    finishedS3Job.a2, finishedS3Job.d2,
                                    finishedS3Job.a3, finishedS3Job.d3);
                        }
                        break;
                }
            }
            System.out.println("Simulation complete. Data successfully written.");

        } catch (IOException e) {
            System.err.println("Error writing to file: " + e.getMessage());
        }
    }
}