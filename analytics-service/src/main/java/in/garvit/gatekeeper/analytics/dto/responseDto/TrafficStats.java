package in.garvit.gatekeeper.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class TrafficStats {
    private Long organizationId;
    private String routeId;
    private long totalRequests;
    private long successCount;
    private long clientErrorCount;
    private long serverErrorCount;
    private long rateLimitedCount;
    private long averageDurationMs;
}
