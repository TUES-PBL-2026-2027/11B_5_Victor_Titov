package tracker.backend.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tracker.backend.live.LiveDataUpdated;

/** Streams over real connections to a small web server, without a database. */
class LiveStreamsTest {

    @Configuration
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
    @Import({LiveStreams.class, TestController.class})
    static class App {
    }

    @RestController
    static class TestController {
        private final LiveStreams streams;
        private final AtomicInteger calculations = new AtomicInteger();
        private volatile boolean exists = true;

        TestController(LiveStreams streams) {
            this.streams = streams;
        }

        @GetMapping("/stream/{name}")
        SseEmitter stream(@PathVariable String name) {
            return streams.open(name, () -> exists ? Optional.of(Map.of("спирка", name + calculations.incrementAndGet())) : Optional.empty())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        }
    }

    private ConfigurableApplicationContext app;
    private LiveStreams streams;
    private TestController controller;

    @BeforeEach
    void start() {
        app = SpringApplication.run(App.class, "--server.port=0", "--timetable.enabled=false", "--live.enabled=false");
        streams = app.getBean(LiveStreams.class);
        controller = app.getBean(TestController.class);
    }

    @AfterEach
    void stop() {
        app.close();
    }

    /** An open page: collects the events it gets. */
    private final class Page implements AutoCloseable {
        private final InputStream body;
        private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        private volatile boolean ended;

        Page(String name) throws Exception {
            HttpResponse<InputStream> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                    "http://localhost:" + app.getEnvironment().getProperty("local.server.port") + "/stream/" + name)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.headers().firstValue("Content-Type")).get().asString().startsWith("text/event-stream");
            body = response.body();
            Thread.ofVirtual().start(() -> {
                try (var lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                    for (String line; (line = lines.readLine()) != null; ) {
                        if (line.startsWith("data:")) events.add(line.substring(5).strip());
                    }
                } catch (IOException e) {
                    // closed by the test
                }
                ended = true;
            });
        }

        String next() throws InterruptedException {
            return events.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    private void liveDataArrives() {
        app.publishEvent(new LiveDataUpdated());
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(20);
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void startsWithTheCurrentViewAndCalculatesEachUpdateOnceForEveryone() throws Exception {
        try (var first = new Page("a"); var second = new Page("a"); var other = new Page("b")) {
            assertThat(first.next()).isEqualTo("{\"спирка\":\"a1\"}");
            assertThat(second.next()).isEqualTo("{\"спирка\":\"a2\"}");
            assertThat(other.next()).isEqualTo("{\"спирка\":\"b3\"}");

            liveDataArrives();
            assertThat(first.next()).isEqualTo(second.next()).startsWith("{\"спирка\":\"a");
            assertThat(other.next()).startsWith("{\"спирка\":\"b");
            assertThat(controller.calculations).hasValue(5); // 3 for opening, then one for "a" and one for "b"
        }
    }

    @Test
    void closedPagesAreForgotten() throws Exception {
        var closed = new Page("a");
        try (var open = new Page("a")) {
            closed.next();
            open.next();
            assertThat(streams.subscriberCount()).isEqualTo(2);
            closed.close();
            waitUntil(() -> {
                liveDataArrives(); // a closed connection is only noticed when something is sent
                return streams.subscriberCount() == 1;
            });
            assertThat(open.next()).isNotNull();
        }
    }

    @Test
    void streamEndsWhenItsViewDisappears() throws Exception {
        try (var page = new Page("a")) {
            page.next();
            controller.exists = false;
            liveDataArrives();
            waitUntil(() -> page.ended);
            waitUntil(() -> streams.subscriberCount() == 0);
        }
    }

    @Test
    void openPagesDoNotDelayAShutdown() throws Exception {
        try (var page = new Page("a")) {
            page.next();
            long start = System.nanoTime();
            app.close();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            waitUntil(() -> page.ended);
        }
    }
}
