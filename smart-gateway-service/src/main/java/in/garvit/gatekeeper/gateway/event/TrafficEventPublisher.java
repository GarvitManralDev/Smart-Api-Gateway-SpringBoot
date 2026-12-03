package in.garvit.gatekeeper.gateway.event;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class TrafficEventPublisher {
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;

    public TrafficEventPublisher(KafkaTemplate<String, String> kafkaTemplate,
                                 ObjectMapper objectMapper,
                                 @Value("${gateway.kafka.traffic-topic}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    // Async so a slow or unavailable Kafka never delays the client's response.
    @Async
    public void publish(TrafficEvent event) {
        try {
            kafkaTemplate.send(topic, String.valueOf(event.getOrganizationId()),
                    objectMapper.writeValueAsString(event));
        }
        catch(Exception exception) {
            System.out.println("Could not publish traffic event " + event.getEventId());
        }
    }
}
