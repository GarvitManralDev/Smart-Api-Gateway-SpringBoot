package in.garvit.gatekeeper.gateway.service;

import in.garvit.gatekeeper.gateway.dto.GatewayRoute;
import in.garvit.gatekeeper.gateway.dto.responseDto.GatewayErrorResponse;
import in.garvit.gatekeeper.gateway.event.TrafficEvent;
import in.garvit.gatekeeper.gateway.event.TrafficEventPublisher;
import in.garvit.gatekeeper.gateway.exception.GatewayPolicyException;
import in.garvit.gatekeeper.gateway.model.CompiledRoute;
import in.garvit.gatekeeper.gateway.model.RateLimitResult;
import in.garvit.gatekeeper.gateway.model.StoredResponse;
import in.garvit.gatekeeper.gateway.model.UpstreamResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class GatewayService {

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final HeaderService headerService;
    private final ProxyService proxyService;
    private final TrafficEventPublisher trafficEventPublisher;

    public GatewayService(RouteRegistry routeRegistry, ObjectMapper objectMapper,
                          RateLimitService rateLimitService, IdempotencyService idempotencyService,
                          HeaderService headerService, ProxyService proxyService,
                          TrafficEventPublisher trafficEventPublisher) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitService = rateLimitService;
        this.idempotencyService = idempotencyService;
        this.headerService = headerService;
        this.proxyService = proxyService;
        this.trafficEventPublisher = trafficEventPublisher;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long startedAt = System.nanoTime();
        String correlationId = correlationId(request);

        // 1. Find the route for the incoming request
        Optional<CompiledRoute> matchedRoute = routeRegistry.find(request.getRequestURI());

        if(!matchedRoute.isPresent()) {
            return error(HttpStatus.NOT_FOUND, "No active route matches this request",
                    correlationId, null);
        }

        ResponseEntity<byte[]> response = process(request, matchedRoute.get(), correlationId);

        // Every request that matched a route is reported to analytics
        GatewayRoute route = matchedRoute.get().getGatewayRoute();
        trafficEventPublisher.publish(new TrafficEvent(UUID.randomUUID().toString(), correlationId,
                route.getOrganizationId(), route.getRouteId(), request.getMethod(), request.getRequestURI(),
                response.getStatusCode().value(), (System.nanoTime() - startedAt) / 1_000_000,
                LocalDateTime.now()));

        return response;
    }

    private ResponseEntity<byte[]> process(HttpServletRequest request, CompiledRoute compiledRoute,
                                           String correlationId) {
        HttpHeaders policyHeaders = new HttpHeaders();

        try {
            GatewayRoute route = compiledRoute.getGatewayRoute();

            if(!route.getAllowedMethods().contains(request.getMethod())) {
                HttpHeaders headers = new HttpHeaders();
                headers.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));

                return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this route",
                        correlationId, headers);
            }

            // 2. Rate limiting
            RateLimitResult rateLimit = rateLimitService.check(route, request.getRemoteAddr());

            policyHeaders = rateLimitHeaders(rateLimit);

            if(!rateLimit.isAllowed()) {
                policyHeaders.set(HttpHeaders.RETRY_AFTER,
                        String.valueOf(rateLimit.getRetryAfterSeconds()));

                return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                        correlationId, policyHeaders);
            }

            byte[] body = readBody(request);

            // 3. Idempotency check
            String idempotencyKey = null;

            if(route.isIdempotencyEnabled() && "POST".equals(request.getMethod())) {
                idempotencyKey = idempotencyService.key(route, request.getHeader("Idempotency-Key"));

                StoredResponse stored = idempotencyService.begin(idempotencyKey);
                if(stored != null) {
                    HttpHeaders headers = new HttpHeaders();
                    stored.getHeaders().forEach(headers::addAll);
                    headers.set("Idempotent-Replayed", "true");

                    return response(stored.getStatus(), headers, stored.getBody(),
                            policyHeaders, correlationId);
                }
            }

            try {
                // 4. Header rules on the request
                HttpHeaders requestHeaders = headerService.requestHeaders(request, route, correlationId);

                // 5. Forward the request to the target
                UpstreamResponse upstream = proxyService.forward(compiledRoute, request.getMethod(),
                        request.getRequestURI(), request.getQueryString(), requestHeaders, body);

                // 6. Header rules on the response
                HttpHeaders responseHeaders = headerService.responseHeaders(upstream.getHeaders(), route);

                // 7. Store the response so a retry with the same key gets the same result
                if(idempotencyKey != null) {
                    if(upstream.getStatus() < 500) {
                        idempotencyService.complete(idempotencyKey, upstream.getStatus(),
                                responseHeaders, upstream.getBody());
                    }
                    else {
                        idempotencyService.release(idempotencyKey);
                    }
                }

                // 8. Return the result to the client
                return response(upstream.getStatus(), responseHeaders, upstream.getBody(),
                        policyHeaders, correlationId);
            }
            catch(RuntimeException exception) {
                if(idempotencyKey != null) {
                    idempotencyService.release(idempotencyKey);
                }
                throw exception;
            }
        }
        catch(GatewayPolicyException exception) {
            return error(exception.getStatus(), exception.getMessage(), correlationId, policyHeaders);
        }
    }

    private byte[] readBody(HttpServletRequest request) {
        try {
            return request.getInputStream().readAllBytes();
        }
        catch(IOException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Could not read request body", "BAD_REQUEST");
        }
    }

    private ResponseEntity<byte[]> response(int status, HttpHeaders headers, byte[] body,
                                            HttpHeaders policyHeaders, String correlationId) {
        headers.addAll(policyHeaders);
        headers.set("X-Correlation-ID", correlationId);

        return ResponseEntity.status(status).headers(headers).body(body);
    }

    private String correlationId(HttpServletRequest request) {
        String correlationId = request.getHeader("X-Correlation-ID");

        if(correlationId == null || correlationId.trim().isEmpty()) {
            return UUID.randomUUID().toString();
        }
        return correlationId;
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult result) {
        HttpHeaders headers = new HttpHeaders();
        if(result.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(result.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
        }
        return headers;
    }

    private ResponseEntity<byte[]> error(HttpStatus status,
                                         String message,
                                         String correlationId,
                                         HttpHeaders additionalHeaders) {

        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());

        HttpHeaders headers = additionalHeaders == null ? new HttpHeaders() : additionalHeaders;

        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-ID", correlationId);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }
}
