package flow;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiFunction;

public class Engine {
    public enum Type { INPUT, DISTINCT, FILTER, REPORT, AI }
    public record Node(String id, Type type, List<String> needs, String text) {}
    public record Step(String id, String status, String output, long millis) {}

    private final Executor executor;
    private final BiFunction<String, String, String> model;

    public Engine(Executor executor, BiFunction<String, String, String> model) {
        this.executor = executor;
        this.model = model;
    }

    // Kahn 拓扑排序。提交任务前先验证整张图，避免非法图执行一半。
    public List<Node> plan(List<Node> nodes) {
        if (nodes == null || nodes.isEmpty() || nodes.size() > 32)
            throw new IllegalArgumentException("请提供 1 至 32 个节点");
        Map<String, Integer> degree = new HashMap<>();
        Map<String, List<Node>> children = new HashMap<>();
        Queue<Node> ready = new ArrayDeque<>();
        for (Node n : nodes) {
            if (n == null || n.id == null || !n.id.matches("[a-zA-Z][a-zA-Z0-9_-]{0,31}")
                    || n.type == null || n.needs == null || n.text == null || n.text.length() > 4096)
                throw new IllegalArgumentException("请检查 id、type、needs 和 text 字段");
            if (degree.put(n.id, n.needs.size()) != null)
                throw new IllegalArgumentException("重复节点 " + n.id);
            if (n.needs.isEmpty() != (n.type == Type.INPUT))
                throw new IllegalArgumentException("INPUT 不能有依赖，其他节点至少需要一个依赖，请检查 " + n.id);
            if (n.needs.isEmpty()) ready.add(n);
            if (n.needs.stream().anyMatch(Objects::isNull) || new HashSet<>(n.needs).size() != n.needs.size())
                throw new IllegalArgumentException("依赖为空或重复 " + n.id);
            for (String parent : n.needs)
                children.computeIfAbsent(parent, k -> new ArrayList<>()).add(n);
        }
        for (String id : children.keySet())
            if (!degree.containsKey(id)) throw new IllegalArgumentException("缺少依赖 " + id);

        List<Node> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            Node n = ready.remove();
            order.add(n);
            for (Node child : children.getOrDefault(n.id, List.of()))
                if (degree.merge(child.id, -1, Integer::sum) == 0) ready.add(child);
        }
        if (order.size() != nodes.size()) throw new IllegalArgumentException("存在循环依赖");
        return order;
    }

    public CompletableFuture<List<Step>> run(List<Node> nodes) {
        Map<String, CompletableFuture<Step>> tasks = new LinkedHashMap<>();
        for (Node n : plan(nodes)) {
            var parents = n.needs.stream().map(tasks::get).toList();
            // 只在全部依赖完成后入池，工作线程无需等待其他节点。
            var future = CompletableFuture.allOf(parents.toArray(CompletableFuture[]::new))
                .thenApplyAsync(done -> execute(n, parents.stream().map(CompletableFuture::join).toList()), executor);
            tasks.put(n.id, future);
        }
        return CompletableFuture.allOf(tasks.values().toArray(CompletableFuture[]::new))
            .thenApply(done -> tasks.values().stream().map(CompletableFuture::join).toList());
    }

    private Step execute(Node n, List<Step> parents) {
        if (parents.stream().anyMatch(p -> !p.status.equals("OK")))
            return new Step(n.id, "SKIPPED", "上游未成功", 0);
        long start = System.nanoTime();
        try {
            String input = String.join("\n", parents.stream().map(Step::output).toList());
            if (input.length() > 32768) throw new IllegalArgumentException("输入超过 32768 字符");
            String output = switch (n.type) {
                case INPUT -> n.text;
                case DISTINCT -> String.join("\n", input.lines().map(String::strip)
                    .filter(s -> !s.isBlank()).distinct().toList());
                case FILTER -> String.join("\n", input.lines().filter(s ->
                    s.toLowerCase(Locale.ROOT).contains(n.text.toLowerCase(Locale.ROOT))).toList());
                case REPORT -> n.text + " · " + input.lines().count() + " 条\n" + input;
                case AI -> model.apply(n.text, input);
            };
            if (output.length() > 16384) throw new IllegalArgumentException("输出超过 16384 字符");
            return new Step(n.id, "OK", output, elapsed(start));
        } catch (RuntimeException e) {
            return new Step(n.id, "FAILED", e.getMessage(), elapsed(start));
        }
    }

    private long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
