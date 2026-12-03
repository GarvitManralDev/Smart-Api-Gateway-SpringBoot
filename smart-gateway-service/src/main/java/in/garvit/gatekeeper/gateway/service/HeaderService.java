package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import in.garvit.gatekeeper.gateway.dto.HeaderRule;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Set;

@Service
public class HeaderService {

    // Headers that belong to a single connection and must not be copied to the next one.
    private static final Set<String> HOP_BY_HOP = Set.of("connection", "keep-alive", "transfer-encoding",
            "upgrade", "host", "content-length", "expect", "te", "trailer");

    public HttpHeaders requestHeaders(HttpServletRequest request, GatewayRoute route, String correlationId) {
        HttpHeaders headers = new HttpHeaders();

        for(String name : Collections.list(request.getHeaderNames())) {
            if(!HOP_BY_HOP.contains(name.toLowerCase())) {
                headers.addAll(name, Collections.list(request.getHeaders(name)));
            }
        }
        headers.set("X-Correlation-ID", correlationId);

        applyRules(headers, route.getHeaderRules(), "REQUEST");
        return headers;
    }

    public HttpHeaders responseHeaders(HttpHeaders upstreamHeaders, GatewayRoute route) {
        HttpHeaders headers = new HttpHeaders();

        for(String name : upstreamHeaders.headerNames()) {
            if(!HOP_BY_HOP.contains(name.toLowerCase())) {
                headers.addAll(name, upstreamHeaders.get(name));
            }
        }

        applyRules(headers, route.getHeaderRules(), "RESPONSE");
        return headers;
    }

    private void applyRules(HttpHeaders headers, List<HeaderRule> rules, String direction) {
        for(HeaderRule rule : rules) {
            if(!direction.equals(rule.getDirection())) {
                continue;
            }
            if("ADD".equals(rule.getAction())) {
                headers.set(rule.getHeaderName(), rule.getHeaderValue());
            }
            else if("REMOVE".equals(rule.getAction())) {
                headers.remove(rule.getHeaderName());
            }
        }
    }
}
