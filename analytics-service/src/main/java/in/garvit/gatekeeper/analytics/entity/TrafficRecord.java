package in.garvit.gatekeeper.analytics.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

// One request that went through the gateway. eventId is the document id, so a
// redelivered Kafka event overwrites the same record instead of counting twice.
@Getter
@Setter
@NoArgsConstructor
@Document(collection = "traffic_records")
public class TrafficRecord {
    @Id
    private String eventId;
    private String correlationId;
    private Long organizationId;
    private String routeId;
    private String method;
    private String path;
    private int statusCode;
    private long durationMs;
    private LocalDateTime occurredAt;
}
