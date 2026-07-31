import io.github.resilience4j.circuitbreaker.*;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public class CbChainDemo {

    // Simulate S5 being down/up
    private static final AtomicBoolean S5_IS_DOWN = new AtomicBoolean(false);

    public static void main(String[] args) throws Exception {

        // ---- Circuit Breaker config (tuned for quick demo) ----
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)                       // open if >=50% failures
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(6)                           // small window so it trips fast
                .minimumNumberOfCalls(4)                        // need at least 4 calls to evaluate
                .waitDurationInOpenState(Duration.ofSeconds(3)) // stay OPEN for 3s then HALF_OPEN
                .permittedNumberOfCallsInHalfOpenState(2)       // try 2 calls in HALF_OPEN
                .recordException(ex -> true)                    // treat any exception as failure
                .build();

        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(cbConfig);

        CircuitBreaker cb1 = registry.circuitBreaker("CB-S1");
        CircuitBreaker cb2 = registry.circuitBreaker("CB-S2");
        CircuitBreaker cb3 = registry.circuitBreaker("CB-S3");
        CircuitBreaker cb4 = registry.circuitBreaker("CB-S4");
        CircuitBreaker cb5 = registry.circuitBreaker("CB-S5");

        // Log CB transitions + errors so you can "see" them in terminal
        attachLogging(cb1);
        attachLogging(cb2);
        attachLogging(cb3);
        attachLogging(cb4);
        attachLogging(cb5);

        // ---- Define services (each one calls the next) ----
        Supplier<String> s5 = decorate(cb5, () -> service5());
        Supplier<String> s4 = decorate(cb4, () -> service4(s5));
        Supplier<String> s3 = decorate(cb3, () -> service3(s4));
        Supplier<String> s2 = decorate(cb2, () -> service2(s3));
        Supplier<String> s1 = decorate(cb1, () -> service1(s2));

        // ---- Demo loop: periodically call S1 ----
        // Also toggle S5 DOWN/UP so you can watch cascades and recovery.
        long start = System.currentTimeMillis();

        for (int i = 1; i <= 60; i++) {

            // Make S5 fail for a block of time, then recover
            long elapsedSec = (System.currentTimeMillis() - start) / 1000;
            if (elapsedSec == 5)  S5_IS_DOWN.set(true);   // S5 goes down at ~5s
            if (elapsedSec == 18) S5_IS_DOWN.set(false);  // S5 recovers at ~18s

            System.out.println("\n===== REQUEST #" + i + " =====");
            System.out.println("S5_IS_DOWN=" + S5_IS_DOWN.get());
            printStates(Map.of(
                    "CB-S1", cb1, "CB-S2", cb2, "CB-S3", cb3, "CB-S4", cb4, "CB-S5", cb5
            ));

            try {
                String result = s1.get();
                System.out.println("[CLIENT] SUCCESS -> " + result);
            } catch (CallNotPermittedException e) {
                System.out.println("[CLIENT] FAIL-FAST (CB OPEN) -> " + e.getMessage());
            } catch (Exception e) {
                System.out.println("[CLIENT] ERROR -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }

            Thread.sleep(400); // request rate (adjust if you want)
        }

        System.out.println("\nDemo finished.");
    }

    // ========== CircuitBreaker decoration helper ==========
    private static <T> Supplier<T> decorate(CircuitBreaker cb, Supplier<T> supplier) {
        return CircuitBreaker.decorateSupplier(cb, supplier);
    }

    // ========== Logging ==========
    private static void attachLogging(CircuitBreaker cb) {
        cb.getEventPublisher()
                .onStateTransition(CbChainDemo::logTransition)
                .onError(ev -> System.out.println("[EVENT] " + cb.getName() + " ERROR: " + ev.getThrowable()))
                .onSuccess(ev -> System.out.println("[EVENT] " + cb.getName() + " SUCCESS (duration=" + ev.getElapsedDuration().toMillis() + "ms)"));
    }

    private static void logTransition(CircuitBreakerOnStateTransitionEvent ev) {
        System.out.println("[EVENT] " + ev.getCircuitBreakerName()
                + " STATE " + ev.getStateTransition().getFromState()
                + " -> " + ev.getStateTransition().getToState());
    }

    private static void printStates(Map<String, CircuitBreaker> cbs) {
        cbs.forEach((name, cb) ->
                System.out.println("  " + name + " = " + cb.getState())
        );
    }

    // ========== Services ==========
    // Each service does tiny work + calls next service.
    private static String service1(Supplier<String> next) {
        tinyWork("S1");
        return "S1(" + next.get() + ")";
    }

    private static String service2(Supplier<String> next) {
        tinyWork("S2");
        return "S2(" + next.get() + ")";
    }

    private static String service3(Supplier<String> next) {
        tinyWork("S3");
        return "S3(" + next.get() + ")";
    }

    private static String service4(Supplier<String> next) {
        tinyWork("S4");
        return "S4(" + next.get() + ")";
    }

    private static String service5() {
        tinyWork("S5");
        if (S5_IS_DOWN.get()) {
            // Simulate a downstream failure
            throw new RuntimeException("S5 is DOWN (simulated)");
        }
        return "S5_OK";
    }

    private static void tinyWork(String name) {
        // pretend each service does some work
        try {
            Thread.sleep(40);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.out.println("[" + name + "] handling request...");
    }
}
