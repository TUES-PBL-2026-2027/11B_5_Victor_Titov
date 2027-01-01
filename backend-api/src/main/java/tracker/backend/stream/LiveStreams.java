package tracker.backend.stream;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;
import tracker.backend.live.LiveDataUpdated;

/**
 * Keeps open pages up to date with Server-Sent Events. After every download of the live data, each view that
 * someone is watching is calculated once and sent to everyone watching it.
 */
@Component
public class LiveStreams {

    private static final Logger log = LoggerFactory.getLogger(LiveStreams.class);
    /** Fewer than the database connections, so that normal requests always get one too. */
    private static final int CALCULATIONS_AT_ONCE = 4;
    private static final MediaType TEXT = new MediaType("text", "plain", StandardCharsets.UTF_8);

    private record Channel(Supplier<? extends Optional<?>> view, Set<Subscriber> subscribers, AtomicBoolean calculating) {
    }

    private final JsonMapper json;
    private final Map<String, Channel> channels = new ConcurrentHashMap<>();
    private final ExecutorService calculations = Executors.newFixedThreadPool(CALCULATIONS_AT_ONCE);
    private final ExecutorService sending = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closed;

    public LiveStreams(JsonMapper json) {
        this.json = json;
    }

    /**
     * Opens a stream that starts with the current view. Empty if there is no such view.
     *
     * @param key  the same for everyone who watches the same view
     * @param view calculates the view; empty if it doesn't exist (any more)
     */
    public Optional<SseEmitter> open(String key, Supplier<? extends Optional<?>> view) {
        return view.get().map(current -> {
            var subscriber = new Subscriber(key);
            channels.compute(key, (k, existing) -> {
                Channel channel = existing != null ? existing
                        : new Channel(view, ConcurrentHashMap.newKeySet(), new AtomicBoolean());
                channel.subscribers().add(subscriber);
                return channel;
            });
            subscriber.send(json.writeValueAsString(current));
            if (closed) subscriber.emitter.complete();
            return subscriber.emitter;
        });
    }

    @EventListener(LiveDataUpdated.class)
    void update() {
        channels.forEach((key, channel) -> {
            // Skips a view whose previous calculation is still waiting or running
            if (!closed && channel.calculating().compareAndSet(false, true)) {
                calculations.execute(() -> update(key, channel));
            }
        });
    }

    private void update(String key, Channel channel) {
        try {
            Optional<?> view = channel.view().get();
            if (view.isPresent()) {
                String data = json.writeValueAsString(view.get());
                channel.subscribers().forEach(s -> s.send(data));
            } else { // gone with a new timetable: the browser reconnects and gets a 404
                channel.subscribers().forEach(s -> s.emitter.complete());
            }
        } catch (RuntimeException e) {
            log.warn("Could not update {}, will try again after the next download: {}", key, e.toString());
        } finally {
            channel.calculating().set(false);
        }
    }

    /** Ends all streams first, because the server waits for open requests before it stops. */
    @EventListener(ContextClosedEvent.class)
    void close() {
        closed = true;
        channels.values().forEach(c -> c.subscribers().forEach(s -> s.emitter.complete()));
    }

    @PreDestroy
    void stopThreads() {
        calculations.shutdownNow();
        sending.shutdownNow();
    }

    /** How many pages are open. */
    int subscriberCount() {
        return channels.values().stream().mapToInt(c -> c.subscribers().size()).sum();
    }

    private final class Subscriber {

        private final String key;
        private final SseEmitter emitter = new SseEmitter(0L); // no time limit
        private final AtomicBoolean busy = new AtomicBoolean();

        Subscriber(String key) {
            this.key = key;
            emitter.onCompletion(this::remove);
            emitter.onError(e -> remove());
        }

        /** On its own thread, and skipped while the previous one is still being sent, so a slow phone delays nobody. */
        void send(String data) {
            if (!busy.compareAndSet(false, true)) return;
            sending.execute(() -> {
                try {
                    emitter.send(SseEmitter.event().data(data, TEXT));
                } catch (IOException | IllegalStateException e) {
                    remove(); // the page was closed
                } finally {
                    busy.set(false);
                }
            });
        }

        private void remove() {
            channels.computeIfPresent(key, (k, channel) -> {
                channel.subscribers().remove(this);
                return channel.subscribers().isEmpty() ? null : channel;
            });
        }
    }
}
