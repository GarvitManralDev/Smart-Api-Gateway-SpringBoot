package in.garvit.gatekeeper.analytics.service;

import in.garvit.gatekeeper.analytics.dto.responseDto.SummaryResponse;
import in.garvit.gatekeeper.analytics.dto.responseDto.TrafficStats;
import in.garvit.gatekeeper.analytics.entity.TrafficRecord;
import in.garvit.gatekeeper.analytics.repository.TrafficRecordRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AnalyticsService {
    private final TrafficRecordRepository trafficRecordRepository;

    public AnalyticsService(TrafficRecordRepository trafficRecordRepository) {
        this.trafficRecordRepository = trafficRecordRepository;
    }

    // organizationId null means all organizations (platform admin).
    public SummaryResponse summary(Long organizationId, int hours) {
        LocalDateTime from = LocalDateTime.now().minusHours(hours);

        List<TrafficRecord> records = organizationId == null
                ? trafficRecordRepository.findAllByOccurredAtAfter(from)
                : trafficRecordRepository.findAllByOrganizationIdAndOccurredAtAfter(organizationId, from);

        Map<String, List<TrafficRecord>> byRoute = new LinkedHashMap<String, List<TrafficRecord>>();
        for(TrafficRecord record : records) {
            byRoute.computeIfAbsent(record.getOrganizationId() + ":" + record.getRouteId(),
                    key -> new ArrayList<TrafficRecord>()).add(record);
        }

        List<TrafficStats> routes = new ArrayList<TrafficStats>();
        for(List<TrafficRecord> routeRecords : byRoute.values()) {
            TrafficRecord first = routeRecords.get(0);
            routes.add(stats(first.getOrganizationId(), first.getRouteId(), routeRecords));
        }

        return new SummaryResponse(hours, stats(organizationId, null, records), routes);
    }

    public List<TrafficRecord> recentRequests(Long organizationId) {
        return organizationId == null
                ? trafficRecordRepository.findTop50ByOrderByOccurredAtDesc()
                : trafficRecordRepository.findTop50ByOrganizationIdOrderByOccurredAtDesc(organizationId);
    }

    private TrafficStats stats(Long organizationId, String routeId, List<TrafficRecord> records) {
        long success = 0, clientErrors = 0, serverErrors = 0, rateLimited = 0, totalDuration = 0;

        for(TrafficRecord record : records) {
            int status = record.getStatusCode();
            if(status < 400) {
                success++;
            }
            else if(status < 500) {
                clientErrors++;
            }
            else {
                serverErrors++;
            }
            if(status == 429) {
                rateLimited++;
            }
            totalDuration += record.getDurationMs();
        }

        long averageDuration = records.isEmpty() ? 0 : totalDuration / records.size();

        return new TrafficStats(organizationId, routeId, records.size(), success, clientErrors,
                serverErrors, rateLimited, averageDuration);
    }
}
