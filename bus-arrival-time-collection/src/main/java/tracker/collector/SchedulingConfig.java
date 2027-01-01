package tracker.collector;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
class SchedulingConfig {

    /** Three threads, so a timetable reload (several seconds) or the hourly weather fetch never delays the 15-second polling. */
    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        scheduler.setThreadNamePrefix("collector-");
        return scheduler;
    }

    /** The current time; tests substitute their own clock. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
