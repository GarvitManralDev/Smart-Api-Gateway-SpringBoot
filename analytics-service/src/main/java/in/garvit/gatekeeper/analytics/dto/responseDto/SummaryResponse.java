package in.garvit.gatekeeper.analytics.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@Getter
@AllArgsConstructor
public class SummaryResponse {
    private int hours;
    private TrafficStats total;
    private List<TrafficStats> routes;
}
