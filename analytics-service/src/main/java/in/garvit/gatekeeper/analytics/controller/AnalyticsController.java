package in.garvit.gatekeeper.analytics.controller;

import in.garvit.gatekeeper.analytics.dto.responseDto.SummaryResponse;
import in.garvit.gatekeeper.analytics.entity.TrafficRecord;
import in.garvit.gatekeeper.analytics.service.AnalyticsService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {
    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/summary")
    public ResponseEntity<SummaryResponse> summary(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestParam(defaultValue = "24") int hours,
                                                   @RequestParam(required = false) Long organizationId) {
        return ResponseEntity.ok(analyticsService.summary(organizationScope(jwt, organizationId), hours));
    }

    @GetMapping("/requests")
    public ResponseEntity<List<TrafficRecord>> recentRequests(@AuthenticationPrincipal Jwt jwt,
                                                              @RequestParam(required = false) Long organizationId) {
        return ResponseEntity.ok(analyticsService.recentRequests(organizationScope(jwt, organizationId)));
    }

    // Tenant admins only ever see their own organization. The platform admin sees
    // all organizations, or one if organizationId is given.
    private Long organizationScope(Jwt jwt, Long requestedOrganizationId) {
        if("TENANT_ADMIN".equals(jwt.getClaimAsString("role"))) {
            return ((Number) jwt.getClaim("organizationId")).longValue();
        }
        return requestedOrganizationId;
    }
}
