package in.garvit.gatekeeper.analytics.repository;

import in.garvit.gatekeeper.analytics.entity.TrafficRecord;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface TrafficRecordRepository extends MongoRepository<TrafficRecord, String> {

    List<TrafficRecord> findAllByOccurredAtAfter(LocalDateTime from);

    List<TrafficRecord> findAllByOrganizationIdAndOccurredAtAfter(Long organizationId, LocalDateTime from);

    List<TrafficRecord> findTop50ByOrderByOccurredAtDesc();

    List<TrafficRecord> findTop50ByOrganizationIdOrderByOccurredAtDesc(Long organizationId);
}
