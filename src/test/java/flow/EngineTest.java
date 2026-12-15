package flow;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static flow.Engine.*;

public class EngineTest {
    final Engine engine = new Engine(Runnable::run, (p, s) -> { throw new IllegalStateException("offline"); });
    Node input = new Node("src", Type.INPUT, List.of(), "Java\nJava\nGo");

    @Test void orderAndMerge() {
        var steps = engine.run(List.of(new Node("out", Type.DISTINCT, List.of("src"), ""), input)).join();
        assertEquals("Java\nGo", steps.get(1).output());
    }

    @Test void invalidGraphs() {
        assertThrows(IllegalArgumentException.class, () -> engine.run(List.of(input, input)));
        assertThrows(IllegalArgumentException.class, () -> engine.run(List.of(new Node("x",Type.AI,List.of("missing"),""))));
        assertThrows(IllegalArgumentException.class, () -> engine.run(List.of(
            new Node("a",Type.AI,List.of("b"),""), new Node("b",Type.AI,List.of("a"),""))));
    }

    @Test void failureIsolation() {
        var steps = engine.run(List.of(input, new Node("ai",Type.AI,List.of("src"),""),
            new Node("ok",Type.FILTER,List.of("src"),"java"), new Node("end",Type.REPORT,List.of("ai"),""))).join();
        assertEquals(List.of("OK","FAILED","OK","SKIPPED"), steps.stream().map(Step::status).toList());
    }

    @Test void parallelBranches() {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var parallel = new Engine(pool, (prompt, text) -> {
                try { barrier.await(3, TimeUnit.SECONDS); }
                catch (Exception e) { throw new IllegalStateException(e); }
                return prompt;
            });
            var result = parallel.run(List.of(input, new Node("a", Type.AI,List.of("src"),"A"),
                new Node("b",Type.AI,List.of("src"),"B"), new Node("out",Type.DISTINCT,List.of("b","a"),""))).join();
            assertEquals("B\nA", result.get(3).output());
        } finally { pool.shutdownNow(); }
    }

    public static void main(String[] args) {
        var test = new EngineTest();
        test.orderAndMerge();
        test.invalidGraphs();
        test.failureIsolation();
        test.parallelBranches();
        System.out.println("4 tests passed");
    }
}
