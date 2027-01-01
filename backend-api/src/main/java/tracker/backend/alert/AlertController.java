package tracker.backend.alert;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tracker.backend.live.LiveFeeds;

@RestController
class AlertController {

    private final Alerts alerts;
    private final LiveFeeds liveFeeds;

    AlertController(Alerts alerts, LiveFeeds liveFeeds) {
        this.alerts = alerts;
        this.liveFeeds = liveFeeds;
    }

    @GetMapping("/api/alerts")
    List<AlertView> alerts() {
        return alerts.all(liveFeeds.current());
    }
}
