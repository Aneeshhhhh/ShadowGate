package dev.aneesh.shadowgate.gateway.report;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Map;

@RestController
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/v1/admin/shadow/{version}/report")
    public ResponseEntity<Map<String, Object>> report(
            @PathVariable String version,
            @RequestParam(defaultValue = "PT1H") String window
    ) {
        Duration dur;
        try {
            dur = Duration.parse(window);
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid ISO-8601 window duration"));
        }
        if (dur.isZero() || dur.isNegative() || dur.compareTo(Duration.ofDays(7)) > 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "window must be > 0 and <= PT168H (7 days)"));
        }
        return ResponseEntity.ok(reportService.generateReport(version, dur).body());
    }
}
