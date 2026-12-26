package mm.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** Only used by the local launcher. Redis can fail without stopping admission. */
@RestController
@ConditionalOnProperty(name="mm.role")
final class ServiceHealth {
    private final JdbcTemplate db;
    private final ServiceBoundary.Role role;
    private final String queue;
    private final MatchWorker worker;

    ServiceHealth(JdbcTemplate db, MatchWorker worker, @Value("${mm.role}") ServiceBoundary.Role role,
                  @Value("${mm.queue-key}") String queue, @Value("${mm.telemetry.key:}") String key) {
        if ((role==ServiceBoundary.Role.RESULTS || role==ServiceBoundary.Role.WORKER) && key.isBlank())
            throw new IllegalArgumentException("Split services require a game key");
        this.db=db;
        this.role=role;
        this.worker=worker;
        this.queue=queue;
    }

    record Ready(ServiceBoundary.Role role, String schema, String queue, int workers) {}

    @GetMapping("/internal/ready")
    Ready ready() {
        var status=worker.status();
        return new Ready(role,db.queryForObject("select current_schema()", String.class),
                queue,status.enabled()?status.workerCounts().size():0);
    }
}
