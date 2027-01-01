package tracker.backend.live;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code live.*} in application.yaml.
 *
 * @param staleAfter predictions and vehicles not updated for this long are ignored
 */
@ConfigurationProperties("live")
public record LiveProperties(boolean enabled, Duration pollInterval, Duration alertsPollInterval, Duration staleAfter) {
}
