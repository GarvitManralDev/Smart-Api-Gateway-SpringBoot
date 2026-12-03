package in.garvit.gatekeeper.analytics.event;

import in.garvit.gatekeeper.analytics.entity.TrafficRecord;
import in.garvit.gatekeeper.analytics.repository.TrafficRecordRepository;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class TrafficEventConsumer {
    private final TrafficRecordRepository trafficRecordRepository;
    private final ObjectMapper objectMapper;

    public TrafficEventConsumer(TrafficRecordRepository trafficRecordRepository, ObjectMapper objectMapper) {
        this.trafficRecordRepository = trafficRecordRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${analytics.kafka.traffic-topic}",
            groupId = "${analytics.kafka.traffic-group}")
    public void trafficReceived(String event) {
        trafficRecordRepository.save(objectMapper.readValue(event, TrafficRecord.class));
    }
}
