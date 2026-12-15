package flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.annotation.PreDestroy;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static flow.Engine.*;
import static org.springframework.http.HttpStatus.*;

@SpringBootApplication
@RestController
public class FlowPilot {
    public static void main(String[] args) {
        SpringApplication.run(FlowPilot.class, args);
    }

    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Semaphore capacity = new Semaphore(4);
    private final Engine engine = new Engine(workers, this::generate);
    private final Deque<Run> history = new ArrayDeque<>();
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    record Run(UUID id, Instant started, List<Step> steps) {}

    @PostMapping("/api/runs")
    Run submit(@RequestBody List<Node> nodes) {
        if (!capacity.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            Instant start = Instant.now();
            Run result = new Run(UUID.randomUUID(), start, engine.run(nodes).join());
            synchronized (history) {
                history.addFirst(result);
                if (history.size() > 20) history.removeLast();
            }
            return result;
        } finally {
            capacity.release();
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException e) {
        return Map.of("message", e.getMessage());
    }

    @GetMapping("/api/runs")
    List<Run> history() {
        synchronized (history) { return List.copyOf(history); }
    }

    private String generate(String instruction, String input) {
        String name = System.getenv("FLOWPILOT_MODEL");
        if (name == null || name.isBlank()) throw new IllegalStateException("未设置 FLOWPILOT_MODEL");
        try {
            var body = Map.of("model", name, "system", instruction, "prompt", input, "stream", false);
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:11434/api/generate"))
                .timeout(Duration.ofSeconds(45)).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("模型 HTTP " + response.statusCode());
            var answer = json.readTree(response.body()).path("response");
            if (!answer.isTextual()) throw new IllegalStateException("模型响应缺少文本");
            return answer.asText();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("模型调用中断");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("请检查本地 Ollama 服务与响应时间");
        }
    }

    @PreDestroy
    void stop() { workers.shutdownNow(); }
}
