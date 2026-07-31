import java.util.*;
import java.io.*;

public class MG1HundredStageZetaSimulation_Explicit {

    // Simulation Parameters
    static final double LAMBDA = 0.5; //[cite: 2]
    static final double SIM_TIME = 2000000.0; //[cite: 2]
    static final double WARMUP = 200000.0; //[cite: 2]

    // Zeta Distribution Parameters
    static final double ZETA_S = 3.0; //[cite: 2]
    static final int MAX_K = 10000; //[cite: 2]
    static final int NUM_STAGES = 100; 

    static final Random rnd = new Random(42); //[cite: 2]
    static double[] cdf = new double[MAX_K]; //[cite: 2]

    // Initialize Zeta CDF
    static {
        double sum = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            sum += 1.0 / Math.pow(k, ZETA_S); //[cite: 2]
        }
        double cumulative = 0.0;
        for (int k = 1; k <= MAX_K; k++) {
            cumulative += (1.0 / Math.pow(k, ZETA_S)) / sum; //[cite: 2]
            cdf[k - 1] = cumulative; //[cite: 2]
        }
    }

    enum EventType { SYSTEM_ARRIVAL, STAGE_DEPARTURE }

    static class Event implements Comparable<Event> {
        double time;
        EventType type;
        int stage; // 0 to 99
        Job job;

        Event(double time, EventType type, int stage, Job job) {
            this.time = time;
            this.type = type;
            this.stage = stage;
            this.job = job;
        }

        @Override
        public int compareTo(Event other) {
            return Double.compare(this.time, other.time); //[cite: 2]
        }
    }

    static class Job {
        int id; //[cite: 2]
        double[] arrival = new double[NUM_STAGES];
        double[] depart = new double[NUM_STAGES];

        Job(int id, double arrivalTime) {
            this.id = id;
            this.arrival[0] = arrivalTime;
        }
    }

    static double exp(double rate) {
        return -Math.log(1.0 - rnd.nextDouble()) / rate; //[cite: 2]
    }

    static double zetaServiceTime() {
        double u = rnd.nextDouble(); //[cite: 2]
        int low = 0; //[cite: 2]
        int high = MAX_K - 1; //[cite: 2]
        while (low < high) {
            int mid = (low + high) / 2; //[cite: 2]
            if (u <= cdf[mid]) high = mid; //[cite: 2]
            else low = mid + 1; //[cite: 2]
        }
        return low + 1; //[cite: 2]
    }

    public static void main(String[] args) {
        File resultDir = new File("results"); //[cite: 2]
        if (!resultDir.exists()) {
            resultDir.mkdirs(); //[cite: 2]
        }
        
        String outputFile = "results/MG1HundredStageZetaSimulation_Explicit_Result.txt";

        try (PrintWriter writer = new PrintWriter(new FileWriter(outputFile))) { //[cite: 2]
            
            // Generate CSV Header dynamically for 100 stages
            StringBuilder header = new StringBuilder("JobID");
            for (int i = 1; i <= NUM_STAGES; i++) {
                header.append(",Arrival_S").append(i).append(",Depart_S").append(i);
            }
            writer.println(header.toString());

            PriorityQueue<Event> fel = new PriorityQueue<>(); //[cite: 2]
            
            // Arrays of Queues and server states for 100 stages
            @SuppressWarnings("unchecked")
            Queue<Job>[] queues = new Queue[NUM_STAGES];
            boolean[] isBusy = new boolean[NUM_STAGES];
            
            for (int i = 0; i < NUM_STAGES; i++) {
                queues[i] = new ArrayDeque<>();
                isBusy[i] = false;
            }

            double now = 0.0; //[cite: 2]
            int jobCounter = 0; //[cite: 2]

            // Seed initial arrival
            fel.add(new Event(exp(LAMBDA), EventType.SYSTEM_ARRIVAL, 0, null)); //[cite: 2]

            System.out.println("Starting 100-Stage simulation. This may take a moment...");

            while (!fel.isEmpty()) {
                Event ev = fel.poll(); //[cite: 2]
                now = ev.time; //[cite: 2]

                if (now > SIM_TIME) break; //[cite: 2]

                if (ev.type == EventType.SYSTEM_ARRIVAL) {
                    fel.add(new Event(now + exp(LAMBDA), EventType.SYSTEM_ARRIVAL, 0, null)); //[cite: 2]
                    jobCounter++; //[cite: 2]
                    Job newJob = new Job(jobCounter, now);

                    if (!isBusy[0]) {
                        isBusy[0] = true;
                        fel.add(new Event(now + zetaServiceTime(), EventType.STAGE_DEPARTURE, 0, newJob));
                    } else {
                        queues[0].add(newJob); //[cite: 2]
                    }
                } 
                else if (ev.type == EventType.STAGE_DEPARTURE) {
                    int s = ev.stage;
                    Job currentJob = ev.job;
                    
                    // Record departure time for current stage
                    currentJob.depart[s] = now;

                    // 1. Hand off job to the NEXT stage (if not the final stage)
                    if (s < NUM_STAGES - 1) {
                        int nextS = s + 1;
                        currentJob.arrival[nextS] = now;
                        
                        if (!isBusy[nextS]) {
                            isBusy[nextS] = true;
                            fel.add(new Event(now + zetaServiceTime(), EventType.STAGE_DEPARTURE, nextS, currentJob));
                        } else {
                            queues[nextS].add(currentJob);
                        }
                    } else {
                        // Job has completed the final stage (Stage 100). Write to file if past warmup.
                        if (currentJob.arrival[0] >= WARMUP) { //[cite: 2]
                            StringBuilder sb = new StringBuilder();
                            sb.append(currentJob.id);
                            for (int i = 0; i < NUM_STAGES; i++) {
                                sb.append(String.format(",%.4f,%.4f", currentJob.arrival[i], currentJob.depart[i]));
                            }
                            writer.println(sb.toString());
                        }
                    }

                    // 2. Process the next job in the CURRENT stage's queue
                    if (!queues[s].isEmpty()) {
                        Job nextJob = queues[s].poll(); //[cite: 2]
                        fel.add(new Event(now + zetaServiceTime(), EventType.STAGE_DEPARTURE, s, nextJob));
                    } else {
                        isBusy[s] = false;
                    }
                }
            }
            System.out.println("Simulation complete. Data written to: " + outputFile);

        } catch (IOException e) {
            System.err.println("Error writing to file: " + e.getMessage()); //[cite: 2]
        }
    }
}